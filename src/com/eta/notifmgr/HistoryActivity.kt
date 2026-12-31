package com.eta.notifmgr

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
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
    private lateinit var c: M3
    private lateinit var content: LinearLayout
    private lateinit var filterRow: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var newBar: TextView
    private lateinit var tvSub: TextView
    private var themeKey0 = ""
    private var navHider: NavHider? = null
    private var lastSig = ""
    /** 0 全部 / 1 现在(10 分钟内) / 2 1-24 小时前 / 3 昨天 */
    private var filter = 0
    /** false = 最新在前；true = 最早在前 */
    private var asc = false
    private val expanded = HashSet<String>()
    /** 当前左滑展开的卡片 key（同时只开一个） */
    private var swipeOpenKey: String? = null
    /** key → 可平移的卡片 View（重建后要重新登记，才能把已展开的卡复位） */
    private val swipeViews = HashMap<String, View>()
    /** key → 卡片底下那排操作按钮（收起时要藏起来，防止半透明玻璃底透出来） */
    private val swipeRows = HashMap<String, View>()
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            val changed = History.stamp() != builtStamp
            // 有展开的组时暂停自动刷新，免得正在看的内容被重建、点错条目
            if (changed && expanded.isNotEmpty()) {
                // 正在展开看内容 → 不重建列表，只提示有新记录
                if (newBar.visibility != View.VISIBLE) {
                    newBar.visibility = View.VISIBLE
                    newBar.text = "有新记录 · 点这里刷新"
                }
            } else {
                refresh()
            }
            handler.postDelayed(this, 2000)
        }
    }
    /** 上一次真正建列表时的版本号 */
    private var builtStamp = ""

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

        val root = FrameLayout(this).apply { setBackgroundColor(c.surface) }

        // 顶栏容器（标题 + 筛选条 + 新记录提示）：浮在内容之上，上滑时跟导航栏一起收起
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c.surface)
        }
        root.addView(header, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        header.statusBarPadding()

        // 顶栏：标题 26f（与其它 tab 页一致）+ 右侧三个图标按钮（放回 / 回收站 / 清空）
        header.addView(topBar(c, "消息", onBack = null,
            icons = listOf(
                TopIcon(R.drawable.ic_menu_restore, "把收纳的通知放回") { releasePending(manual = true) },
                TopIcon(R.drawable.ic_menu_trash, "回收站") {
                    startActivity(Intent(this@HistoryActivity, TrashActivity::class.java))
                },
                TopIcon(R.drawable.ic_menu_clear, "清空历史通知") { askClear() }
            ),
            titleSize = 26f), lp())

        // 标题下的副标题：条数 + 存储说明（数量会随刷新变，所以自己拿着 TextView）
        tvSub = text("", c.onSurfaceVariant, 12.5f).apply { setPadding(dp(18), 0, dp(16), dp(8)) }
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

        // 有新记录提示条（展开查看时暂停自动刷新，点了才重建）
        newBar = text("有新记录 · 点这里刷新", c.onPrimary, 12.5f, true).apply {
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

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), dp(96))
        }
        scroll = ScrollView(this).apply { addView(content) }

        // 导航栏浮在内容之上（FrameLayout 叠层）：上滑隐藏后不会有空白
        val body = FrameLayout(this)
        body.addView(scroll, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val nav = bottomNav(c, Tab.MSG) { t -> switchTab(t) }
        body.addView(nav, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        content.padTopFor(header)
        body.bottomInsetPadding(nav)
        navHider = NavHider(nav, header, this)
        scroll.setOnScrollChangeListener { _, _, y, _, old -> navHider?.onScroll(y, old) }
        root.addView(body, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // FrameLayout 里后加的子 View 在上层：内容加完要把顶栏提到最上层，否则顶栏点不到
        header.bringToFront()

        setContentView(root)
        m3Window(c)
        buildFilter()
        refresh()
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
        // 进 App 就把还收纳着的通知放回通知栏（原通知原样回来，不会丢）
        releasePending()
    }

    /**
     * 把「还收纳着」的通知放回通知栏：snooze(key, 1) → 原通知立刻回来。
     * 一次最多放 30 条，免得一次弹太多。
     */
    private fun releasePending(manual: Boolean = false) {
        val pend = History.pendingRelease(this)
        if (pend.isEmpty()) { if (manual) toast("没有要放回的通知"); return }
        var ok = 0
        pend.take(30).forEach { g ->
            if (ListenerService.releaseHeld(g.fkey)) {
                History.markReleased(this, g.key())
                ok++
            }
        }
        if (ok > 0) {
            val more = if (pend.size > 30) "（还有 ${pend.size - 30} 条，下次再放）" else ""
            toast("已把 $ok 条收纳的通知放回通知栏$more")
        } else if (manual) {
            toast("放回失败：监听器还没连上")
        }
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }

    private fun askClear() {
        val n = History.count(this)
        if (n == 0) { toast("历史记录是空的"); return }
        confirmDialog("清空历史通知？",
            "会删掉 $n 条历史记录。\n\n" +
                "只会清空本机的历史记录，不影响正在通知栏里的通知，也不动隐藏 / 延时规则。\n\n" +
                "提示：通知栏里还在的通知会在下次同步时被重新记进来；之后新到的通知也照常记录。",
            "清空", c) {
            // 还收纳在系统里的（snooze 着）也一并撤掉，不然 24h 后会自己冒回来
            History.all(this).forEach { g ->
                if (g.fkey.isNotEmpty() && g.relTs == 0L) {
                    try { ListenerService.cancelKey(g.fkey) } catch (_: Throwable) { }
                }
            }
            History.clear(this)
            expanded.clear()
            refresh()
            toast("已清空 $n 条；通知栏里还在的通知会重新记录")
        }
    }

    // ---------------- 筛选 / 排序 条 ----------------

    private fun buildFilter() {
        filterRow.removeAllViews()
        val labels = listOf("全部", "现在", "1-24 小时前", "昨天")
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
        // 分隔线
        filterRow.addView(View(this).apply { setBackgroundColor(tint(c.onSurface, 0.12f)) },
            LinearLayout.LayoutParams(dp(1), dp(18)).apply { marginStart = dp(2); marginEnd = dp(10) })
        // 时间排序开关
        filterRow.addView(chip(if (asc) "最早在前 ⇅" else "最新在前 ⇅", false) {
            asc = !asc
            getSharedPreferences("cfg", MODE_PRIVATE).edit().putBoolean("hist_asc", asc).apply()
            buildFilter()
            forceRefresh()
        })
    }

    private fun chip(label: String, selected: Boolean, onClick: () -> Unit): TextView =
        text(label, if (selected) c.primary else c.onSurfaceVariant, 12.5f, selected).apply {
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
        val sig = History.stamp() + "|" + c.isDark + "|" + filter + "|" + asc + "|" + expanded.hashCode()
        if (sig == lastSig) return
        lastSig = sig
        builtStamp = History.stamp()
        if (::newBar.isInitialized) newBar.visibility = View.GONE
        val keepY = scroll.scrollY

        val now = System.currentTimeMillis()
        val all = History.all(this)
        val list = all.filter { match(it, now) }.let { if (asc) it.sortedBy { g -> g.lastTs } else it }

        content.removeAllViews()
        swipeViews.clear()
        swipeRows.clear()
        tvSub.text = "共 ${all.size} 条 · 仅存本机 · 不上传"

        if (list.isEmpty()) {
            content.addView(text(
                if (all.isEmpty()) "还没有历史记录。\n收到过的通知会记在这里（本机保存，最多 ${History.MAX_GROUPS} 条通知）。"
                else "这个时间范围内没有记录。\n换个筛选项看看。",
                c.onSurfaceVariant, 14f).apply { setPadding(0, dp(8), 0, 0) })
            scroll.post { scroll.scrollTo(0, 0) }
            return
        }
        list.forEach { g ->
            content.addView(swipeWrap(g, card(g, now)), lp().apply { bottomMargin = dp(8) })
        }
        // 重建后尽量回到原位置（不是展开/收起导致的跳动）
        scroll.post { scroll.scrollTo(0, keepY.coerceAtMost(scroll.getChildAt(0)?.height ?: keepY)) }
    }

    /** 筛选命中：按这组最近一次的时间算 */
    private fun match(g: HistGroup, now: Long): Boolean {
        val ts = g.lastTs
        val d = now - ts
        return when (filter) {
            1 -> d <= 10 * 60_000L
            2 -> d > 10 * 60_000L && d <= 24 * 3600_000L
            3 -> isYesterday(ts, now)
            else -> true
        }
    }

    private fun card(g: HistGroup, now: Long): View {
        val pm = packageManager
        val app = AppMeta.label(pm, g.pkg)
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
            contentDescription = "$app ${g.title}，${g.count} 条"
        }

        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP }
        head.addView(appIcon(pm, g.pkg, 36))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val line1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        line1.addView(text(app, c.onSurfaceVariant, 12.5f), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        line1.addView(text(relTime(g.lastTs, now), c.onSurfaceVariant, 12f))
        col.addView(line1)
        col.addView(text(g.title.ifEmpty { "（无标题）" }, c.onSurface, 15.5f, true)
            .apply { setPadding(0, dp(2), 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        if (!open && g.latestText.isNotEmpty()) {
            col.addView(text(g.latestText, c.onSurfaceVariant, 13.5f).apply {
                setPadding(0, dp(3), 0, 0); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            })
        }
        head.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })

        // 右侧：条数角标 + 折叠箭头
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        if (g.count > 1) {
            right.addView(text("${g.count}", c.primary, 12f, true).apply {
                setPadding(dp(7), dp(2), dp(7), dp(2))
                background = rounded(this@HistoryActivity, tint(c.primary, 0.14f), 9)
            })
            right.addView(text(if (open) "⌃" else "⌄", c.onSurfaceVariant, 16f)
                .apply { setPadding(0, dp(2), 0, 0) })
        } else {
            right.addView(text(if (open) "⌃" else "⌄", c.onSurfaceVariant, 16f))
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
                    setOnClickListener { openApp(g.pkg, app) }
                }
                row.addView(text(hhmm(e.ts), c.onSurfaceVariant, 11.5f)
                    .apply { setPadding(0, dp(2), 0, 0); minWidth = dp(40) })
                row.addView(text(e.text.ifEmpty { "（无内容）" }, c.onSurface, 13.5f),
                    lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
                if (i == 0) row.addView(text("最新", c.primary, 11f, true).apply {
                    setPadding(dp(6), dp(1), dp(6), dp(1))
                    background = rounded(this@HistoryActivity, tint(c.primary, 0.14f), 8)
                }, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })
                card.addView(row, lp())
            }
            // 底部：打开应用
            val openBtn = text("打开 $app ›", c.primary, 13f, true).apply {
                setPadding(dp(12), dp(7), dp(12), dp(7))
                background = RippleDrawable(ColorStateList.valueOf(tint(c.primary, 0.14f)),
                    rounded(this@HistoryActivity, tint(c.primary, 0.10f), 14,
                        tint(c.primary, 0.26f), 1), null)
                isClickable = true
                setOnClickListener { openApp(g.pkg, app) }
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

    /** 白名单键：优先 包名|渠道，没有渠道就用整包 */
    private fun allowKeyFor(g: HistGroup): String =
        if (!g.channel.isNullOrEmpty()) "${g.pkg}|${g.channel}" else g.pkg

    /** 当前命中的白名单键（整包 or 渠道），没命中返回 null */
    private fun allowMatched(g: HistGroup): String? {
        val a = Capture.allow(this)
        if (a.contains(g.pkg)) return g.pkg
        val k = allowKeyFor(g)
        if (a.contains(k)) return k
        return null
    }

    private fun collapseSwipe(animate: Boolean = true) {
        val k = swipeOpenKey ?: return
        swipeOpenKey = null
        swipeRows[k]?.let { r -> if (!animate) r.visibility = View.INVISIBLE else r.postDelayed({ r.visibility = View.INVISIBLE }, 160) }
        val v = swipeViews[k] ?: return
        if (animate) v.animate().translationX(0f).setDuration(160).start()
        else { v.animate().cancel(); v.translationX = 0f }
    }

    /** 把卡片包成可左滑的：底下露出 2 个操作（白名单 / 删除） */
    private fun swipeWrap(g: HistGroup, card: View): View {
        val key = g.key()
        val actionsW = dp(150)
        val box = FrameLayout(this)

        // ---- 底层：右侧两个操作按钮 ----
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(actionsW, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END)
        }
        val matched = allowMatched(g)
        row.addView(actBtn(if (matched != null) "取消白名单" else "加白名单", c.primary) {
            if (matched != null) {
                Capture.removeAllow(this, matched)
                toast("已取消白名单：" + g.pkg + (if (g.channel != null && matched == allowKeyFor(g)) " · ${g.channel}" else ""))
            } else {
                val k = allowKeyFor(g)
                Capture.addAllow(this, k)
                toast("已加白名单：$k（接管通知时放行）")
            }
            collapseSwipe(animate = false)
            forceRefresh()
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(4) })

        row.addView(actBtn("删除", c.error) {
            val title = g.title.ifEmpty { g.latestText }.ifEmpty { "（无标题）" }
            if (History.remove(this, key)) {
                if (g.fkey.isNotEmpty() && g.relTs == 0L) {
                    try { ListenerService.cancelKey(g.fkey) } catch (_: Throwable) { }
                }
                toast("已删除「$title」· 可在回收站找回")
                swipeOpenKey = null
                expanded.remove(key)
                forceRefresh()
            } else toast("这条已经不在列表里了")
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        // 平时藏起来：卡片是半透明玻璃底，按钮垫在下面会透出来
        row.visibility = View.INVISIBLE
        box.addView(row)

        // ---- 上层：卡片本身（可平移）----
        card.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        box.addView(card)
        swipeViews[key] = card
        swipeRows[key] = row
        if (swipeOpenKey == key) {
            card.translationX = -actionsW.toFloat()
            row.visibility = View.VISIBLE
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
                            row.visibility = if (v.translationX < -0.5f) View.VISIBLE else View.INVISIBLE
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
                                v.animate().translationX(-actionsW.toFloat()).setDuration(180).start()
                            } else {
                                if (swipeOpenKey == key) swipeOpenKey = null
                                row.visibility = View.INVISIBLE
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

    /** 滑动操作按钮：淡底 + 圆角 + 文字居中（宽度由外面 weight 决定） */
    private fun actBtn(label: String, fg: Int, onClick: () -> Unit): TextView =
        text(label, fg, 12.5f, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(4), 0, dp(4), 0)
            background = RippleDrawable(ColorStateList.valueOf(tint(fg, 0.14f)),
                rounded(this@HistoryActivity, tint(fg, 0.12f), 14, tint(fg, 0.26f), 1), null)
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun openApp(pkg: String, app: String) {
        val i = packageManager.getLaunchIntentForPackage(pkg)
        if (i == null) { toast("「$app」没有可以启动的界面"); return }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(i)
        } catch (t: Throwable) {
            toast("打不开「$app」：${t.message ?: t.javaClass.simpleName}")
        }
    }

    // ---------------- 时间 ----------------

    private fun hhmm(ts: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))

    private fun relTime(ts: Long, now: Long): String {
        val d = now - ts
        return when {
            d < 60_000L -> "刚刚"
            d < 3_600_000L -> "${d / 60_000} 分钟前"
            d < 86_400_000L && isToday(ts, now) -> "${d / 3_600_000} 小时前"
            isYesterday(ts, now) -> "昨天"
            d < 86_400_000L -> "${d / 3_600_000} 小时前"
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
