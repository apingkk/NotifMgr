package com.eta.notifmgr

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku

/**
 * 设置页（摘要优先、详情折叠）：
 * 当前状态 → 权限与后台（权限方式 + 4 项权限 + 后台常驻 + 接管通知）→ 常用操作 → 外观 → 关于 → 工作原理与限制
 */
class SettingsActivity : Activity() {
    private lateinit var c: M3
    private lateinit var content: LinearLayout
    private var report: SelfCheck.Report? = null
    private var checkBusy = false
    private var exportBusy = false
    private var updateBusy = false
    private var modeBusy = false
    private var chansBusy = false

    /** 折叠起来的分组 key（默认收起：工作原理） */
    private val collapsed = mutableSetOf("howto")
    /** 上一次指标网格内容的指纹（判断要不要做入场动画） */
    private var lastTileKey = ""
    /** 自检详情 / 权限说明 是否展开 */
    private var selfCheckOpen = false
    private var permHelpOpen = false
    /** 「接管怎么工作」展开状态 */
    private var captureHelpOpen = false

    /** 当前主题指纹，用来发现配色被改了 */
    private var themeKey0 = ""
    private lateinit var svScroll: ScrollView
    private var navHider: NavHider? = null

    private val permListener = Shizuku.OnRequestPermissionResultListener { _, grant ->
        runOnUiThread {
            Toast.makeText(this, if (grant == android.content.pm.PackageManager.PERMISSION_GRANTED)
                "已授予 Shizuku 权限" else "Shizuku 权限被拒绝", Toast.LENGTH_SHORT).show()
            runSelfCheck()
            forceRefresh()
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        c = M3.of(this)
        themeKey0 = Theme.key(this)
        val rootF = FrameLayout(this).apply { setBackgroundColor(c.surface) }
        // 顶栏：浮在内容之上，上滑时跟导航栏一起收起
        val header = pageHeader(c, "设置", listOf("⟳" to { runSelfCheck() })).apply {
            setBackgroundColor(c.surface)
            statusBarPadding()
        }
        rootF.addView(header, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(84))
        }
        content.padTopFor(header)
        svScroll = ScrollView(this).apply { addView(content) }

        val nav = bottomNav(c, Tab.SET) { t -> switchTab(t) }
        navHider = NavHider(nav, header, this)
        svScroll.setOnScrollChangeListener { _, _, y, _, old -> navHider?.onScroll(y, old) }

        // 导航栏浮在内容之上（叠层），上滑隐藏后没有空白
        val body = FrameLayout(this)
        body.addView(svScroll, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        body.addView(nav, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        body.bottomInsetPadding(nav)
        rootF.addView(body, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // 内容后加会盖住顶栏，把顶栏提到最上层（否则 ⟳ 点不到）
        header.bringToFront()
        setContentView(rootF)
        m3Window(c)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        try { Shizuku.addRequestPermissionResultListener(permListener) } catch (_: Throwable) {}
        if (themeKey0 != Theme.key(this)) applyThemeNow()
        // 顺手清掉已经过期的延时规则（以前定义了 Snoozed.purge 却没人调用）
        try { Snoozed.purge(this) } catch (_: Throwable) {}
        forceRefresh()
        runSelfCheck()
    }

    /** 主题设置变了：整页重建（所有颜色重算，折叠状态归零） */
    private fun applyThemeNow() {
        recreate()
    }

    override fun onPause() {
        super.onPause()
        try { Shizuku.removeRequestPermissionResultListener(permListener) } catch (_: Throwable) {}
    }

    private fun forceRefresh() { refresh() }

    /** 状态自检（后台线程跑 shell，结果回主线程刷新） */
    private fun runSelfCheck() {
        if (checkBusy) return
        checkBusy = true
        val app = applicationContext
        Thread {
            val r = try { SelfCheck.run(app) } catch (t: Throwable) { null }
            runOnUiThread {
                checkBusy = false
                if (r != null) report = r
                refresh()
            }
        }.start()
    }

    private fun refresh() {
        content.removeAllViews()
        val cur = Sh.mode(this)

        sectionStatus()
        // 权限方式 + 接管通知合并成一组（接管不再单独占一组）；屏蔽 / 延时规则统一在「回收站」页
        val allowN = Capture.allow(this).size
        val modeTxt = if (cur == null) "未选择模式" else "${cur.short} 模式"
        group("权限与后台", "perm",
            "$modeTxt · " +
                (if (Capture.enabled(this)) "接管已开启" else "接管已关闭") +
                " · 放行 $allowN 项") { sectionPerm(cur) }
        group("常用操作", "ops") { sectionOps(cur) }
        group("外观", "look") { sectionAppearance() }
        group("关于", "about") { sectionAbout() }
        group("工作原理与限制", "howto") { sectionHowto() }
    }

    // ---------------- 顶部：当前状态 ----------------

    private fun sectionStatus() {
        val r = report
        val box = card(c, c.surfaceContainerHigh, 20, 14)

        val levelColor = when (r?.level) {
            SelfCheck.OK -> Tags.GREEN
            SelfCheck.WARN -> Tags.AMBER
            SelfCheck.FAIL -> c.error
            else -> c.outlineVariant
        }

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(View(this).apply {
            background = rounded(this@SettingsActivity, levelColor, 5)
            layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(10) }
        })
        titleRow.addView(text(if (r == null) "检查中…" else r.title, c.onSurface, Typo.title, true),
            lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (r != null) {
            titleRow.addView(tag(
                when (r.level) {
                    SelfCheck.OK -> "正常"
                    SelfCheck.WARN -> "部分可用"
                    else -> "需处理"
                },
                levelColor, c.isDark
            ))
        }
        box.addView(titleRow)

        if (r != null) {
            // 指标网格（3 列 × 2 行，紧凑）：标签小字 + 值加粗；数据变了才做入场动画，刷新不闪
            val tiles = listOf(
                "权限模式" to (r.mode?.let { "${it.short} 模式" } ?: "未选择"),
                "通知监听服务" to (if (r.connected) "已连接" else "未连接"),
                "接收类型" to (r.types?.let { if ((it and 15) == 15) "全部" else "$it" } ?: "未读取"),
                "应用 / 渠道" to (if (r.apps > 0) "应用 ${r.apps} · 渠道 ${r.channels}" else "—"),
                "屏蔽规则" to "${r.hidden} 条",
                "延时规则" to "${r.snooze} 条"
            )
            val tileKey = tiles.joinToString("|") { it.second } + "|" + c.isDark
            val animate = tileKey != lastTileKey
            lastTileKey = tileKey
            var idx = 0
            tiles.chunked(3).forEach { rowTiles ->
                val rowLl = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                rowTiles.forEachIndexed { i, (label, value) ->
                    val tile = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(10), dp(7), dp(10), dp(7))
                        background = rounded(this@SettingsActivity,
                            tint(c.surfaceContainerLowest, if (c.isDark) 0.55f else 0.75f), 11)
                    }
                    tile.addView(text(label, c.onSurfaceVariant, Typo.micro))
                    tile.addView(text(value, c.onSurface, Typo.bodySmall, true).apply { setPadding(0, dp(1), 0, 0) })
                    // 「已屏蔽 / 已延时」点一下直达回收站对应分栏（规则统一收在回收站里）
                    val jump = when (label) { "屏蔽规则" -> 1; "延时规则" -> 2; else -> -1 }
                    if (jump >= 0) {
                        tile.isClickable = true
                        tile.background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)),
                            rounded(this@SettingsActivity,
                                tint(c.surfaceContainerLowest, if (c.isDark) 0.55f else 0.75f), 11), null)
                        tile.setOnClickListener { TrashActivity.start(this@SettingsActivity, jump) }
                    }
                    if (animate) {
                        tile.alpha = 0f
                        tile.translationY = dp(6).toFloat()
                        tile.animate().alpha(1f).translationY(0f)
                            .setStartDelay(idx * 40L).setDuration(220).start()
                    }
                    idx++
                    rowLl.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (i > 0) marginStart = dp(6)
                    })
                }
                // 不足 3 个时补占位，保持列宽对齐
                for (i in rowTiles.size until 3) {
                    rowLl.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(6) })
                }
                box.addView(rowLl, lp().apply { topMargin = dp(6) })
            }
        }

        // 自检详情（默认折叠）
        box.addView(text(if (selfCheckOpen) "收起自检详情 ▴" else "查看自检详情 ▾",
            c.primary, Typo.caption, true).apply {
            setPadding(0, dp(12), 0, 0)
            isClickable = true
            setOnClickListener { selfCheckOpen = !selfCheckOpen; refresh() }
        })

        if (selfCheckOpen && r != null) {
            r.items.forEach { it ->
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(10), 0, 0)
                }
                val head = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val color = when (it.level) {
                    SelfCheck.OK -> Tags.GREEN
                    SelfCheck.WARN -> Tags.AMBER
                    else -> c.error
                }
                head.addView(text(when (it.level) {
                    SelfCheck.OK -> "✓"; else -> "!"
                }, color, Typo.bodySmall, true))
                head.addView(text("${it.name} · ${it.detail}", c.onSurface, Typo.caption)
                    .apply { setPadding(dp(8), 0, 0, 0) }, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                col.addView(head)
                if (it.hint.isNotEmpty()) {
                    val hint = text(it.hint, if (it.level == SelfCheck.OK) c.onSurfaceVariant else color, Typo.label)
                        .apply { setPadding(dp(20), dp(3), 0, 0) }
                    if (it.name == "通知使用权" && it.level != SelfCheck.OK) {
                        hint.setOnClickListener {
                            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        }
                    }
                    col.addView(hint)
                }
                box.addView(col)
            }
        }
        content.addView(box, lp().apply { topMargin = dp(8) })

        // Root 失效提示（有规则但读不到 / 权限失效时单独提示）
        if (r != null && (r.mode == Mode.ROOT || r.mode == Mode.SHIZUKU) && !r.modeOk &&
            (r.hidden > 0 || r.snooze > 0)) {
            content.addView(text(
                "规则仍保留在本机，但当前读不到系统渠道和总开关（权限模式失效）。",
                c.onSurfaceVariant, Typo.label).apply { setPadding(dp(6), dp(8), dp(6), 0) })
        }
    }

    /** 可折叠分组：点标题行展开/收起；折叠状态存在 collapsed 里，refresh 之后仍然保留 */
    private fun group(title: String, key: String, sub: String = "", body: () -> Unit) {
        val folded = collapsed.contains(key)
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(22), dp(4), dp(10))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.06f)), null, null)
            setOnClickListener {
                if (folded) collapsed.remove(key) else collapsed.add(key)
                refresh()
            }
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(title, c.onSurfaceVariant, Typo.bodySmall, true))
        if (sub.isNotEmpty()) {
            col.addView(text(sub, c.onSurfaceVariant, Typo.micro).apply {
                setPadding(0, dp(2), dp(16), 0)
            })
        }
        head.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(text(if (folded) "▸" else "▾", c.onSurfaceVariant, Typo.bodySmall))
        content.addView(head)
        if (!folded) body()
    }

    // ---------------- 权限方式 + 接管（合并） ----------------

    // ---------------- 常用操作 / 外观 / 关于 ----------------

    private fun sectionOps(cur: Mode?) {
        val box = card(c, c.surfaceContainerLow, 20, 0)
        box.addView(actionRow("重新读取通知渠道", "当前模式：${cur?.title ?: "未选择"}") {
            if (chansBusy) { toast("正在读取…"); return@actionRow }
            chansBusy = true
            toast("正在重新读取渠道…")
            val app = applicationContext
            Thread {
                ChanStore.invalidate()
                val m = ChanStore.all(app, true)   // shell 调用放后台
                val err = ChanStore.suError
                runOnUiThread {
                    chansBusy = false
                    toast(if (err.isEmpty()) "已读取，共 ${m.size} 个应用（含分身空间）" else "读取失败：${err.take(100)}")
                    runSelfCheck()
                    forceRefresh()
                }
            }.start()
        })
        box.addView(divider())
        box.addView(actionRow("正在运行的应用", "进程 · 服务 · 内存（需要 Root 或 Shizuku）") {
            startActivity(Intent(this, RunningActivity::class.java))
        })
        box.addView(divider())
        box.addView(actionRow("导出诊断日志", "不含通知正文") { exportLog() })
        content.addView(box, lp().apply { topMargin = dp(8) })
    }

    /** 权限与后台：权限方式 + 4 项权限（来自 Perms 唯一数据源）+ 后台常驻开关，全在一张卡里 */
    private fun sectionPerm(cur: Mode?) {
        val box = card(c, c.surfaceContainerLow, 20, 0)

        // ---- 权限模式（分段选择器，之前单独一组，现在并进来） ----
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(10))
        }
        top.addView(text("权限模式", c.onSurfaceVariant, Typo.label, true).apply { setPadding(dp(4), 0, 0, dp(8)) })
        val seg = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rounded(this@SettingsActivity, c.surfaceContainerHigh, 14)
        }
        Mode.values().forEach { m ->
            val sel = cur == m
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(4), dp(8), dp(4), dp(8))
                isClickable = true
                background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)),
                    if (sel) rounded(this@SettingsActivity, tint(c.primary, 0.14f), 11) else null, null)
                setOnClickListener { select(m) }
            }
            cell.addView(text(m.short, if (sel) c.primary else c.onSurfaceVariant, Typo.caption, sel)
                .apply { gravity = Gravity.CENTER_HORIZONTAL })
            seg.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(2); marginEnd = dp(2)
            })
        }
        top.addView(seg, lp())

        // 一行结论（失败才用红字）——状态文字来自后台自检结果，主线程不跑 su
        val st = report?.modeText ?: ""
        val ok = cur == Mode.NORMAL || st.startsWith("可用") || st.isEmpty()
        val line = when (cur) {
            Mode.NORMAL -> "普通模式：只能查看并关闭通知、按渠道延时"
            Mode.ROOT -> if (ok) "Root 已授权，可读取通知总开关和渠道。" else st.ifEmpty { "正在检查…" }
            Mode.SHIZUKU -> if (ok) "Shizuku 已授权，可读取通知总开关和渠道。" else st.ifEmpty { "正在检查…" }
            null -> "还没选择权限模式"
        }
        val tvSt = text(line, if (ok) c.onSurfaceVariant else c.error, Typo.label)
            .apply { setPadding(dp(4), dp(8), dp(4), 0) }
        if (cur == Mode.SHIZUKU && Sh.shizukuAlive() && !Sh.shizukuGranted()) {
            tvSt.setOnClickListener { Sh.requestShizukuPermission() }
            tvSt.text = "未授权：点这里向 Shizuku 申请权限"
        }
        top.addView(tvSt)

        top.addView(text(if (permHelpOpen) "收起权限说明 ▴" else "查看权限说明 ▾",
            c.primary, Typo.caption, true).apply {
            setPadding(dp(4), dp(8), dp(4), 0)
            isClickable = true
            setOnClickListener { permHelpOpen = !permHelpOpen; refresh() }
        })
        if (permHelpOpen) {
            top.addView(text(
                "三种权限模式的差别\n" +
                    "· 普通：只使用通知使用权，能查看并关闭通知、按渠道延时和屏蔽；读不到通知总开关和渠道全集。\n" +
                    "· Shizuku：需安装并启动 Shizuku 并授权，可读取总开关、全部渠道、运行中应用。\n" +
                    "· Root：同 Shizuku，走 su。\n\n" +
                    "接收类型（Android 13+ 的通知类型过滤）\n" +
                    "位含义：对话=1、提醒=2、静默=4、常驻=8；3 = 对话+提醒，15 = 全部。\n" +
                    "本应用声明 15；若系统实际是 3，静默通知与常驻（前台服务）通知可能收不到。\n" +
                    "系统策略文件是 /data/system/notification_policy.xml。\n" +
                    "可用 Root 改其中的 types 后重启，但不同 ROM 可能有校验或被系统重新生成，修改后请回来重新自检。",
                c.onSurfaceVariant, Typo.label).apply {
                setLineSpacing(0f, 1.15f)
                setPadding(dp(4), dp(6), dp(4), 0)
            })
        }
        box.addView(top)
        box.addView(divider())

        // ---- 4 项权限（唯一数据源 Perms；每项自带状态 + 直达动作） ----
        Perms.items(this).forEach { p ->
            box.addView(actionRow(p.title, Perms.subText(p)) { p.run(this@SettingsActivity) })
            box.addView(divider())
        }

        // ---- 后台常驻开关 ----
        box.addView(switchRow("后台常驻（前台服务）",
            "在通知栏保留一条常驻通知，避免服务被系统清理；从最近任务中移除后会自动恢复",
            Keep.alive(this)) {
            Keep.setAlive(this, !Keep.alive(this))
            if (Keep.alive(this)) KeepService.start(this) else KeepService.stop(this)
            forceRefresh()
        })
        box.addView(divider())

        // ---- 接管通知（原来单独一组，现在并进「权限与后台」） ----
        val capOn = Capture.enabled(this)
        val allow = Capture.allow(this)
        box.addView(switchRow(
            "接管通知",
            if (capOn) "对所有未放行的应用和渠道生效。新通知会收进本应用并写入通知记录；通知栏只显示一条汇总通知。"
            else "关闭后，通知正常显示在通知栏，只写入通知记录。",
            capOn
        ) {
            Capture.setEnabled(this, !capOn)
            forceRefresh()
            toast(if (!capOn) "已开启接管：通知栏只显示一条汇总通知" else "已关闭接管")
        })
        box.addView(text(
            "开启后，新通知会收进本应用并记入通知记录；通知栏只保留一条汇总通知。已放行的应用和渠道不受影响。",
            c.onSurfaceVariant, Typo.label).apply { setPadding(dp(18), 0, dp(18), dp(4)) })
        box.addView(text(if (captureHelpOpen) "收起接管说明 ▴" else "接管怎么工作 ▾",
            c.primary, Typo.caption, true).apply {
            setPadding(dp(18), dp(6), dp(18), dp(8))
            isClickable = true
            setOnClickListener { captureHelpOpen = !captureHelpOpen; refresh() }
        })
        if (captureHelpOpen) {
            box.addView(text(
                "· 开启时，通知栏里已有的通知也会收进本应用（已放行的除外）\n" +
                    "· 常驻通知（如播放器、VPN）也会收起，24 小时后自动放回；想一直显示可将该应用放行\n" +
                    "· 进入通知记录不会自动放回；要放回请选择菜单「把收起的通知放回通知栏」\n" +
                    "· 不操作也没关系：24 小时后系统会自动放回\n" +
                    "· 本应用发出的通知不会被接管\n" +
                    "· 收起只会移除通知栏里的通知；声音、振动和横幅提醒已经发生",
                c.onSurfaceVariant, Typo.label).apply {
                setLineSpacing(0f, 1.15f)
                setPadding(dp(18), 0, dp(18), dp(10))
            })
        }
        box.addView(divider())
        box.addView(actionRow("已放行的应用和渠道",
            if (allow.isEmpty()) "尚未放行任何应用或渠道（全部接管）。在应用页关闭接管开关即可放行。"
            else "已放行 ${allow.size} 项 · 前往应用页的「已放行」里管理") {
            val i = Intent(this@SettingsActivity, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_FILTER, "allowed")
                .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            startActivity(i)
            overridePendingTransition(0, 0)
            finish()
        })
        box.addView(divider())
        // ---- 常驻通知记录开关（v2.1.0） ----
        val recOng = History.recordOngoing(this)
        box.addView(switchRow(
            "记录常驻通知",
            if (recOng) "记录：播放器、VPN、前台服务等常驻通知也写入通知记录（同一渠道合并为一条）"
            else "不记录：播放器、VPN、前台服务等常驻通知不写入通知记录，仍正常显示在通知栏。",
            recOng
        ) {
            History.setRecordOngoing(this, !recOng)
            forceRefresh()
            toast(if (!recOng) "以后常驻通知也会写入通知记录（同一渠道合并为一条）" else "常驻通知不再写入通知记录")
        })
        content.addView(box, lp().apply { topMargin = dp(8) })
    }

    private fun sectionAppearance() {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(16), dp(14))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { startActivity(Intent(this@SettingsActivity, ThemeActivity::class.java)) }
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text("主题设置", c.onSurface, Typo.body, true))
        col.addView(text(Theme.summary(this), c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(3), 0, 0) })
        row.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(text("›", c.onSurfaceVariant, 18f).apply { setPadding(dp(8), 0, 0, 0) })
        val box = card(c, c.surfaceContainerLow, 20, 0)
        box.addView(row)
        content.addView(box, lp().apply { topMargin = dp(8) })
    }

    private fun sectionAbout() {
        val box = card(c, c.surfaceContainerLow, 20, 0)
        // 检查更新（手动）
        val last = Update.lastCheckAt(this)
        val sub = "当前版本 ${Update.currentVersion(this)}" +
            (if (last > 0) " · 上次检查 ${Hidden.fmtTime(last)}" else " · 还没检查过")
        box.addView(actionRow(if (updateBusy) "正在检查更新…" else "检查更新", sub) { checkUpdateNow() })
        box.addView(divider())
        // 自动检查开关
        box.addView(switchRow(
            "自动检查更新",
            "每天最多一次；只访问 GitHub API，不上传本机数据",
            Update.autoCheck(this)
        ) {
            Update.setAutoCheck(this, !Update.autoCheck(this))
            forceRefresh()
        })
        box.addView(divider())
        box.addView(actionRow("关于", "版本、许可、源码") { startActivity(Intent(this, AboutActivity::class.java)) })
        content.addView(box, lp().apply { topMargin = dp(8) })
    }

    /** 设置页里的开关行（右侧 m3Switch） */
    private fun switchRow(title: String, sub: String, checked: Boolean, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(16), dp(14))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { onClick() }
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(title, c.onSurface, Typo.body, true))
        if (sub.isNotEmpty()) col.addView(text(sub, c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(3), 0, 0) })
        row.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(m3Switch(checked, c))
        return row
    }

    /** 手动检查更新（后台线程请求 GitHub API） */
    private fun checkUpdateNow() {
        if (updateBusy) return
        updateBusy = true
        forceRefresh()
        val app = applicationContext
        Thread {
            val r = Update.check(app)
            if (r.ok) Update.markChecked(app)
            runOnUiThread {
                updateBusy = false
                forceRefresh()
                when {
                    !r.ok -> toast("检查失败：${r.err.take(80)}")
                    r.info != null && r.hasNew -> showUpdateDialog(r.info!!, c, auto = false)
                    r.info != null && Update.compare(r.info!!.version, Update.currentVersion(this)) > 0 -> {
                        // 比当前新但是被「跳过此版本」了 → 明确告诉用户
                        toast("最新版 ${r.info!!.tag} 已被你跳过；去下载可手动装")
                        showUpdateDialog(r.info!!, c, auto = false)
                    }
                    else -> toast("已是最新版本 v${Update.currentVersion(this)}")
                }
            }
        }.start()
    }

    // ---------------- 工作原理与限制（默认折叠） ----------------

    private fun sectionHowto() {
        val box = card(c, c.surfaceContainerLow, 20, 16)
        box.addView(text(
            "本应用不修改渠道开关、重要度、锁屏和铃声设置。\n" +
                "只做三件事：关闭当前通知、按渠道延时、保存本机屏蔽规则。",
            c.onSurface, Typo.caption))
        box.addView(text(
            "1. 关闭当前通知：系统可能拒绝，例如常驻或前台服务通知。\n" +
                "2. 延时通知：该渠道之后的新通知也会自动延时，到期自动恢复。\n" +
                "3. 屏蔽规则：之后同渠道的通知到达时自动关闭。\n" +
                "4. 屏蔽 / 延时规则存在本机（SharedPreferences），重启后仍在；在「回收站 → 屏蔽规则 / 延时规则」里查看、恢复和导出备份。\n" +
                "5. 修改渠道设置请到系统「应用通知设置」。",
            c.onSurfaceVariant, Typo.label).apply {
            setLineSpacing(0f, 1.2f)
            setPadding(0, dp(8), 0, 0)
        })
        box.addView(text(
            "已经关闭的历史通知通常无法找回；屏蔽规则可以取消，但不会重新显示旧通知。\n" +
                "Root 失效后规则仍可能保留，但读不到系统渠道和总开关。",
            Tags.AMBER, Typo.label).apply { setPadding(0, dp(10), 0, 0) })
        content.addView(box, lp().apply { topMargin = dp(8) })
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(tint(c.outlineVariant, 0.55f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            marginStart = dp(18)
        }
    }

    /** 一行可点的操作：标题 + 可选副标题 + 右侧 › */
    private fun actionRow(label: String, sub: String = "", onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(16), dp(14))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { onClick() }
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(label, c.onSurface, Typo.body, true))
        if (sub.isNotEmpty()) {
            col.addView(text(sub, c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(3), 0, 0) })
        }
        row.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(text("›", c.onSurfaceVariant, 18f).apply { setPadding(dp(8), 0, 0, 0) })
        return row
    }

    private fun select(m: Mode) {
        if (modeBusy) return
        modeBusy = true
        toast("正在切换权限模式…")
        val app = applicationContext
        Thread {
            val err = Sh.trySetMode(app, m)   // 会跑 su / 查 Shizuku，不能放主线程
            Diag.d(app, "mode -> ${m.key} err=${err ?: "ok"}")
            runOnUiThread {
                modeBusy = false
                if (err != null) toast(err)
                runSelfCheck()
                forceRefresh()
            }
        }.start()
    }

    /** 导出日志：后台线程拼文本 + 写文件，完成后弹对话框（分享 / 复制路径） */
    private fun exportLog() {
        if (exportBusy) { toast("正在整理日志…"); return }
        exportBusy = true
        toast("正在整理日志…")
        val app = applicationContext
        Thread {
            var file: java.io.File? = null
            var len = 0
            var err: String? = null
            try {
                val text = LogExport.build(app)
                val f = LogExport.save(app, text)
                Diag.d(app, "log exported ${f.name} ${text.length} chars")
                file = f
                len = text.toByteArray(Charsets.UTF_8).size
            } catch (t: Throwable) {
                err = t.toString()
                Diag.d(app, "log export FAILED $err")
            }
            runOnUiThread {
                exportBusy = false
                if (file == null) { toast("导出失败：${err?.take(120) ?: "未知错误"}"); return@runOnUiThread }
                showExportDialog(file, len)
            }
        }.start()
    }

    private fun showExportDialog(f: java.io.File, bytes: Int) {
        val d = Dialog(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(12))
            background = glassBg(c, 28)
        }
        box.addView(text("日志已导出", c.onSurface, Typo.title, true))
        val kb = (bytes + 1023) / 1024
        box.addView(text(
            "文件：${f.absolutePath}\n大小：$kb KB（$bytes 字节）\n\n" +
                "包含：设备与系统版本、应用版本、权限模式、状态自检、屏蔽 / 延时规则摘要、设置、" +
                "listener.log、diag.log、logcat 片段。\n不含通知标题和正文。",
            c.onSurfaceVariant, Typo.caption).apply { setLineSpacing(0f, 1.2f); setPadding(0, dp(12), 0, 0) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        row.addView(button("复制路径", Btn.TEXT, c) {
            try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("log path", f.absolutePath))
                toast("路径已复制")
            } catch (t: Throwable) { toast("复制失败：$t") }
        })
        row.addView(button("分享", Btn.FILLED, c) {
            d.dismiss()
            shareLog(f)
        })
        box.addView(row, lp().apply { topMargin = dp(12) })
        d.setContentView(box)
        dialogWindow(d)
    }

    private fun shareLog(f: java.io.File) {
        try {
            val uri = LogExport.uriFor(f.name)
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "通知管理日志 ${f.name}")
                putExtra(Intent.EXTRA_TEXT, "通知管理（NotifMgr）导出的诊断日志，不含通知正文。")
                clipData = ClipData.newUri(contentResolver, "log", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(i, "分享日志"))
        } catch (t: Throwable) {
            toast("分享失败：${t.message ?: t.toString()}")
        }
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }

}
