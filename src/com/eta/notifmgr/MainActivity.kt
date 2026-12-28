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
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku

class MainActivity : Activity() {
    private lateinit var c: M3
    private lateinit var tvStatus: TextView
    private lateinit var tvMode: TextView
    private lateinit var listBox: LinearLayout
    private var counter = 0
    private var lastSig = "?"
    private var chans: Map<String, Pair<Boolean?, List<Chan>>> = emptyMap()
    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ ->
        runOnUiThread { ChanStore.invalidate(); chans = ChanStore.all(this, true); forceRefresh() }
    }
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { refresh(); handler.postDelayed(this, 1000) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        c = M3.of(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c.surface)
        }
        root.setOnApplyWindowInsetsListener { v, ins ->
            v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom)
            ins
        }

        val p = dp(16)
        // 顶栏：标题 + 刷新 + 菜单
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(p, dp(14), dp(8), dp(2))
        }
        head.addView(text("通知管理", c.onSurface, 24f, true), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // 权限方式：点一下展开选择（普通 / Shizuku / Root）
        tvMode = pill("", c) { showModePicker() }
        head.addView(tvMode, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        // 「正在运行」快捷入口
        head.addView(pill("▶ 运行", c) { startActivity(Intent(this, RunningActivity::class.java)) },
            lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(2) })
        head.addView(iconBtn("⟳") { chans = ChanStore.all(this, true); forceRefresh() })
        head.addView(iconBtn("⋮") { showMenu() })
        root.addView(head, lp())

        tvStatus = text("", c.onSurfaceVariant, 13f).apply {
            setPadding(p, dp(2), p, dp(8))
            setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        }
        root.addView(tvStatus, lp())

        listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(p, 0, p, dp(16))
        }
        root.addView(ScrollView(this).apply { addView(listBox) },
            lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        m3Window(c)
        chans = ChanStore.all(this, false)
        refresh()
        if (Sh.mode(this) == null) chooseMode(first = true)
    }

    private fun modeShort(m: Mode?): String = when (m) {
        Mode.NORMAL -> "普通"
        Mode.SHIZUKU -> "Shizuku"
        Mode.ROOT -> "Root"
        null -> "权限"
    }

    /** 首次启动选权限方式；以后点顶栏的权限胶囊 / 在 设置 里改 */
    private fun chooseMode(first: Boolean) = modePicker(first)

    private fun showModePicker() = modePicker(false)

    private fun modePicker(first: Boolean) {
        val modes = Mode.values()
        val cur = Sh.mode(this)
        val opts = modes.map { m ->
            val mark = if (m == cur) "● " else "○ "
            "$mark${m.title}\n${m.desc}"
        }
        optionsDialog(if (first) "选择权限方式（以后可在 设置 或顶栏切换）" else "切换权限方式", opts, c) { which ->
            val m = modes[which]
            if (m != cur) {
                val err = Sh.trySetMode(this, m)
                if (err != null) {
                    toast(err)
                    // 选不了就先用普通模式，之后可随时切换
                    if (first && cur == null) Sh.setMode(this, Mode.NORMAL)
                }
            }
            chans = ChanStore.all(this, false)
            forceRefresh()
        }
    }

    private fun iconBtn(label: String, onClick: () -> Unit): TextView =
        text(label, c.onSurface, 20f).apply {
            setPadding(dp(12), dp(6), dp(12), dp(6))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { onClick() }
        }

    override fun onResume() {
        super.onResume()
        try { Shizuku.addRequestPermissionResultListener(permListener) } catch (_: Throwable) {}
        chans = ChanStore.all(this, false)
        forceRefresh()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
        try { Shizuku.removeRequestPermissionResultListener(permListener) } catch (_: Throwable) {}
    }

    private fun granted(): Boolean {
        val s = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return s.contains(packageName)
    }

    private fun forceRefresh() { lastSig = "?"; refresh() }

    private fun refresh() {
        tvMode.text = "${modeShort(Sh.mode(this))} ▾"
        val g = granted()
        val conn = ListenerService.connected
        tvStatus.text = when {
            !g -> "未开启通知使用权 · 点这里去开启"
            !conn -> "监听器未连接 · 重开一次通知使用权开关"
            else -> "监听器已连接 · 点应用看它的通知类别和正在用的通知"
        }
        tvStatus.setTextColor(if (g && conn) c.onSurfaceVariant else c.error)

        val items = ListenerService.items()
        val pkgs = items.map { it.pkg }.distinct()
        if (pkgs.any { !chans.containsKey(it) }) {
            try { chans = ChanStore.all(this, false) } catch (_: Throwable) {}
        }
        val sig = buildString {
            items.forEach { append(it.key).append(':').append(it.imp).append(';') }
            pkgs.forEach { append(it).append('=').append(chans[it]?.second?.size ?: -1).append(',') }
            append(Hidden.all(this@MainActivity).size)
            append('|').append(conn).append(g)
        }
        if (sig == lastSig) return
        lastSig = sig

        listBox.removeAllViews()
        if (items.isEmpty()) {
            listBox.addView(text("当前没有通知。\n点右上 ⟳ 刷新；测试可点右上 ⋮ →「发一条测试通知」。",
                c.onSurfaceVariant, 14f).apply { setPadding(0, dp(8), 0, 0) })
            return
        }
        val by = LinkedHashMap<String, MutableList<ListenerService.Item>>()
        items.forEach { by.getOrPut(it.pkg) { ArrayList() }.add(it) }
        val ordered = by.entries.sortedByDescending { e -> e.value.maxOfOrNull { it.ts } ?: 0L }
        ordered.forEach { (pkg, list) ->
            listBox.addView(appRow(pkg, list))
        }
    }

    /** 一行应用：图标 + 名称 + 「N 条通知 · M 个类别」+ 按类型分的数量标签 */
    private fun appRow(pkg: String, list: List<ListenerService.Item>): View {
        val pm = packageManager
        val name = AppMeta.label(pm, pkg)
        val info = chans[pkg]
        val totalCh = info?.second?.count { !it.deleted } ?: 0
        val activeCh = list.mapNotNull { it.channel }.distinct().size
        val chCount = maxOf(totalCh, activeCh)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(0, dp(14), 0, dp(14))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener {
                startActivity(Intent(this@MainActivity, ChannelsActivity::class.java).putExtra("pkg", pkg))
            }
        }
        row.addView(appIcon(pm, pkg, 52))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(name, c.onSurface, 20f, true))
        col.addView(text("${list.size} 条通知 · ${chCount} 个类别", c.onSurfaceVariant, 14f)
            .apply { setPadding(0, dp(2), 0, 0) })

        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        val byType = list.groupingBy { ListenerService.typeName(it.imp) }.eachCount()
        listOf("横幅" to TAG_GREEN, "响铃" to TAG_BLUE, "静默" to TAG_PURPLE, "其他" to TAG_GRAY).forEach { (n, color) ->
            val k = byType[n] ?: 0
            if (k > 0) {
                val t = tag("$n $k", color, c.isDark)
                chips.addView(t, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
            }
        }
        val hid = Hidden.seen(this, pkg).count { Hidden.contains(this, pkg, it) }
        if (hid > 0) chips.addView(tag("已隐藏 $hid", TAG_GRAY, c.isDark),
            lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(chips)

        row.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(14) })
        return row
    }

    private fun showMenu() {
        optionsDialog("菜单", listOf(
            "正在运行的应用",
            "设置（权限方式 / 已隐藏通知）",
            "打开通知使用权设置",
            "发一条测试通知",
            "按包名查看通知类别…",
            "清空本页列表（不撤销系统通知）",
            "重新读取类别与开关",
            "关于本应用"
        ), c) { which ->
            when (which) {
                0 -> startActivity(Intent(this, RunningActivity::class.java))
                1 -> startActivity(Intent(this, SettingsActivity::class.java))
                2 -> startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                3 -> postTest()
                4 -> inputDialog("输入包名", "如 com.tencent.mm", c) { pk ->
                    startActivity(Intent(this, ChannelsActivity::class.java).putExtra("pkg", pk))
                }
                5 -> { ListenerService.clear(); forceRefresh() }
                6 -> {
                    chans = ChanStore.all(this, true)
                    forceRefresh()
                    toast(if (ChanStore.suError.isEmpty()) "已重新读取类别" else "读取失败：${ChanStore.suError.take(80)}")
                }
                else -> startActivity(Intent(this, AboutActivity::class.java))
            }
        }
    }

    private fun postTest() {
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
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }
}
