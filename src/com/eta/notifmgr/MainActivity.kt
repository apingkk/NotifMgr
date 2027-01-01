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
 * 「应用」页：全部已装应用（用户 / 系统 / 已放行可切），有通知的优先，可按名称 / 通知数 / 类别数排序。
 * 点应用进它的通知类别页（[ChannelsActivity]）。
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
        val notifs: List<ListenerService.Item>,
        val chanCount: Int,
        val userId: Int = 0
    )

    private lateinit var c: M3
    private lateinit var tvStatus: TextView
    private lateinit var listBox: LinearLayout
    private lateinit var filterRow: LinearLayout
    private lateinit var sv: ScrollView
    private var footer: TextView? = null
    private var lastSig = "?"
    private var chans: Map<String, Pair<Boolean?, List<Chan>>> = emptyMap()
    /** 当前主题指纹，用来发现配色被改了 */
    private var themeKey0 = ""
    private var swRefresh: SwipeRefreshLayout? = null
    private var navHider: NavHider? = null
    /** 搜索词（按应用名 / 包名过滤） */
    private var query = ""
    /** 0 全部 / 1 用户 / 2 系统 / 3 已放行（存 cfg，回来保持上次选的） */
    private var scope = 0
    /** 0 有通知优先 / 1 按名称 / 2 按通知数 / 3 按类别数（存 cfg） */
    private var sortMode = 0
    /** 后台读类别中（防止重复触发） */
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
        c = M3.of(this)
        themeKey0 = Theme.key(this)
        // 筛选 / 排序记住上次选的
        run {
            val sp = getSharedPreferences("cfg", MODE_PRIVATE)
            scope = sp.getInt("app_scope", 0)
            sortMode = sp.getInt("app_sort", 0)
            if (intent.getStringExtra(EXTRA_FILTER) == "allowed") {
                scope = 3
                sp.edit().putInt("app_scope", 3).apply()
            }
        }

        val root = FrameLayout(this).apply { setBackgroundColor(c.surface) }

        // 顶栏容器（标题行 + 状态行 + 搜索 + 筛选）：浮在内容之上，上滑时跟导航栏一起收起
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c.surface)
        }
        root.addView(header, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        header.statusBarPadding()

        val p = dp(16)
        // 顶栏：标题 + 菜单
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(p, dp(14), dp(8), dp(2))
        }
        head.addView(text("应用", c.onSurface, 26f, true), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // 权限方式在 设置 → 权限方式 里改；刷新用下拉刷新
        val menuBtn = roundIconBtn(c, R.drawable.ic_menu_hamburger, "菜单") { v -> showMenu(v) }
        attachIconTip(menuBtn, "菜单", c)
        head.addView(menuBtn)
        header.addView(head, lp())

        tvStatus = text("", c.onSurfaceVariant, 13f).apply {
            setPadding(p, dp(2), p, dp(8))
            setOnClickListener {
                // 未连接时点一下 = 请求系统重新绑定监听器；已连接 = 去系统通知使用权页
                if (Foreground.granted(this@MainActivity) && !ListenerService.connected) {
                    val m = Sh.mode(this@MainActivity)
                    if (m == Mode.ROOT || m == Mode.SHIZUKU) {
                        Foreground.rebind(this@MainActivity, force = true)
                        toast("正在重新连接监听器…")
                    } else {
                        toast("普通模式无法自动重连，请到系统「通知使用权」里把本应用关一次再开")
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
        val search = m3Input("搜索应用 / 包名", c).apply {
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    query = s?.toString()?.trim() ?: ""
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

        listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(12), dp(84))
        }
        // 下拉刷新：重新读类别（force）+ 重读应用列表 + 刷新
        sv = ScrollView(this).apply { addView(listBox) }
        swRefresh = SwipeRefreshLayout(this).apply {
            addView(sv)
            setColorSchemeColors(c.primary)
            setOnRefreshListener {
                val app = applicationContext
                Thread {
                    val m = try { ChanStore.all(app, true) } catch (_: Throwable) { chans }
                    // 下拉刷新时也按系统通知栏重建一次列表（与通知栏对齐）
                    try { ListenerService.syncActive() } catch (_: Throwable) {}
                    runOnUiThread {
                        // 下拉后立刻切 Tab / 退出时 Activity 可能已经 finish，别再动它的视图
                        if (!isFinishing && !isDestroyed) {
                            chans = m
                            reloadApps()
                            forceRefresh()
                        }
                        isRefreshing = false
                    }
                }.start()
            }
        }.progressBelow(header)
        // 导航栏浮在内容之上（FrameLayout 叠层）：上滑隐藏后不会有空白
        val body = FrameLayout(this)
        body.addView(swRefresh, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val nav = bottomNav(c, Tab.APP) { t -> switchTab(t) }
        body.addView(nav, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        listBox.padTopFor(header)
        body.bottomInsetPadding(nav)
        navHider = NavHider(nav, header, this)
        sv.setOnScrollChangeListener { _, _, y, _, old ->
            navHider?.onScroll(y, old)
            val child = sv.getChildAt(0) ?: return@setOnScrollChangeListener
            if (y + sv.height >= child.height - dp(900)) appendNext()
        }
        root.addView(body, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // FrameLayout 里后加的子 View 在上层：内容加完要把顶栏提到最上层，否则 ☰ 点不到
        header.bringToFront()

        setContentView(root)
        m3Window(c)
        // 搜索词（旋转 / 被系统回收后恢复）
        b?.getString(KEY_QUERY)?.takeIf { it.isNotEmpty() }?.let {
            query = it
            search.setText(it)
        }
        buildFilter()
        loadChansAsync(force = false)
        loadAppsAsync()
        refresh()
        if (Sh.mode(this) == null) pickMode()
    }

    // ---------------- 筛选 / 排序 条 ----------------

    private fun buildFilter() {
        filterRow.removeAllViews()
        val scopes = listOf("全部", "用户", "系统", "已放行")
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
        // 分隔线
        filterRow.addView(View(this).apply { setBackgroundColor(tint(c.onSurface, 0.12f)) },
            LinearLayout.LayoutParams(dp(1), dp(18)).apply { marginStart = dp(2); marginEnd = dp(10) })
        // 排序方式
        val sortNames = listOf("有通知优先", "按名称", "按通知数", "按类别数")
        filterRow.addView(chip("排序：${sortNames[sortMode]} ⇅", false) {
            optionsDialog("排序方式", sortNames.mapIndexed { i, n -> (if (i == sortMode) "● " else "○ ") + n }, c) { which ->
                sortMode = which
                getSharedPreferences("cfg", MODE_PRIVATE).edit().putInt("app_sort", which).apply()
                buildFilter()
                forceRefresh()
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun chip(label: String, selected: Boolean, onClick: () -> Unit): TextView =
        text(label, if (selected) c.primary else c.onSurfaceVariant, 12.5f, selected).apply {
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
                                    outClone.add(AppBasic(pk, (lb.ifEmpty { pk }) + " · 分身" + if (uid != 128) " ($uid)" else "", false, uid))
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

    /** 后台读类别（ChanStore 会跑 shell，绝不能在主线程调）；读完回主线程刷新 */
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
            tvStatus.text = if (Foreground.isRebinding()) "监听器未连接 · 正在重新连接…"
                else "监听器未连接 · 点这里重连（长按打开系统设置）"
        } else {
            tvStatus.text = when {
                !g -> "未开启通知使用权 · 点这里去开启"
                else -> "监听器已连接 · 点应用看它的通知类别和正在用的通知"
            }
        }
        tvStatus.setTextColor(if (g && conn) c.onSurfaceVariant else c.error)

        val items = ListenerService.items()
        val itemsMain = items.filter { it.userId == 0 }
        val byPkg = itemsMain.groupBy { it.pkg }
        if (byPkg.keys.any { !chans.containsKey(it) } && !chansLoading) loadChansAsync(force = false)
        if (!appsLoaded && !appsLoading) loadAppsAsync()

        val allow = Capture.allow(this@MainActivity)
        allowSet = allow
        val sig = buildString {
            append(appsStamp).append('|').append(scope).append('|').append(sortMode)
            append('|').append(query).append('|').append(conn).append(g)
            append('|').append(chans.size).append('|').append(allow.hashCode())
            append('|').append(clones.size)
            items.forEach { append(it.key).append(':').append(it.imp).append(';') }
            append('|').append(Hidden.all(this@MainActivity).size)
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
        val byName = compareBy<Row> { it.label.lowercase() }.thenBy { it.pkg }

        // 候选：已装应用（含系统）+ 渠道表里有但不在已装里的 + 正在通知的（都只看主空间）
        val seen = HashMap<String, AppBasic>()
        apps.forEach { seen[it.pkg] = it }
        fun add(pkg: String) {
            if (seen.containsKey(pkg)) return
            seen[pkg] = AppBasic(pkg, LABELS[pkg] ?: AppMeta.label(packageManager, pkg).also { LABELS[pkg] = it }, false)
        }
        chans.keys.forEach { add(it) }
        byPkg.keys.forEach { add(it) }

        val rows = seen.values.filter { keep(it.pkg, it.label, it.system, 0) }.map { a ->
            Row(a.pkg, a.label, a.system, byPkg[a.pkg] ?: emptyList(),
                chans[a.pkg]?.second?.count { !it.deleted } ?: 0)
        }.let { list ->
            when (sortMode) {
                0 -> list.sortedWith { a, b ->
                    val an = a.notifs.isEmpty()
                    val bn = b.notifs.isEmpty()
                    if (an != bn) return@sortedWith if (an) 1 else -1
                    if (!an) {
                        val d = b.notifs.maxOf { it.ts }.compareTo(a.notifs.maxOf { it.ts })
                        if (d != 0) return@sortedWith d
                    }
                    byName.compare(a, b)
                }
                1 -> list.sortedWith(byName)
                2 -> list.sortedWith(compareByDescending<Row> { it.notifs.size }.then(byName))
                3 -> list.sortedWith(compareByDescending<Row> { it.chanCount }.then(byName))
                else -> list
            }
        }

        // 分身应用（顶部区块，勾选写 包名|uN，跟主空间分开）；「系统」筛选下不显示分身
        val cloneRows = if (scope == 2) emptyList() else clones
            .filter { keep(it.pkg, it.label, false, it.userId) }
            .map { a -> Row(a.pkg, a.label, false, items.filter { it.pkg == a.pkg && it.userId == a.userId }, 0, a.userId) }

        listBox.removeAllViews()
        curRows = rows
        rendered = 0

        if (cloneRows.isNotEmpty()) {
            listBox.addView(text("分身应用（${cloneRows.size}）· 只在分身空间里，和主空间分开放行",
                c.onSurfaceVariant, 12.5f, true).apply { setPadding(dp(4), dp(2), dp(4), dp(8)) })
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
                        !appsLoaded -> "正在读取应用列表…"
                        scope == 3 -> "还没有放行的应用。\n在应用卡片右侧把「接管」关掉，就是放行（通知照常留在通知栏）。"
                        else -> "没有匹配的应用。\n换个关键词，或切到「全部」。"
                    },
                    c.onSurfaceVariant, 14f).apply { setPadding(0, dp(8), 0, 0) })
            }
            return
        }
        // 末尾「加载更多」占位，卡片插在它前面（懒加载：一次建 200+ 个卡片太重）
        val f = text("", c.onSurfaceVariant, 12f).apply {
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
            f?.text = "上滑加载更多（已显示 $rendered / ${curRows.size}）"
        } else {
            f?.visibility = View.GONE
        }
        // 建完一批后提示 GC 一次，映射能尽快释放
        sv.postDelayed({ Runtime.getRuntime().gc() }, 600)
    }

    /** 一行应用：图标 + 名称 + 「N 条通知 · M 个类别」+ 按类型分的数量标签 */
    private fun appRow(r: Row): View {
        val pm = packageManager
        val pkg = r.pkg
        val list = r.notifs
        val info = chans[pkg]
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
                startActivity(Intent(this@MainActivity, ChannelsActivity::class.java).putExtra("pkg", pkg))
            }
        }
        row.addView(appIcon(pm, pkg, 46))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(r.label, c.onSurface, 16.5f, true))
        col.addView(text(
            if (list.isEmpty()) "没有通知 · ${chCount} 个类别"
            else "${list.size} 条通知 · ${chCount} 个类别",
            c.onSurfaceVariant, 12.5f).apply { setPadding(0, dp(2), 0, 0) })

        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        val byType = list.groupingBy { ListenerService.typeName(it.imp) }.eachCount()
        listOf("横幅" to TAG_GREEN, "响铃" to TAG_BLUE, "静默" to TAG_PURPLE, "其他" to TAG_GRAY).forEach { (n, color) ->
            val k = byType[n] ?: 0
            if (k > 0) {
                val t = tag(n, color, c.isDark)
                chips.addView(t, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
            }
        }
        val allowOn = allowSet.contains(Capture.appKey(pkg, r.userId))
        if (allowOn) chips.addView(tag("已放行", TAG_BLUE, c.isDark),
            lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        val hid = Hidden.seen(this, pkg).count { Hidden.contains(this, pkg, it) }
        if (hid > 0) chips.addView(tag("已隐藏 $hid", TAG_GRAY, c.isDark),
            lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        if (info?.first == false) chips.addView(tag("总开关已关", TAG_GRAY, c.isDark),
            lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        if (r.system) chips.addView(tag("系统", TAG_GRAY, c.isDark),
            lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (chips.childCount > 0) col.addView(chips)

        row.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) })
        row.addView(text("›", c.onSurfaceVariant, 18f).apply { setPadding(dp(2), 0, 0, 0) })
        // 接管开关：开 = 接管（通知收进「消息」），关 = 放行（照常留在通知栏）
        val sw = FrameLayout(this).apply {
            setPadding(dp(6), dp(6), dp(2), dp(6))
            isClickable = true
            contentDescription = if (allowOn) "已放行 ${r.label}" else "接管中 ${r.label}"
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

    /** 卡片右侧开关：关 = 放行（写白名单并立刻放回已收纳的通知），开 = 重新接管 */
    private fun toggleAllow(r: Row) {
        val key = Capture.appKey(r.pkg, r.userId)
        val tag = r.pkg + if (r.userId != 0) "|u${r.userId}" else ""
        if (allowSet.contains(key)) {
            Capture.removeAllow(this, key)
            toast("已取消放行：${r.label}（重新接管）")
            Diag.d(this, "allow - $tag")
        } else {
            Capture.addAllow(this, key)
            val n = Capture.releaseHeldNow(this, r.pkg, r.userId)
            toast(if (n > 0) "已放行：${r.label}，并释放了 $n 条已收纳的通知" else "已放行：${r.label}（不接管）")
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
