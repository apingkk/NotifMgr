package com.eta.notifmgr

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.content.ComponentName
import android.graphics.Color
import com.eta.notifmgr.priv.Privilege
import android.graphics.drawable.ColorDrawable
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.ScrollView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku

/**
 * 「应用」页：全部已装应用（用户 / 系统 / 已放行可切），有通知的优先，可按名称 / 通知数 / 渠道数排序。
 * 点应用进它的通知渠道页（[ChannelsActivity]）。
 * 每张卡片右侧的开关 = 接管白名单（关掉 = 放行，通知照常留在通知栏）；顶部「分身应用」区块
 * 与主空间分开勾选（键 包名|u128）。原来的「接管白名单」页（AllowActivity）已并入这里。
 */
class MainActivity : Activity() {
    companion object {
        private const val KEY_QUERY = "q"
        /** startActivity 的额外参数：传 "allowed" 打开就停在「已放行」筛选（设置页的「接管白名单」入口用） */
        const val EXTRA_FILTER = "filter"
        /** 应用名缓存（跨实例复用：读 200+ 个应用名会让 PackageManager 把各 APK 资源 mmap 进来） */
        private val LABELS = HashMap<String, String>()
    }

    private class Row(
        val pkg: String,
        val label: String,
        val system: Boolean,
        /** 这个应用最近 48 小时的通知组（来自 History；接管会把通知栏实时项收走，不能用 ListenerService.items 判断「有通知」） */
        val hist: List<HistGroup>,
        val chanCount: Int,
        val userId: Int = 0,
        /** 这个应用（这个用户空间）命中的屏蔽规则数 */
        val hiddenCount: Int = 0,
        /** 这个应用的延时规则数（Snoozed 按包名存，不分用户空间） */
        val snoozeCount: Int = 0
    )

    private lateinit var c: M3
    private lateinit var tvStatus: TextView
    private lateinit var listBox: LinearLayout
    private lateinit var filterRow: LinearLayout
    private lateinit var search: android.widget.EditText
    private lateinit var sv: ScrollView
    private var footer: TextView? = null
    private var lastSig = "?"
    private var chans: Map<String, Pair<Boolean?, List<Chan>>> = emptyMap()
    /** 当前主题指纹，用来发现配色被改了 */
    private var themeKey0 = ""
    private var swRefresh: SwipeRefreshLayout? = null
    /** 搜索词（按应用名 / 包名过滤） */
    private var query = ""
    /** 0 全部 / 1 用户 / 2 系统 / 3 已放行（存 cfg，回来保持上次选的） */
    private var scope = 0
    /** 后台读渠道中（防止重复触发） */
    private var chansLoading = false
    /** 已装应用快照（后台线程读，见 loadAppsAsync） */
    private var apps: List<AppBasic> = emptyList()
    private var appsLoaded = false
    private var appsLoading = false
    private var appsStamp = 0
    /** 当前列表（懒加载用） */
    private var curRows: List<Row> = emptyList()
    private var rendered = 0
    private val CHUNK = 14

    private class AppBasic(val pkg: String, val label: String, val system: Boolean, val userId: Int = 0)

