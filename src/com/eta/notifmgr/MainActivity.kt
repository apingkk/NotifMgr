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
 * 「应用」页：全部已装应用（用户 / 系统可切），有通知的优先，可按名称 / 通知数 / 类别数排序。
 * 点应用进它的通知类别页（[ChannelsActivity]）。
 */
class MainActivity : Activity() {
    companion object {
        private const val KEY_QUERY = "q"
        /** 应用名缓存（跨实例复用：读 200+ 个应用名会让 PackageManager 把各 APK 资源 mmap 进来） */
        private val LABELS = HashMap<String, String>()
    }

    private class Row(
        val pkg: String,
        val label: String,
        val system: Boolean,
        val notifs: List<ListenerService.Item>,
        val chanCount: Int
    )

    private lateinit var c: M3
    private lateinit var tvStatus: TextView
    private lateinit var listBox: LinearLayout
    private lateinit var filterRow: LinearLayout
    private lateinit var sv: ScrollView
    private var footer: TextView? = null
    private var counter = 0
    private var lastSig = "?"
    private var lastRebindAt = 0L
    private var rebindBusy = false
    private var chans: Map<String, Pair<Boolean?, List<Chan>>> = emptyMap()
    /** 当前主题指纹，用来发现配色被改了 */
    private var themeKey0 = ""
    private var swRefresh: SwipeRefreshLayout? = null
    private var navHider: NavHider? = null
    /** 搜索词（按应用名 / 包名过滤） */
    private var query = ""
    /** 0 全部 / 1 用户 / 2 系统 */
    private var scope = 0
    /** 0 有通知优先 / 1 按名称 / 2 按通知数 / 3 按类别数 */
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

    private class AppBasic(val pkg: String, val label: String, val system: Boolean)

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
        head.addView(roundIconBtn(c, R.drawable.ic_menu_hamburger, "菜单") { v -> showMenu(v) })
        header.addView(head, lp())

