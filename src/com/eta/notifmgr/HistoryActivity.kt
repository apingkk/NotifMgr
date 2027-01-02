package com.eta.notifmgr

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 历史通知：收到过的通知（就算已经被撤销 / 清除）都留一条本机记录。
 *
 * - 同一条通知（同包 + 同渠道 + 同标题）只显示一个条目，点开看它每次的文本（折叠）
 * - 条目是液态玻璃底；点内容（展开后）或「打开应用」跳到目标应用
 * - 时间：刚刚 / N 分钟前 / N 小时前 / 昨天 / MM-dd；支持筛选与时间倒序
 */
class HistoryActivity : Activity() {
    /** 消息页里一个应用（含分身空间）的一段：应用头 + 它下面的通知组 */
    private class AppBlock(
        val key: String,
        val pkg: String,
        val userId: Int,
        val groups: List<HistGroup>,
        val total: Int,
        val lastTs: Long
    )

    private lateinit var c: M3
    private lateinit var content: LinearLayout
    private lateinit var filterRow: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var newBar: TextView
    private lateinit var tvSub: TextView
    private var themeKey0 = ""
    private var lastSig = ""
    /** 0 全部 / 1 现在(10 分钟内) / 2 1-24 小时前 / 3 昨天 */
    private var filter = 0
    /** false = 最新在前；true = 最早在前 */
    private var asc = false
    /** 搜索词（匹配应用名 / 标题 / 通知内容 / 包名）；不持久化，切页面会清空 */
    private var query = ""
    private val expanded = HashSet<String>()
    /** 已展开的应用头（按 pkg + 用户空间；默认折叠，进程内保持） *\/ */
    private val openApps = HashSet<String>()
    /** 当前左滑展开的卡片 key（同时只开一个） */
    private var swipeOpenKey: String? = null
    /** key → 可平移的卡片 View（重建后要重新登记，才能把已展开的卡复位） */
    private val swipeViews = HashMap<String, View>()
    /** key → 卡片底下那排操作按钮（收起时要藏起来，防止半透明玻璃底透出来） */
    private val swipeRows = HashMap<String, View>()
    /** key → 展开时垫在底下的玻璃底（收起 / 重建时要复位 alpha=0） */
    private val swipeBg = HashMap<String, android.graphics.drawable.Drawable>()
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            val changed = History.stamp() != builtStamp
            // 有展开的组时暂停自动刷新，免得正在看的内容被重建、点错条目
            if (changed && (expanded.isNotEmpty() || openApps.isNotEmpty())) {
                // 正在展开看内容 → 不重建列表，只提示有新记录
                if (newBar.visibility != View.VISIBLE) {
                    newBar.visibility = View.VISIBLE
                    newBar.text = Str.s(R.string.history_001)
                }
            } else {
                refresh()
            }
            handler.postDelayed(this, 2000)
        }
    }
    /** 上一次真正建列表时的版本号 */
    private var builtStamp = ""
    /** 当前列表（懒加载用；按应用分包，一次全建会有 200 张带左滑手势的卡） */
    private var curApps: List<AppBlock> = emptyList()
    /** 当前已经建出多少个应用段（应用头 + 展开时下面的组卡） */
    private var rendered = 0
    /** 「上滑加载更多」提示行（永远是 content 的最后一个子 View） */
    private var footer: TextView? = null
    private val CHUNK = 14

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        c = M3.of(this)
        themeKey0 = Theme.key(this)
        // 筛选 / 排序记住上次选的
        run {
            val sp = getSharedPreferences("cfg", MODE_PRIVATE)
            filter = sp.getInt("hist_filter", 0)
            asc = sp.getBoolean("hist_asc", false)
        }

        // 公共外壳（顶栏浮层 + 内容滚动 + 底部导航）：见 PageScaffold
        val sc = buildPageScaffold(
            c, Tab.MSG,
            contentPadH = 16, contentPadBottom = 96,
            onScroll = { y, _ ->
                PageState.saveScroll("msg", y)
                val child = scroll.getChildAt(0) ?: return@buildPageScaffold
                if (y + scroll.height >= child.height - dp(900)) appendNext()
            }
        ) { header ->
            // 顶栏：标题 26f（与其它 tab 页一致）+ 右侧三个图标按钮（放回 / 回收站 / 清空）
            header.addView(topBar(c, Str.s(R.string.history_002), onBack = null,
                icons = listOf(
                    TopIcon(R.drawable.ic_menu_hamburger, Str.s(R.string.history_003)) { v -> showMenu(v) }
                ),
                titleSize = Typo.display), lp())

            // 标题下的副标题：条数 + 存储说明（数量会随刷新变，所以自己拿着 TextView）
            tvSub = text("", c.onSurfaceVariant, Typo.label).apply { setPadding(dp(18), 0, dp(16), dp(8)) }
            header.addView(tvSub, lp())

            // 时间筛选 + 排序（一行可横滑）
            filterRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(2), dp(16), dp(8))
            }
            header.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(filterRow)
            }, lp())

            // 搜索框：匹配应用名 / 标题 / 通知内容 / 包名（200 组上限时靠它找）
            query = PageState.queryOf("msg")
            val search = m3Input(Str.s(R.string.history_004), c, clearable = true)
            if (query.isNotEmpty()) search.setText(query)
            search.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString()?.trim().orEmpty()
                    if (q == query) return
                    query = q
                    PageState.saveQuery("msg", q)
                    forceRefresh()
                }
            })
            header.addView(search, lp().apply { leftMargin = dp(16); rightMargin = dp(16); bottomMargin = dp(8) })
            query = query.trim()

            // 有新记录提示条（展开查看时暂停自动刷新，点了才重建）
            newBar = text(Str.s(R.string.history_005), c.onPrimary, Typo.label, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(7), dp(10), dp(7))
                background = rounded(this@HistoryActivity, c.primary, 12)
                isClickable = true
                visibility = View.GONE
                setOnClickListener {
                    visibility = View.GONE
                    expanded.clear()
                    forceRefresh()
                }
            }
            header.addView(newBar, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = dp(16); rightMargin = dp(16); bottomMargin = dp(6)
            })
            // 顶栏底部一条细分隔线：内容滚到顶栏下面时有明确边界
            header.addView(View(this).apply { setBackgroundColor(tint(c.outlineVariant, 0.45f)) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)))

        }

        content = sc.content
        scroll = sc.scroll
        buildFilter()
        refresh()
        // 切 tab 回来：恢复上次的滚动位置（状态存在 PageState，见那里的说明）
        val restoreY = PageState.scrollOf("msg")
        if (restoreY > 0) scroll.post { scroll.scrollTo(0, restoreY) }
        // 首次安装：先选权限方式，选完再进权限引导（两个弹窗不能同时来）
        if (Sh.mode(this) == null) pickMode { onboardOnce() } else onboardOnce()
    }

    override fun onResume() {
        super.onResume()
        if (themeKey0 != Theme.key(this)) { recreate(); return }
        buildFilter()
        refresh()
        handler.removeCallbacks(tick)
        handler.post(tick)
        // 公共前台风控：保活、监听器对齐/重绑、自动检查更新（见 Foreground）
        // 启动页是消息页，这些必须在这里也跑一遍，否则一晚上后打开 App 不会自动重连
        Foreground.onResume(this)
        // 这里不再自动释放已收纳的通知：想放回就点菜单「释放已收纳通知」，
        // 或把该应用加进白名单（勾选时会自动释放它自己的），不释放的话 24h 后系统也会自动放回。
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }

    // ---------------- 顶栏菜单 ----------------

    /** 右上角菜单：全应用共用一份目录（AppMenu），消息页把「通知」组排最前 */
    private fun showMenu(anchor: View) {
        appMenu(anchor, c, MenuPage.MSG, onRefresh = { forceRefresh() })
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        handleTestPermissionResult(this, requestCode, grantResults)
    }

    // ---------------- 筛选 / 排序 条 ----------------

    private fun buildFilter() {
        filterRow.removeAllViews()
        val labels = listOf(Str.s(R.string.history_006), Str.s(R.string.history_007), Str.s(R.string.history_008), Str.s(R.string.history_009))
        labels.forEachIndexed { i, label ->
            filterRow.addView(chip(label, filter == i) {
                filter = i
                getSharedPreferences("cfg", MODE_PRIVATE).edit().putInt("hist_filter", i).apply()
                buildFilter()
                forceRefresh()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            })
        }
    }

    private fun chip(label: String, selected: Boolean, onClick: () -> Unit): TextView =
        text(label, if (selected) c.primary else c.onSurfaceVariant, Typo.label, selected).apply {
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = RippleDrawable(
                ColorStateList.valueOf(tint(c.primary, 0.12f)),
                rounded(this@HistoryActivity,
                    if (selected) tint(c.primary, 0.16f) else c.surfaceContainerLow, 16,
                    if (selected) tint(c.primary, 0.38f) else 0, 1),
                null)
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun forceRefresh() { lastSig = ""; refresh() }

    // ---------------- 列表 ----------------

    private fun refresh() {
        History.sweep(this)   // 超 48 小时移入回收站、回收站到期清除
        val sig = History.stamp() + "|" + c.isDark + "|" + filter + "|" + asc + "|" + query +
            "|" + expanded.hashCode() + "|" + openApps.hashCode()
        if (sig == lastSig) return
        lastSig = sig
        builtStamp = History.stamp()
        if (::newBar.isInitialized) newBar.visibility = View.GONE
        val keepY = scroll.scrollY
        val prevRendered = rendered

        val now = System.currentTimeMillis()
        val all = History.all(this)
        val list = all.filter { match(it, now) }
            .let { if (asc) it.sortedBy { g -> g.lastTs } else it.sortedByDescending { g -> g.lastTs } }
        // 按应用（含用户空间）二次分组：应用头按组内最新一条的时间排；组内顺序沿用上面的时间序
        val blocks = list.groupBy { "${it.pkg}|${it.userId}" }
            .map { (k, gs) ->
                AppBlock(k, gs[0].pkg, gs[0].userId, gs, gs.sumOf { it.count }, gs.maxOf { it.lastTs })
            }
            .sortedWith(if (asc) compareBy { it.lastTs } else compareByDescending { it.lastTs })

        content.removeAllViews()
        swipeViews.clear()
        swipeRows.clear()
        swipeBg.clear()
        footer = null
        curApps = blocks
        rendered = 0
        tvSub.text = Str.q(R.plurals.history_010, all.size, all.size)

        if (list.isEmpty()) {
            content.addView(text(
                if (all.isEmpty()) Str.q(R.plurals.history_011, History.MAX_GROUPS, History.MAX_GROUPS)
                else if (query.isNotEmpty()) Str.s(R.string.history_012, query)
                else Str.s(R.string.history_013),
                c.onSurfaceVariant, Typo.bodySmall).apply { setPadding(0, dp(8), 0, 0) })
            scroll.post { scroll.scrollTo(0, 0) }
            return
        }
        // 分批加载（和「应用」页同一套）：先建一批，滑到下面再追加
        val f = text("", c.onSurfaceVariant, Typo.label).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(10))
            visibility = View.GONE
        }
        footer = f
        content.addView(f, lp())
        appendNext()
        // 刷新前已经滚得很下面：把建过的段数补齐，滚动位置才不会跳回上面
        while (rendered < prevRendered && rendered < curApps.size) appendNext()
        // 重建后尽量回到原位置（不是展开/收起导致的跳动）
        scroll.post { scroll.scrollTo(0, keepY.coerceAtMost(scroll.getChildAt(0)?.height ?: keepY)) }
    }

    /** 这个应用段现在是否展开：搜索时全部强制展开（否则命中的内容看不见） */
    private fun isOpen(b: AppBlock): Boolean = query.isNotEmpty() || openApps.contains(b.key)

    /** 追加一批应用段（footer 始终是 content 的最后一个子 View，插在它前面） */
    private fun appendNext() {
        if (rendered >= curApps.size) return
        val now = System.currentTimeMillis()
        val end = minOf(rendered + CHUNK, curApps.size)
        for (i in rendered until end) {
            val b = curApps[i]
            content.addView(appHeader(b, now), (content.childCount - 1).coerceAtLeast(0),
                lp().apply { bottomMargin = if (isOpen(b)) dp(4) else dp(8) })
            if (!isOpen(b)) continue
            b.groups.forEach { g ->
                val idx = (content.childCount - 1).coerceAtLeast(0)
                content.addView(swipeWrap(g, card(g, now, showApp = false)), idx, lp().apply {
                    topMargin = dp(2); bottomMargin = dp(8)
                    marginStart = dp(12); marginEnd = dp(12)
                })
            }
        }
        rendered = end
        footer?.let { f ->
            if (rendered < curApps.size) {
                val total = curApps.sumOf { it.groups.size }
                val shown = curApps.take(rendered).sumOf { it.groups.size }
                f.visibility = View.VISIBLE
                f.text = Str.s(R.string.history_014, shown, total)
            } else {
                f.visibility = View.GONE
            }
        }
    }

    /** 应用头：图标 + 应用名 + 组数 + 最新标题/摘要 + 总条数角标 + 折叠箭头；点击展开/收起 */
    private fun appHeader(b: AppBlock, now: Long): View {
        val pm = packageManager
        val app = AppMeta.labelFor(pm, b.pkg, b.userId)
        val open = isOpen(b)
        val latest = b.groups.first()
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = RippleDrawable(
                ColorStateList.valueOf(tint(c.onSurface, 0.08f)),
                rounded(this@HistoryActivity, c.surfaceContainerLow, 18,
                    tint(c.outlineVariant, 0.55f), 1),
                null)
            isClickable = true
            setOnClickListener {
                // 搜索时强制全展开，点了不改状态
                if (query.isNotEmpty()) return@setOnClickListener
                if (!openApps.remove(b.key)) openApps.add(b.key)
                forceRefresh()
            }
            contentDescription = Str.q(R.plurals.history_048, b.total, app, b.total)
        }
        head.addView(appIcon(pm, b.pkg, 40))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val line1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        line1.addView(text(app, c.onSurface, Typo.label, true), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (b.groups.size > 1) {
            line1.addView(text(Str.q(R.plurals.history_049, b.groups.size, b.groups.size),
                c.onSurfaceVariant, Typo.micro).apply {
                setPadding(dp(6), dp(1), dp(6), dp(1))
                background = rounded(this@HistoryActivity, tint(c.onSurfaceVariant, 0.12f), 8)
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = dp(8) })
        }
        line1.addView(text(relTime(latest.lastTs, now), c.onSurfaceVariant, Typo.label))
        col.addView(line1)
        col.addView(text(latest.title.ifEmpty { Str.s(R.string.history_017) }, c.onSurfaceVariant, Typo.body)
            .apply { setPadding(0, dp(3), 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        if (latest.latestText.isNotEmpty()) {
            col.addView(text(latest.latestText, c.onSurfaceVariant, Typo.caption).apply {
                setPadding(0, dp(2), 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            })
        }
        head.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })

        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        right.addView(text("${b.total}", c.primary, Typo.label, true).apply {
            setPadding(dp(7), dp(2), dp(7), dp(2))
            background = rounded(this@HistoryActivity, tint(c.primary, 0.14f), 9)
        })
        right.addView(text(if (open) "⌃" else "⌄", c.onSurfaceVariant, Typo.bodyLarge)
            .apply { setPadding(0, dp(2), 0, 0) })
        head.addView(right, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        return head
    }

    /** 筛选命中：按这组最近一次的时间算 */
    private fun match(g: HistGroup, now: Long): Boolean {
        val ts = g.lastTs
        val d = now - ts
        val inTime = when (filter) {
            1 -> d <= 10 * 60_000L
            2 -> isToday(ts, now)
            3 -> isYesterday(ts, now)
            else -> true
        }
        return inTime && matchQuery(g)
    }

    /** 搜索：应用名 / 标题 / 任一条通知内容 / 包名，忽略大小写 */
    private fun matchQuery(g: HistGroup): Boolean {
        val q = query
        if (q.isEmpty()) return true
        if (g.pkg.contains(q, true)) return true
        if (g.title.contains(q, true)) return true
        if (g.entries.any { it.text.contains(q, true) }) return true
        val label = try { AppMeta.labelFor(packageManager, g.pkg, g.userId) } catch (_: Throwable) { "" }
        return label.contains(q, true)
    }

    private fun card(g: HistGroup, now: Long, showApp: Boolean = true): View {
        val pm = packageManager
        val app = AppMeta.labelFor(pm, g.pkg, g.userId)
        val key = g.key()
        val open = expanded.contains(key)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            // 液态玻璃底：上下渐变半透明 + 对角高光边（GlassDrawable）
            background = RippleDrawable(
                ColorStateList.valueOf(tint(c.onSurface, 0.08f)),
                glassBg(c, 18),
                rounded(this@HistoryActivity, Color.WHITE, 18))
            isClickable = true
            setOnClickListener {
                // 有卡片滑开着：点它只是收起；点别的先收起再走原逻辑
                if (swipeOpenKey != null) {
                    val same = swipeOpenKey == key
                    collapseSwipe()
                    if (same) return@setOnClickListener
                }
                if (open) expanded.remove(key) else expanded.add(key)
                forceRefresh()
            }
            contentDescription = Str.q(R.plurals.history_015, g.count, app, g.title, g.count)
        }

        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP }
        // 在应用头下面时不再重复应用图标 / 应用名（应用头已经写了）
        if (showApp) head.addView(appIcon(pm, g.pkg, 36))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val line1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        // 在应用头下面时不再重复应用名（应用头已经写了），只留时间右对齐
        if (showApp) line1.addView(text(app, c.onSurfaceVariant, Typo.label), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        else line1.addView(View(this), lp(0, 1, 1f))
        if (!g.channel.isNullOrEmpty() && Hidden.contains(this, g.pkg, g.channel, g.userId)) {
            line1.addView(text(Str.s(R.string.history_016), c.tertiary, Typo.micro, true).apply {
                setPadding(dp(6), dp(1), dp(6), dp(1))
                background = rounded(this@HistoryActivity, tint(c.tertiary, 0.14f), 8)
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = dp(8) })
        }
        line1.addView(text(relTime(g.lastTs, now), c.onSurfaceVariant, Typo.label))
        col.addView(line1)
        col.addView(text(g.title.ifEmpty { Str.s(R.string.history_017) }, c.onSurface, Typo.body, true)
            .apply { setPadding(0, dp(2), 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        if (!open && g.latestText.isNotEmpty()) {
            col.addView(text(g.latestText, c.onSurfaceVariant, Typo.caption).apply {
                setPadding(0, dp(3), 0, 0); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            })
        }
        head.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = if (showApp) dp(12) else 0 })

        // 右侧：条数角标 + 折叠箭头
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        if (g.count > 1) {
            right.addView(text("${g.count}", c.primary, Typo.label, true).apply {
                setPadding(dp(7), dp(2), dp(7), dp(2))
                background = rounded(this@HistoryActivity, tint(c.primary, 0.14f), 9)
            })
            right.addView(text(if (open) "⌃" else "⌄", c.onSurfaceVariant, Typo.bodyLarge)
                .apply { setPadding(0, dp(2), 0, 0) })
        } else {
            right.addView(text(if (open) "⌃" else "⌄", c.onSurfaceVariant, Typo.bodyLarge))
        }
        head.addView(right, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        card.addView(head, lp())

        if (open) {
            // 展开：每次内容一行（时间 + 文本），点一下打开应用
            g.entries.forEachIndexed { i, e ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                    setPadding(0, dp(9), 0, 0)
                    isClickable = true
                    setOnClickListener { openApp(g.pkg, app, g.userId) }
                }
                row.addView(text(hhmm(e.ts), c.onSurfaceVariant, Typo.micro)
                    .apply { setPadding(0, dp(2), 0, 0); minWidth = dp(40) })
                row.addView(text(e.text.ifEmpty { Str.s(R.string.history_018) }, c.onSurface, Typo.caption),
                    lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
                if (i == 0) row.addView(text(Str.s(R.string.history_019), c.primary, Typo.micro, true).apply {
                    setPadding(dp(6), dp(1), dp(6), dp(1))
                    background = rounded(this@HistoryActivity, tint(c.primary, 0.14f), 8)
                }, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })
                card.addView(row, lp())
            }
            // 底部：打开应用
            val openBtn = text(Str.s(R.string.history_020, app), c.primary, Typo.caption, true).apply {
                setPadding(dp(12), dp(7), dp(12), dp(7))
                background = RippleDrawable(ColorStateList.valueOf(tint(c.primary, 0.14f)),
                    rounded(this@HistoryActivity, tint(c.primary, 0.10f), 14,
                        tint(c.primary, 0.26f), 1), null)
                isClickable = true
                setOnClickListener { openApp(g.pkg, app, g.userId) }
            }
            card.addView(openBtn, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
                gravity = Gravity.END
            })
        }
        return card
    }

    // ---------------- 左滑操作（白名单 / 删除） ----------------

    /** 白名单键（按用户空间分开）：优先 包名|渠道，没有渠道就用整包 */
    private fun allowKeyFor(g: HistGroup): String =
        if (!g.channel.isNullOrEmpty()) Capture.chanKey(g.pkg, g.channel, g.userId)
        else Capture.appKey(g.pkg, g.userId)

    /** 当前命中的白名单键（整包 or 渠道），没命中返回 null */
    private fun allowMatched(g: HistGroup): String? {
        val a = Capture.allow(this)
        val appK = Capture.appKey(g.pkg, g.userId)
        if (a.contains(appK)) return appK
        if (!g.channel.isNullOrEmpty()) {
            val k = Capture.chanKey(g.pkg, g.channel, g.userId)
            if (a.contains(k)) return k
        }
        return null
    }

    private fun collapseSwipe(animate: Boolean = true) {
        val k = swipeOpenKey ?: return
        swipeOpenKey = null
        swipeRows[k]?.let { r -> if (!animate) r.visibility = View.INVISIBLE else r.postDelayed({ r.visibility = View.INVISIBLE }, 160) }
        swipeBg[k]?.let { bg -> if (animate) handler.postDelayed({ bg.alpha = 0 }, 160) else bg.alpha = 0 }
        val v = swipeViews[k] ?: return
        if (animate) v.animate().translationX(0f).setDuration(160).start()
        else { v.animate().cancel(); v.translationX = 0f }
    }

    /** 把卡片包成可左滑的：底下露出 2~3 个操作（放行 / 屏蔽类型 / 删除） */
    private fun swipeWrap(g: HistGroup, card: View): View {
        val key = g.key()
        val hasCh = !g.channel.isNullOrEmpty()
        val actionsW = dp(if (hasCh) 232 else 156)
        val gap = dp(6)
        // 展开时底下垫一块和卡片同款玻璃底（平时 alpha=0 不显示）：
        // 卡片是半透明玻璃，直接露出页面底色会和移到左边的卡片看起来断层
        val boxBg = glassBg(c, 18).apply { alpha = 0 }
        val box = FrameLayout(this).apply { background = boxBg }

        // ---- 底层：右侧操作按钮 ----
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(actionsW, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END)
        }
        val matched = allowMatched(g)
        row.addView(actBtn(if (matched != null) Str.s(R.string.history_021) else Str.s(R.string.history_022), R.drawable.ic_act_allow, c.primary) {
            if (matched != null) {
                Capture.removeAllow(this, matched)
                toast(Str.s(R.string.history_023, matched))
            } else {
                val k = allowKeyFor(g)
                Capture.addAllow(this, k)
                toast(Str.s(R.string.history_024, k))
            }
            collapseSwipe(animate = false)
            forceRefresh()
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
            marginStart = gap; marginEnd = gap / 2
            topMargin = dp(2); bottomMargin = dp(2)
        })

        if (hasCh) {
            val ch = g.channel!!
            val hiddenNow = Hidden.contains(this, g.pkg, ch, g.userId)
            row.addView(actBtn(if (hiddenNow) Str.s(R.string.history_025) else Str.s(R.string.history_026), R.drawable.ic_act_block, c.tertiary) {
                collapseSwipe(animate = false)
                if (hiddenNow) {
                    Hidden.remove(this, g.pkg, ch, g.userId)
                    Diag.d(this, "act unhide ${g.pkg}|$ch${if (g.userId != 0) "|u${g.userId}" else ""}")
                    toast(Str.s(R.string.history_027))
                    forceRefresh()
                } else {
                    askHideType(g, ch)
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = gap / 2; marginEnd = gap / 2
                topMargin = dp(2); bottomMargin = dp(2)
            })
        }

        row.addView(actBtn(Str.s(R.string.history_028), R.drawable.ic_menu_trash, c.error) {
            val title = g.title.ifEmpty { g.latestText }.ifEmpty { Str.s(R.string.history_029) }
            if (History.remove(this, key)) {
                if (g.fkey.isNotEmpty() && g.relTs == 0L) {
                    try { ListenerService.cancelKey(g.fkey) } catch (_: Throwable) { }
                }
                toast(Str.s(R.string.history_030, title))
                swipeOpenKey = null
                expanded.remove(key)
                forceRefresh()
            } else toast(Str.s(R.string.history_031))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
            marginStart = gap / 2; marginEnd = gap
            topMargin = dp(2); bottomMargin = dp(2)
        })
        // 平时藏起来：卡片是半透明玻璃底，按钮垫在下面会透出来
        row.visibility = View.INVISIBLE
        box.addView(row)

        // ---- 上层：卡片本身（可平移）----
        card.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        box.addView(card)
        swipeViews[key] = card
        swipeRows[key] = row
        swipeBg[key] = boxBg
        if (swipeOpenKey == key) {
            card.translationX = -actionsW.toFloat()
            row.visibility = View.VISIBLE
            boxBg.alpha = 255
        }

        // ---- 手势：横向左滑展开、右滑收起 ----
        card.setOnTouchListener(object : View.OnTouchListener {
            var downX = 0f
            var downY = 0f
            var baseX = 0f
            var dragging = false

            override fun onTouch(v: View, ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.rawX; downY = ev.rawY
                        baseX = v.translationX
                        dragging = false
                        return false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.rawX - downX
                        val dy = ev.rawY - downY
                        if (!dragging) {
                            if (Math.abs(dx) > dp(8) && Math.abs(dx) > Math.abs(dy)) {
                                dragging = true
                                v.animate().cancel()
                                if (swipeOpenKey != null && swipeOpenKey != key) collapseSwipe()
                                v.parent?.requestDisallowInterceptTouchEvent(true)
                            }
                        }
                        if (dragging) {
                            v.translationX = (baseX + dx).coerceIn(-actionsW.toFloat(), 0f)
                            val revealed = v.translationX < -0.5f
                            row.visibility = if (revealed) View.VISIBLE else View.INVISIBLE
                            // 玻璃底跟着位移比例渐显，和卡片滑动同步，不是一下子跳出来
                            boxBg.alpha = (-v.translationX / actionsW * 255f).toInt().coerceIn(0, 255)
                            return true
                        }
                        return false
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (dragging) {
                            dragging = false
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                            val open = v.translationX < -actionsW / 2f
                            if (open) {
                                swipeOpenKey = key
                                row.visibility = View.VISIBLE
                                boxBg.alpha = 255
                                v.animate().translationX(-actionsW.toFloat()).setDuration(180).start()
                            } else {
                                if (swipeOpenKey == key) swipeOpenKey = null
                                row.visibility = View.INVISIBLE
                                boxBg.alpha = 0
                                v.animate().translationX(0f).setDuration(180).start()
                            }
                            return true
                        }
                        return false
                    }
                }
                return false
            }
        })
        return box
    }

    /** 屏蔽该类型（本机隐藏规则）：以后同渠道通知到达自动撤销；当前这类通知撤掉、记录移入回收站 */
    private fun askHideType(g: HistGroup, ch: String) {
        val app = AppMeta.labelFor(packageManager, g.pkg, g.userId)
        val chName = ChanStore.chanName(this, g.pkg, ch, g.userId).ifEmpty { ch }
        val risky = g.pkg in SYSTEM_PKGS || RISKY_CH.any { ch.contains(it, ignoreCase = true) }
        val cnt = History.all(this).count { it.pkg == g.pkg && it.channel == ch && it.userId == g.userId }
        confirmDialog(
            Str.s(R.string.history_032),
            Str.s(R.string.history_033, app, chName, ch) +
                Str.s(R.string.history_034) +
                Str.q(R.plurals.history_035, cnt, cnt) +
                Str.s(R.string.history_036) +
                (if (risky) Str.s(R.string.history_037) else ""),
            Str.s(R.string.history_038), c) {
            val moved = hideTypeNow(this, g.pkg, ch, g.userId, chName, g.entries.firstOrNull()?.imp ?: -1)
            swipeOpenKey = null
            toast(Str.q(R.plurals.history_039, moved, chName, moved))
            forceRefresh()
        }
    }

    /**
     * 滑动操作按钮：圆角卡片 + 上方小图标 + 下方文字（竖排），颜色分主色 / 第三色 / 错误色。
     * 宽度由外面 weight 决定，高度铺满卡片。
     */
    private fun actBtn(label: String, iconRes: Int, fg: Int, onClick: () -> Unit): LinearLayout {
        val bgFill = tint(fg, if (c.isDark) 0.18f else 0.13f)
        val bgStroke = tint(fg, if (c.isDark) 0.34f else 0.26f)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = RippleDrawable(
                ColorStateList.valueOf(tint(fg, 0.22f)),
                rounded(this@HistoryActivity, bgFill, 18, bgStroke, 1),
                null)
            isClickable = true
            setOnClickListener { onClick() }
        }
        val iv = android.widget.ImageView(this).apply {
            setImageResource(iconRes)
            setColorFilter(fg, android.graphics.PorterDuff.Mode.SRC_IN)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
        }
        box.addView(iv)
        box.addView(text(label, fg, Typo.micro, true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(0, dp(4), 0, 0)
        })
        return box
    }

    private fun openApp(pkg: String, app: String, userId: Int = 0) {
        val i = packageManager.getLaunchIntentForPackage(pkg)
        if (i == null) { toast(Str.s(R.string.history_040, app)); return }
        if (userId != 0) {
            // 分身应用在另一个用户空间（如 128）：应用自身不能跨用户启动，走 Root / Shizuku 的 am
            val comp = i.component ?: return
            Thread {
                val r = com.eta.notifmgr.priv.Privilege.of(applicationContext)
                    .exec("am start --user $userId -n ${comp.packageName}/${comp.className}", 6000)
                if (!r.ok) runOnUiThread { toast(Str.s(R.string.history_041, app, (r.err.ifEmpty { r.out }).take(60))) }
            }.start()
            return
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(i)
        } catch (t: Throwable) {
            toast(Str.s(R.string.history_042, app, t.message ?: t.javaClass.simpleName))
        }
    }

    // ---------------- 时间 ----------------

    private fun hhmm(ts: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))

    private fun relTime(ts: Long, now: Long): String {
        val d = now - ts
        return when {
            d < 60_000L -> Str.s(R.string.history_043)
            d < 3_600_000L -> Str.s(R.string.history_044, d / 60_000)
            d < 86_400_000L && isToday(ts, now) -> Str.s(R.string.history_045, d / 3_600_000)
            isYesterday(ts, now) -> Str.s(R.string.history_046)
            d < 86_400_000L -> Str.s(R.string.history_047, d / 3_600_000)
            else -> SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(ts))
        }
    }

    private fun dayKey(ts: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = ts }
        return "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.DAY_OF_YEAR)}"
    }

    private fun isToday(ts: Long, now: Long) = dayKey(ts) == dayKey(now)

    private fun isYesterday(ts: Long, now: Long) = dayKey(ts) == dayKey(now - 86_400_000L)

    private fun toast(s: String) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()
    }
}