    /** 分身空间的应用（userId != 0）：主空间应用列表里看不到，用 pm 列出来 */
    private var clones: List<AppBasic> = emptyList()
    /** 当前白名单（Capture.allow），refresh 时取一次，给开关与「已放行」筛选共用 */
    private var allowSet: Set<String> = emptySet()

    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ ->
        runOnUiThread { ChanStore.invalidate(); loadChansAsync(force = true); forceRefresh() }
    }
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { refresh(); handler.postDelayed(this, 1000) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        registerBackToMsg(Tab.APP)
        c = M3.of(this)
        themeKey0 = Theme.key(this)
        // 筛选 / 排序记住上次选的
        run {
            val sp = getSharedPreferences("cfg", MODE_PRIVATE)
            scope = sp.getInt("app_scope", 0)
            // 从设置/菜单「接管白名单」跳来时临时停在「已放行」，不写回配置（下次正常打开还是上次手动选的筛选）
            if (intent.getStringExtra(EXTRA_FILTER) == "allowed") scope = 3
        }

        // 公共外壳（顶栏浮层 + 内容滚动 + 底部导航 + 下拉刷新）：见 PageScaffold
        val sc = buildPageScaffold(
            c, Tab.APP,
            onRefresh = { pullRefresh() },
            onScroll = { y, _ ->
                PageState.saveScroll("apps", y)
                val child = sv.getChildAt(0) ?: return@buildPageScaffold
                if (y + sv.height >= child.height - dp(900)) appendNext()
            }
        ) { header ->
            val p = dp(16)
            // 顶栏：标题 + 菜单
            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(p, dp(14), dp(8), dp(2))
            }
            head.addView(text(Str.s(R.string.main_001), c.onSurface, Typo.display, true), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            // 权限方式在 设置 → 权限方式 里改；刷新用下拉刷新
            val menuBtn = roundIconBtn(c, R.drawable.ic_menu_hamburger, Str.s(R.string.main_002)) { v -> showMenu(v) }
            attachIconTip(menuBtn, Str.s(R.string.main_003), c)
            head.addView(menuBtn)
            header.addView(head, lp())

            tvStatus = text("", c.onSurfaceVariant, Typo.caption).apply {
                setPadding(p, dp(2), p, dp(8))
                setOnClickListener {
                    // 未连接时点一下 = 请求系统重新绑定监听器；已连接 = 去系统通知使用权页
                    if (Foreground.granted(this@MainActivity) && !ListenerService.connected) {
                        val m = Sh.mode(this@MainActivity)
                        if (m == Mode.ROOT || m == Mode.SHIZUKU) {
                            Foreground.rebind(this@MainActivity, force = true)
                            toast(Str.s(R.string.main_004))
                        } else {
                            toast(Str.s(R.string.main_005))
                            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        }
                    } else {
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    }
                }
                setOnLongClickListener {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); true
                }
            }
            header.addView(tvStatus, lp())

            // 搜索框（按应用名 / 包名过滤）
            search = m3Input(Str.s(R.string.main_006), c, clearable = true).apply {
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                    override fun afterTextChanged(s: android.text.Editable?) {
                        val q = s?.toString()?.trim() ?: ""
                        if (q == query) return
                        query = q
                        PageState.saveQuery("apps", q)
                        forceRefresh()
                    }
                })
            }
            val searchWrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(0), dp(12), dp(6))
            }
            searchWrap.addView(search, lp())
            header.addView(searchWrap, lp())

            // 筛选 + 排序（用户/系统/全部 + 排序方式）
            filterRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(0), dp(14), dp(8))
            }
            header.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(filterRow)
            }, lp())

        }

        listBox = sc.content
        sv = sc.scroll
        swRefresh = sc.swipe
        // 搜索词（旋转 / 被系统回收后恢复；切 tab 回来从 PageState 取）
        val q0 = b?.getString(KEY_QUERY)?.takeIf { it.isNotEmpty() } ?: PageState.queryOf("apps")
        if (q0.isNotEmpty()) {
            query = q0
            search.setText(q0)
        }
        buildFilter()
        loadChansAsync(force = false)
        loadAppsAsync()
        refresh()
        // 切 tab 回来：恢复上次的滚动位置
        val restoreY = PageState.scrollOf("apps")
        if (restoreY > 0) sv.post { sv.scrollTo(0, restoreY) }
        if (Sh.mode(this) == null) pickMode()
    }

    /** 下拉刷新：重新读渠道（force）+ 重读应用列表 + 刷新 */
    private fun pullRefresh() {
        val app = applicationContext
        Thread {
            val m = try { ChanStore.all(app, true) } catch (_: Throwable) { chans }
            // 下拉刷新时也按系统通知栏重建一次列表（与通知栏对齐）
            try { ListenerService.syncActive() } catch (_: Throwable) { }
            runOnUiThread {
                // 下拉后立刻切 Tab / 退出时 Activity 可能已经 finish，别再动它的视图
                if (!isFinishing && !isDestroyed) {
                    chans = m
                    reloadApps()
                    forceRefresh()
                }
                swRefresh?.isRefreshing = false
            }
        }.start()
    }

    /** ---------------- 筛选条（排序固定：有通知的置顶 → 条数多的在前 → 同数按名称） ---------------- */

    private fun buildFilter() {
        filterRow.removeAllViews()
        val scopes = listOf(Str.s(R.string.main_007), Str.s(R.string.main_008), Str.s(R.string.main_009), Str.s(R.string.main_010))
        scopes.forEachIndexed { i, label ->
            filterRow.addView(chip(label, scope == i) {
                scope = i
                getSharedPreferences("cfg", MODE_PRIVATE).edit().putInt("app_scope", i).apply()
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
                rounded(this@MainActivity,
                    if (selected) tint(c.primary, 0.16f) else c.surfaceContainerLow, 16,
                    if (selected) tint(c.primary, 0.38f) else 0, 1),
                null)
            isClickable = true
            setOnClickListener { onClick() }
        }

    // ---------------- 读取应用列表（后台） ----------------

    /** 重读已装应用（下拉刷新时用） */
    private fun reloadApps() {
        appsLoaded = false
        loadAppsAsync()
    }

    private fun loadAppsAsync() {
        if (appsLoading) return
        appsLoading = true
        val app = applicationContext
        Thread {
            val pm = app.packageManager
            val raw = try { pm.getInstalledApplications(0) } catch (_: Throwable) { emptyList() }
            var n = 0
            val out = raw.map { ai ->
                val pkg = ai.packageName
                val sys = (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                val label = LABELS[pkg] ?: AppMeta.label(pm, pkg).also { LABELS[pkg] = it }
                if (++n % 12 == 0) Runtime.getRuntime().gc()
                AppBasic(pkg, label.ifEmpty { pkg }, sys)
            }
            // 分身空间（用户 128 等）：只列第三方的（-3），跟白名单页原来那块一致
            val outClone = ArrayList<AppBasic>()
            try {
                val r = Privilege.of(app).exec("pm list users", 5000)
                if (r.ok) {
                    Regex("UserInfo\\{(\\d+):").findAll(r.out).map { it.groupValues[1].toInt() }
                        .filter { it != 0 && it < 900 }.forEach { uid ->
                            val rr = Privilege.of(app).exec("pm list packages -3 --user $uid", 5000)
                            if (rr.ok) rr.out.lineSequence()
                                .map { it.trim().removePrefix("package:") }.filter { it.isNotEmpty() }
                                .forEach { pk ->
                                    val lb = LABELS[pk] ?: AppMeta.label(pm, pk).also { LABELS[pk] = it }
                                    outClone.add(AppBasic(pk, (lb.ifEmpty { pk }) + Str.s(R.string.main_011) + if (uid != 128) " ($uid)" else "", false, uid))
                                }
                        }
                }
            } catch (_: Throwable) { }
            runOnUiThread {
                apps = out
                clones = outClone.distinctBy { it.pkg to it.userId }
                    .sortedWith(compareBy<AppBasic> { it.label.lowercase() }.thenBy { it.pkg })
                appsLoaded = true
                appsLoading = false
                appsStamp++
                forceRefresh()
            }
        }.start()
    }

    /** 返回键 / 返回手势：从「应用」页回「消息」页，不直接退出（见 BottomNav.backToMsgTab）。 */
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!backToMsgTab(Tab.APP)) super.onBackPressed()
    }

    override fun onResume() {
        super.onResume()
        if (themeKey0 != Theme.key(this)) { recreate(); return }
        try { Shizuku.addRequestPermissionResultListener(permListener) } catch (_: Throwable) {}
        loadChansAsync(force = false)
        forceRefresh()
        handler.removeCallbacks(tick)
        handler.post(tick)
        // 公共前台风控：保活、监听器对齐/重绑、自动检查更新（见 Foreground）
        Foreground.onResume(this)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
        try { Shizuku.removeRequestPermissionResultListener(permListener) } catch (_: Throwable) {}
    }

    /** 后台读渠道（ChanStore 会跑 shell，绝不能在主线程调）；读完回主线程刷新 */
    private fun loadChansAsync(force: Boolean, done: (() -> Unit)? = null) {
        if (chansLoading) return
        chansLoading = true
        val app = applicationContext
        Thread {
            val m = try { ChanStore.all(app, force) } catch (_: Throwable) { chans }
            runOnUiThread {
                chansLoading = false
                chans = m
                done?.invoke()
                forceRefresh()
            }
        }.start()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_QUERY, query)
    }

    private fun forceRefresh() { lastSig = "?"; refresh() }

    private fun refresh() {
        val g = Foreground.granted(this)
        val conn = ListenerService.connected
        if (g && !conn) {
            // 监听器掉线（进程被杀 / 系统解绑）时，每秒 tick 里节流地尝试重连
            Foreground.rebind(this, force = false)
            tvStatus.text = if (Foreground.isRebinding()) Str.s(R.string.main_012)
                else Str.s(R.string.main_013)
        } else {
            tvStatus.text = when {
                !g -> Str.s(R.string.main_014)
                else -> Str.s(R.string.main_015)
            }
        }
        tvStatus.setTextColor(if (g && conn) c.onSurfaceVariant else c.error)

        // 「有通知」以 History（最近 48 小时的通知组）为准：接管会把通知从通知栏收走，
        // 用 ListenerService.items() 判断的话，开着接管时所有应用都会变成「没有通知」，置顶就失效。
        val hist = History.all(this@MainActivity)
        val histMain = hist.filter { it.userId == 0 }.groupBy { it.pkg }
        if (histMain.keys.any { !chans.containsKey(it) } && !chansLoading) loadChansAsync(force = false)
        if (!appsLoaded && !appsLoading) loadAppsAsync()

        val allow = Capture.allow(this@MainActivity)
        allowSet = allow
        // 标签计数：屏蔽规则（按 包名+用户空间）、延时规则（按包名）；通知数和渠道数在构造 Row 时算
        val hiddenAll = Hidden.all(this@MainActivity)
        // 标签计数：规则按「包名|用户号」分组（和渠道页 / 回收站 / 备份同一套 RuleKey 规则）
        val hiddenBy = RuleKey.countByUser(hiddenAll)
        val snoozeBy = RuleKey.countByUser(Snoozed.all(this@MainActivity).keys)
        val sig = buildString {
            append(appsStamp).append('|').append(scope)
            append('|').append(query).append('|').append(conn).append(g)
            append('|').append(chans.size).append('|').append(allow.hashCode())
            append('|').append(clones.size).append('|').append(History.stamp())
            hist.forEach { append(it.key()).append(':').append(it.count).append(';') }
            append('|').append(hiddenAll.hashCode()).append('|').append(snoozeBy.hashCode())
        }
        if (sig == lastSig) return
        lastSig = sig

        val q = query.lowercase()
        /** 是否显示这一行：0 全部 / 1 用户 / 2 系统 / 3 已放行 */
        fun keep(pkg: String, label: String, system: Boolean, uid: Int): Boolean {
            if (scope == 3) return allow.contains(Capture.appKey(pkg, uid))
            if (scope == 1 && system) return false
            if (scope == 2 && !system) return false
            return q.isEmpty() || pkg.lowercase().contains(q) || label.lowercase().contains(q)
        }
        // 固定排序：有通知的应用置顶 → 通知组数多的在前 → 有屏蔽/延时规则多的在前（跟随通知数量后面）
        // → 按应用名 → 没通知的按应用名
        val byRule = compareByDescending<Row> { it.hist.isNotEmpty() }
            .thenByDescending { it.hist.size }
            .thenByDescending { it.hiddenCount + it.snoozeCount }
            .thenBy { it.label.lowercase() }
            .thenBy { it.pkg }

        // 候选：已装应用（含系统）+ 渠道表里有但不在已装里的 + 最近有通知的（都只看主空间）
        val seen = HashMap<String, AppBasic>()
        apps.forEach { seen[it.pkg] = it }
        fun add(pkg: String) {
            if (seen.containsKey(pkg)) return
            seen[pkg] = AppBasic(pkg, LABELS[pkg] ?: AppMeta.label(packageManager, pkg).also { LABELS[pkg] = it }, false)
        }
        chans.keys.forEach { k -> if (!k.contains('|')) add(k) }   // 分身键 `pkg|uN` 不算主空间候选
        histMain.keys.forEach { add(it) }

        val rows = seen.values.filter { keep(it.pkg, it.label, it.system, 0) }.map { a ->
            Row(a.pkg, a.label, a.system, histMain[a.pkg] ?: emptyList(),
                chans[ChanStore.key(a.pkg, 0)]?.second?.count { !it.deleted } ?: 0,
                hiddenCount = hiddenBy["${a.pkg}|0"] ?: 0,
                snoozeCount = snoozeBy["${a.pkg}|0"] ?: 0)
        }.sortedWith(byRule)

        // 分身应用（顶部区块，勾选写 包名|uN，跟主空间分开）；「系统」筛选下不显示分身
        val cloneRows = if (scope == 2) emptyList() else clones
            .filter { keep(it.pkg, it.label, false, it.userId) }
            .map { a ->
                Row(a.pkg, a.label, false, hist.filter { it.pkg == a.pkg && it.userId == a.userId }, 0, a.userId,
                    hiddenCount = hiddenBy["${a.pkg}|${a.userId}"] ?: 0,
                    snoozeCount = snoozeBy["${a.pkg}|${a.userId}"] ?: 0)
            }
            .sortedWith(byRule)

        listBox.removeAllViews()
        curRows = rows
        rendered = 0

        if (cloneRows.isNotEmpty()) {
            listBox.addView(text(Str.s(R.string.main_016, cloneRows.size),
                c.onSurfaceVariant, Typo.label, true).apply { setPadding(dp(4), dp(2), dp(4), dp(8)) })
            cloneRows.forEach { r -> listBox.addView(appRow(r), lp().apply { bottomMargin = dp(8) }) }
            listBox.addView(View(this).apply {
                setBackgroundColor(tint(c.outlineVariant, 0.5f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(4); bottomMargin = dp(10)
                }
            })
        }

        if (rows.isEmpty()) {
            if (cloneRows.isEmpty()) {
                listBox.addView(text(
                    when {
                        !appsLoaded -> Str.s(R.string.main_017)
                        scope == 3 -> Str.s(R.string.main_018)
                        else -> Str.s(R.string.main_019)
                    },
                    c.onSurfaceVariant, Typo.bodySmall).apply { setPadding(0, dp(8), 0, 0) })
            }
            return
        }
        // 末尾「加载更多」占位，卡片插在它前面（懒加载：一次建 200+ 个卡片太重）
        val f = text("", c.onSurfaceVariant, Typo.label).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(10))
            visibility = View.GONE
        }
        footer = f
        listBox.addView(f, lp())
        appendNext()
    }

    /** 追加一批应用卡片 */
    private fun appendNext() {
        if (curRows.isEmpty() || rendered >= curRows.size) return
        val end = minOf(rendered + CHUNK, curRows.size)
        val f = footer
        for (i in rendered until end) {
            val idx = (listBox.childCount - 1).coerceAtLeast(0)
            listBox.addView(appRow(curRows[i]), idx, lp().apply { bottomMargin = dp(8) })
        }
        rendered = end
        if (rendered < curRows.size) {
            f?.visibility = View.VISIBLE
            f?.text = Str.s(R.string.main_020, rendered, curRows.size)
        } else {
            f?.visibility = View.GONE
        }
        // 建完一批后提示 GC 一次，映射能尽快释放
        sv.postDelayed({ Runtime.getRuntime().gc() }, 600)
    }

    /** 一行应用：图标 + 名称 + 标签（通知 N · 渠道 N · 屏蔽 N · 延时 N · 类型 · 状态） */
    private fun appRow(r: Row): View {
        val pm = packageManager
        val pkg = r.pkg
        val list = r.hist
        val info = chans[ChanStore.key(pkg, r.userId)]
        val totalCh = info?.second?.count { !it.deleted } ?: 0
        val activeCh = list.mapNotNull { it.channel }.distinct().size
        val chCount = maxOf(totalCh, activeCh)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true
            // 淡色卡片块：M3 surfaceContainerLow
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)),
                rounded(this@MainActivity, c.surfaceContainerLow, 16), null)
            setOnClickListener {
                startActivity(Intent(this@MainActivity, ChannelsActivity::class.java)
                    .putExtra("pkg", pkg).putExtra("userId", r.userId))
            }
            contentDescription = rowDesc(r, list.size, chCount)
        }
        row.addView(appIcon(pm, pkg, 46))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(r.label, c.onSurface, Typo.heading, true))

        // 标签行（自动换行）：计数标签（>0 才显示）在前，类型 / 状态标签在后
        val chips = FlowLayout(this, dp(6), dp(6)).apply { setPadding(0, dp(7), 0, 0) }
        fun add(label: String, base: Int) { chips.addView(tag(label, base, c.isDark)) }
        if (list.isNotEmpty()) add(Str.s(R.string.main_021, list.size), c.primary)
        if (chCount > 0) add(Str.s(R.string.main_022, chCount), Tags.GRAY)
        if (r.hiddenCount > 0) add(Str.s(R.string.main_023, r.hiddenCount), c.error)
        if (r.snoozeCount > 0) add(Str.s(R.string.main_024, r.snoozeCount), Tags.AMBER)

        val byType = list.groupingBy { ListenerService.typeName(it.entries.firstOrNull()?.imp ?: 0) }.eachCount()
        listOf(Str.s(R.string.main_025) to Tags.GREEN, Str.s(R.string.main_026) to Tags.BLUE, Str.s(R.string.main_027) to Tags.PURPLE, Str.s(R.string.main_028) to Tags.GRAY).forEach { (n, color) ->
            val k = byType[n] ?: 0
            if (k > 0) add(n, color)
        }
        val allowOn = allowSet.contains(Capture.appKey(pkg, r.userId))
        if (allowOn) add(Str.s(R.string.main_029), Tags.BLUE)
        if (info?.first == false) add(Str.s(R.string.main_030), Tags.GRAY)
        if (r.system) add(Str.s(R.string.main_031), Tags.GRAY)
        if (chips.childCount > 0) col.addView(chips)

        row.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) })
        row.addView(text("›", c.onSurfaceVariant, 18f).apply { setPadding(dp(2), 0, 0, 0) })
        // 接管开关：开 = 接管（通知收进「消息」），关 = 放行（照常留在通知栏）
        val sw = FrameLayout(this).apply {
            setPadding(dp(6), dp(6), dp(2), dp(6))
            isClickable = true
            contentDescription = if (allowOn) Str.s(R.string.main_032, r.label) else Str.s(R.string.main_033, r.label)
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { toggleAllow(r) }
        }
        sw.addView(m3Switch(!allowOn, c))
        row.addView(sw, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_VERTICAL
        })
        return row
    }

    /** TalkBack 整行朗读文案：应用名 + 关键计数（别把一串标签逐字念出来） */
    private fun rowDesc(r: Row, notes: Int, chCount: Int): String = buildString {
        append(r.label)
        if (notes > 0) append(Str.s(R.string.main_034, notes))
        if (chCount > 0) append(Str.s(R.string.main_035, chCount))
        if (r.hiddenCount > 0) append(Str.s(R.string.main_036, r.hiddenCount))
        if (r.snoozeCount > 0) append(Str.s(R.string.main_037, r.snoozeCount))
    }

    /** 卡片右侧开关：关 = 放行（写白名单并立刻放回已收纳的通知），开 = 重新接管 */
    private fun toggleAllow(r: Row) {
        val key = Capture.appKey(r.pkg, r.userId)
        val tag = r.pkg + if (r.userId != 0) "|u${r.userId}" else ""
        if (allowSet.contains(key)) {
            Capture.removeAllow(this, key)
            toast(Str.s(R.string.main_038, r.label))
            Diag.d(this, "allow - $tag")
        } else {
            Capture.addAllow(this, key)
            val n = Capture.releaseHeldNow(this, r.pkg, r.userId)
            toast(if (n > 0) Str.q(R.plurals.main_039, n, r.label, n) else Str.s(R.string.main_040, r.label))
            Diag.d(this, "allow + $tag released=$n")
        }
        forceRefresh()
    }

    /** 右上角菜单：全应用共用一份目录（AppMenu），应用页把「常用」组排最前 */
    private fun showMenu(anchor: View) {
        appMenu(anchor, c, MenuPage.APPS, onRefresh = { forceRefresh() })
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        handleTestPermissionResult(this, requestCode, grantResults)
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }
}