        tvStatus = text("", c.onSurfaceVariant, 13f).apply {
            setPadding(p, dp(2), p, dp(8))
            setOnClickListener {
                // 未连接时点一下 = 请求系统重新绑定监听器；已连接 = 去系统通知使用权页
                if (granted() && !ListenerService.connected) {
                    val m = Sh.mode(this@MainActivity)
                    if (m == Mode.ROOT || m == Mode.SHIZUKU) {
                        tryRebind(force = true)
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
        if (Sh.mode(this) == null) chooseMode(first = true)
    }

    // ---------------- 筛选 / 排序 条 ----------------

    private fun buildFilter() {
        filterRow.removeAllViews()
        val scopes = listOf("全部", "用户", "系统")
        scopes.forEachIndexed { i, label ->
            filterRow.addView(chip(label, scope == i) {
                scope = i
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
            runOnUiThread {
                apps = out
                appsLoaded = true
                appsLoading = false
                appsStamp++
                forceRefresh()
            }
        }.start()
    }

    /** 首次启动选权限方式；以后在 设置 → 权限方式 里改 */
    private fun chooseMode(first: Boolean) = modePicker(first)

    private fun modePicker(first: Boolean) {
        val modes = Mode.values()
        val cur = Sh.mode(this)
        val opts = modes.map { m ->
            val mark = if (m == cur) "● " else "○ "
            "$mark${m.title}"
        }
        optionsDialog(if (first) "选择权限方式" else "权限方式", opts, c,
            if (first) "以后可在「设置 → 权限方式」里切换" else "") { which ->
            val m = modes[which]
            val app = applicationContext
            Thread {
                var err: String? = null
                if (m != cur) {
                    err = Sh.trySetMode(app, m)
                    Diag.d(app, "mode -> ${m.key} err=${err ?: "ok"}")
                    if (err != null && first && cur == null) Sh.setMode(app, Mode.NORMAL)
                }
                val m2 = try { ChanStore.all(app, false) } catch (_: Throwable) { chans }
                runOnUiThread {
                    if (err != null) toast(err)
                    chans = m2
                    forceRefresh()
                }
            }.start()
        }
    }

    override fun onResume() {
        super.onResume()
        if (themeKey0 != Theme.key(this)) { recreate(); return }
        try { Shizuku.addRequestPermissionResultListener(permListener) } catch (_: Throwable) {}
        loadChansAsync(force = false)
        // 回到前台时用系统的 activeNotifications 重建一次列表（断连期间的增删都对齐）
        if (granted() && ListenerService.connected) ListenerService.syncActive()
        forceRefresh()
        // 系统（尤其 Honor 的夜间清理）杀掉进程后监听器不会自动重连：
        // 回到前台时主动请求系统重新绑定
        if (granted() && !ListenerService.connected) tryRebind(force = true)
        handler.removeCallbacks(tick)
        handler.post(tick)
        autoCheckUpdate()
        // 保活：后台常驻服务（开关在 设置 → 权限与后台 / 引导页里）
        if (Keep.alive(this)) KeepService.start(this)
    }

    /** 自动检查更新：后台线程，24h 最多一次；发现新版弹一次对话框（关掉开关 or 跳过此版本就不再提示） */
    private fun autoCheckUpdate() {
        if (!Update.shouldAutoCheck(this)) return
        val app = applicationContext
        Thread {
            val r = Update.check(app)
            if (!r.ok) return@Thread        // 自动检查失败不打扰（离线/被墙都静默）
            Update.markChecked(app)
            if (r.hasNew && r.info != null) {
                runOnUiThread { if (!isFinishing) showUpdateDialog(r.info!!, c, auto = true) }
            }
        }.start()
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
        try { Shizuku.removeRequestPermissionResultListener(permListener) } catch (_: Throwable) {}
    }

    /**
     * 监听器掉线后让它重新连上。
     *
     * 背景：AOSP 会记住绑定关系并在进程重启后自动重连，但 Honor 的夜间清理（PowerGenie 睡眠清理）
     * 会把进程连同绑定一起清掉；此时 `requestRebind()` 走的是 ManagedServices.setComponentState()，
     * 发现该监听器本来就不在「snoozed」表里就直接 return，等于没做事（AOSP 16 实测）。
     * 真正有效的是让系统重新走一遍 enable 流程：`cmd notification allow_listener <组件>`，
     * 这一步需要 shell(2000) 或 root(0)，所以只有 Root / Shizuku 模式能做；普通模式只能提示用户去系统设置里重开一次。
     *
     * 节流：非强制时 8 秒最多一次；root/shizuku 的 su 调用放到后台线程。
     */
    private fun tryRebind(force: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        if (!force && now - lastRebindAt < 8000) return false
        if (rebindBusy) return false
        lastRebindAt = now
        // 1) 标准 API：系统把监听器 snooze 掉的情况下有效，先试一下（便宜）
        try {
            NotificationListenerService.requestRebind(ComponentName(this, ListenerService::class.java))
        } catch (_: Throwable) {}
        // 2) Root / Shizuku：用 shell 语义的 allow_listener 重新触发绑定（实测有效）
        val m = Sh.mode(this)
        if (m == Mode.ROOT || m == Mode.SHIZUKU) {
            rebindBusy = true
            val comp = ComponentName(this, ListenerService::class.java).flattenToString()
            Diag.d(this, "rebind requested force=$force mode=${m.key}")
            Thread {
                val r = Privilege.of(this).exec("cmd notification allow_listener $comp", 8000)
                Diag.d(this, "rebind result err=${r.errOrEmpty().ifEmpty { "ok" }} connected=${ListenerService.connected}")
                runOnUiThread {
                    rebindBusy = false
                    forceRefresh()
                }
            }.start()
        }
        return true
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

    private fun granted(): Boolean {
        val s = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return s.contains(packageName)
    }

    private fun forceRefresh() { lastSig = "?"; refresh() }

    private fun refresh() {
        val g = granted()
        val conn = ListenerService.connected
        if (g && !conn) {
            // 监听器掉线（进程被杀 / 系统解绑）时，每秒 tick 里节流地尝试重连
            tryRebind(force = false)
            tvStatus.text = if (rebindBusy) "监听器未连接 · 正在重新连接…"
                else "监听器未连接 · 点这里重连（长按打开系统设置）"
        } else {
            tvStatus.text = when {
                !g -> "未开启通知使用权 · 点这里去开启"
                else -> "监听器已连接 · 点应用看它的通知类别和正在用的通知"
            }
        }
        tvStatus.setTextColor(if (g && conn) c.onSurfaceVariant else c.error)

        val items = ListenerService.items()
        val byPkg = items.groupBy { it.pkg }
        if (byPkg.keys.any { !chans.containsKey(it) } && !chansLoading) loadChansAsync(force = false)
        if (!appsLoaded && !appsLoading) loadAppsAsync()

        val sig = buildString {
            append(appsStamp).append('|').append(scope).append('|').append(sortMode)
            append('|').append(query).append('|').append(conn).append(g)
            append('|').append(chans.size)
            items.forEach { append(it.key).append(':').append(it.imp).append(';') }
            append('|').append(Hidden.all(this@MainActivity).size)
        }
        if (sig == lastSig) return
        lastSig = sig

        // 候选：已装应用（含系统）+ 渠道表里有但不在已装里的 + 正在通知的
        val seen = HashMap<String, AppBasic>()
        apps.forEach { seen[it.pkg] = it }
        fun add(pkg: String) {
            if (seen.containsKey(pkg)) return
            seen[pkg] = AppBasic(pkg, LABELS[pkg] ?: AppMeta.label(packageManager, pkg).also { LABELS[pkg] = it }, false)
        }
        chans.keys.forEach { add(it) }
        byPkg.keys.forEach { add(it) }

        val q = query.lowercase()
        val rows = seen.values.map { a ->
            Row(a.pkg, a.label, a.system, byPkg[a.pkg] ?: emptyList(),
                chans[a.pkg]?.second?.count { !it.deleted } ?: 0)
        }.filter { r ->
            if (scope == 1 && r.system) return@filter false
            if (scope == 2 && !r.system) return@filter false
            if (q.isEmpty()) true
            else r.pkg.lowercase().contains(q) || r.label.lowercase().contains(q)
        }.let { list ->
            val byName = compareBy<Row> { it.label.lowercase() }.thenBy { it.pkg }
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

        listBox.removeAllViews()
        curRows = rows
        rendered = 0
        if (rows.isEmpty()) {
            listBox.addView(text(
                if (appsLoaded) "没有匹配的应用。\n换个关键词，或切到「全部」。"
                else "正在读取应用列表…",
                c.onSurfaceVariant, 14f).apply { setPadding(0, dp(8), 0, 0) })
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
        val hid = Hidden.seen(this, pkg).count { Hidden.contains(this, pkg, it) }
        if (hid > 0) chips.addView(tag("已隐藏 $hid", TAG_GRAY, c.isDark),
            lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        if (r.system) chips.addView(tag("系统", TAG_GRAY, c.isDark),
            lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (chips.childCount > 0) col.addView(chips)

        row.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) })
        row.addView(text("›", c.onSurfaceVariant, 18f).apply { setPadding(dp(6), 0, 0, 0) })
        return row
    }

    private fun showMenu(anchor: View) {
        menuPopup(anchor, c, listOf(
            // 快捷操作
            MenuEntry(R.drawable.ic_menu_add, "测试通知", group = "快捷操作") { postTest() },
            MenuEntry(R.drawable.ic_menu_refresh, "重读类别") {
                if (chansLoading) { toast("正在读取…"); return@MenuEntry }
                toast("正在重新读取类别…")
                loadChansAsync(force = true, done = {
                    toast(if (ChanStore.suError.isEmpty()) "已重新读取类别" else "读取失败：${ChanStore.suError.take(80)}")
                })
            },
            MenuEntry(R.drawable.ic_menu_trash, "清空已记录通知") { askClearList() },
            // 权限与连接
            MenuEntry(R.drawable.ic_menu_bell, "通知使用权", group = "权限与连接") {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            },
            MenuEntry(R.drawable.ic_menu_link, "重绑监听器") {
                val ok = tryRebind(force = true)
                toast(if (ok) "正在重新连接监听器…" else "请求失败，去系统通知使用权页开关一次")
                forceRefresh()
            },
            MenuEntry(R.drawable.ic_menu_battery, "电池优化") { requestIgnoreBatteryOpt() },
            MenuEntry(R.drawable.ic_menu_help, "权限引导") { startActivity(Intent(this, OnboardActivity::class.java)) },
            // 数据与帮助
            MenuEntry(R.drawable.ic_menu_search, "按包名查看", group = "数据与帮助") {
                inputDialog("输入包名", "如 com.tencent.mm", c) { pk ->
                    startActivity(Intent(this, ChannelsActivity::class.java).putExtra("pkg", pk))
                }
            },
            MenuEntry(R.drawable.ic_menu_help, "使用说明") { showHelp() },
            MenuEntry(R.drawable.ic_menu_info, "关于") { startActivity(Intent(this, AboutActivity::class.java)) },
        ))
    }

    /** 清空已记录通知：先确认，并说明不会动系统通知与规则 */
    private fun askClearList() {
        val n = ListenerService.items().size
        if (n == 0) { toast("列表里没有通知"); return }
        confirmDialog("清空已记录通知？",
            "当前列表里有 $n 条通知记录。\n\n" +
                "只会清空本应用这边的列表，不会撤销系统里的通知，也不会删除隐藏或延时规则。\n" +
                "下拉刷新或新通知到达后会重新列出（只要它们还在通知栏里）。",
            "清空", c) {
            ListenerService.clear()
            forceRefresh()
            toast("已清空 $n 条记录")
        }
    }

    /** 使用说明：重点解释「过夜后监听器未连接」的原因和处置 */
    private fun showHelp() {
        val helpText = """
为什么过夜后会显示「监听器未连接」？

• 手机厂商的省电策略（部分机型叫「应用清理 / 睡眠清理 / 智能省电」）会在深夜把后台进程杀掉。
  进程被杀后，系统的通知监听服务不会自动重新绑定，于是隔天打开应用看到的就是「未连接」，
  期间的通知也没有被记录。
• 本应用会在打开时 / 通知使用权已开但未连接时自动重连（Root / Shizuku 下是让系统重新走一遍
  绑定流程，一般几秒内就会显示「监听器已连接」）；也可以点状态行或 ☰ →「重绑监听器」。
  普通模式只能自己去系统「通知使用权」里把开关关一次再打开。

想彻底减少被清理（推荐做一下）：

1. 系统设置 → 应用 → 应用启动管理 → 通知管理器 → 关闭「自动管理」→
   打开「允许自启动 / 允许关联启动 / 允许后台活动」（各家叫法不同）。
2. 最近任务里长按/下拉本应用的卡片 → 加锁（部分系统）。
3. 电池 → 更多电池设置 → 把本应用设为「不限制 / 允许后台高耗电」；
   或点 ⋮ →「电池优化白名单」把本应用加进去。
4. 通知使用权开关保持开启。
5. 设置 → 权限与后台 → 「后台常驻（前台服务）」保持开启（本应用会在通知栏常驻一条）。

说明：没有系统级白名单时，被厂商清理是正常的；能做的是常驻前台服务保活、被杀后自动重连，
以及在「权限引导」里把该开的权限都开齐。
""".trimIndent()
        val d = android.app.Dialog(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(22), dp(24), dp(12))
            background = glassBg(c, 28)
        }
        box.addView(text("使用说明", c.onSurface, 20f, true))
        val body = text(helpText, c.onSurfaceVariant, 13f).apply { setLineSpacing(0f, 1.25f) }
        box.addView(ScrollView(this).apply { addView(body) },
            lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(12) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        row.addView(button("知道了", Btn.TEXT, c) { d.dismiss() })
        box.addView(row, lp().apply { topMargin = dp(6) })
        d.setContentView(box)
        d.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(),
                (resources.displayMetrics.heightPixels * 0.72f).toInt())
            w.setGravity(Gravity.CENTER)
            w.setDimAmount(0.20f)
            applyWindowBlur(w, 30)
        }
        d.show()
    }

    /** 把本应用加进系统电池优化白名单 */
    private fun requestIgnoreBatteryOpt() {
        try {
            val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
            if (pm.isIgnoringBatteryOptimizations(packageName)) {
                toast("本应用已在电池优化白名单里"); return
            }
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData(android.net.Uri.parse("package:$packageName")))
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Throwable) { toast("打不开电池优化设置：$t") }
        }
    }

    private var pendingTest = false

    /** 发测试通知：Android 13+ 需要 POST_NOTIFICATIONS 运行时权限，没授权就先申请 */
    private fun postTest() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pendingTest = true
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1002)
            return
        }
        doPostTest()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1002 && pendingTest) {
            pendingTest = false
            val ok = grantResults.isNotEmpty() && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
            Diag.d(this, "POST_NOTIFICATIONS granted=$ok")
            if (ok) doPostTest()
            else toast("没有通知权限，发不了测试通知")
        }
    }

    private fun doPostTest() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val ch = "test"
        nm.createNotificationChannel(NotificationChannel(ch, "测试", NotificationManager.IMPORTANCE_HIGH))
        val n = Notification.Builder(this, ch)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("测试通知 ${++counter}")
            .setContentText("来自通知管理器自己")
            .setAutoCancel(true)
            .build()
        nm.notify(1000 + counter, n)
        Diag.d(this, "test notification posted count=$counter")
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }
}
