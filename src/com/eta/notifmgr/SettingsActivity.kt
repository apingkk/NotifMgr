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
 * 当前状态 → 权限方式 → 规则 → 常用操作 → 系统设置 → 外观 → 关于 → 工作原理与限制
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

    /** 折叠起来的分组 key（默认收起：规则 / 工作原理） */
    private val collapsed = mutableSetOf("rules", "howto")
    /** 自检详情 / 权限说明 是否展开 */
    private var selfCheckOpen = false
    private var permHelpOpen = false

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
        group("权限方式", "mode") { sectionMode(cur) }
        group("规则", "rules") { sectionRules() }
        group("接管通知", "capture") { sectionCapture() }
        group("常用操作", "ops") { sectionOps(cur) }
        group("系统设置", "sys") { sectionSys() }
        group("权限与后台", "perm") { sectionPerm() }
        group("外观", "look") { sectionAppearance() }
        group("关于", "about") { sectionAbout() }
        group("工作原理与限制", "howto") { sectionHowto() }
    }

    // ---------------- 顶部：当前状态 ----------------

    private fun sectionStatus() {
        val r = report
        val box = card(c, c.surfaceContainerHigh, 20, 16)

        val levelColor = when (r?.level) {
            SelfCheck.OK -> TAG_GREEN
            SelfCheck.WARN -> COLOR_WARN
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
        titleRow.addView(text(if (r == null) "检查中…" else r.title, c.onSurface, 20f, true),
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
            val lines = ArrayList<String>()
            lines.add("${r.mode?.short ?: "未选权限"} 模式 · ${if (r.connected) "已连接" else "未连接"}")
            if (r.apps > 0) lines.add("${r.apps} 个应用 / ${r.channels} 个类别")
            lines.add(if (r.types != null) "接收类型：${r.types}（${SelfCheck.describe(r.types)}）"
            else "接收类型：未读取（需 Root / Shizuku）")
            lines.add("隐藏规则 ${r.hidden} · 延时规则 ${r.snooze}")
            lines.forEach { ln ->
                box.addView(text(ln, c.onSurfaceVariant, 13f).apply { setPadding(0, dp(4), 0, 0) })
            }
        }

        // 自检详情（默认折叠）
        box.addView(text(if (selfCheckOpen) "收起自检详情 ▴" else "查看自检详情 ▾",
            c.primary, 13.5f, true).apply {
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
                    SelfCheck.OK -> TAG_GREEN
                    SelfCheck.WARN -> COLOR_WARN
                    else -> c.error
                }
                head.addView(text(when (it.level) {
                    SelfCheck.OK -> "✓"; else -> "!"
                }, color, 14f, true))
                head.addView(text("${it.name} · ${it.detail}", c.onSurface, 13f)
                    .apply { setPadding(dp(8), 0, 0, 0) }, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                col.addView(head)
                if (it.hint.isNotEmpty()) {
                    val hint = text(it.hint, if (it.level == SelfCheck.OK) c.onSurfaceVariant else color, 12f)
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
                "规则仍保留在本机，但当前读不到系统类别和总开关（权限方式失效）。",
                c.onSurfaceVariant, 12f).apply { setPadding(dp(6), dp(8), dp(6), 0) })
        }
    }

    /** 可折叠分组：点标题行展开/收起；折叠状态存在 collapsed 里，refresh 之后仍然保留 */
    private fun group(title: String, key: String, body: () -> Unit) {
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
        head.addView(text(title, c.onSurfaceVariant, 14f, true), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(text(if (folded) "▸" else "▾", c.onSurfaceVariant, 14f))
        content.addView(head)
        if (!folded) body()
    }

    // ---------------- 权限方式 ----------------

    private fun sectionMode(cur: Mode?) {
        val seg = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rounded(this@SettingsActivity, c.surfaceContainerLow, 14)
        }
        Mode.values().forEach { m ->
            val sel = cur == m
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(4), dp(8), dp(4), dp(8))
                isClickable = true
                background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)),
                    if (sel) rounded(this@SettingsActivity, tint(c.primary, 0.12f), 11) else null, null)
                setOnClickListener { select(m) }
            }
            cell.addView(text(m.short, if (sel) c.primary else c.onSurfaceVariant, 13.5f, sel)
                .apply { gravity = Gravity.CENTER_HORIZONTAL })
            seg.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(2); marginEnd = dp(2)
            })
        }
        content.addView(seg, lp().apply { topMargin = dp(4) })

        // 一行结论（失败才用红字）——状态文字来自后台自检结果，主线程不跑 su
        val st = report?.modeText ?: ""
        val ok = cur == Mode.NORMAL || st.startsWith("可用") || st.isEmpty()
        val line = when (cur) {
            Mode.NORMAL -> "普通模式：只能查看、撤销、延时通知"
            Mode.ROOT -> if (ok) "Root 已授权，可读取通知总开关和类别。" else st.ifEmpty { "正在检查…" }
            Mode.SHIZUKU -> if (ok) "Shizuku 已授权，可读取通知总开关和类别。" else st.ifEmpty { "正在检查…" }
            null -> "还没选过权限方式"
        }
        val tvSt = text(line, if (ok) c.onSurfaceVariant else c.error, 13f)
            .apply { setPadding(dp(6), dp(8), dp(6), 0) }
        if (cur == Mode.SHIZUKU && Sh.shizukuAlive() && !Sh.shizukuGranted()) {
            tvSt.setOnClickListener { Sh.requestShizukuPermission() }
            tvSt.text = "未授权：点这里向 Shizuku 申请权限"
        }
        content.addView(tvSt)

        // 权限说明（默认折叠）
        content.addView(text(if (permHelpOpen) "收起权限说明 ▴" else "查看权限说明 ▾",
            c.primary, 13f, true).apply {
            setPadding(dp(6), dp(8), dp(6), 0)
            isClickable = true
            setOnClickListener { permHelpOpen = !permHelpOpen; refresh() }
        })
        if (permHelpOpen) {
            content.addView(text(
                "三种权限方式的差别\n" +
                    "· 普通：只用通知使用权，能看通知、撤销、延时、隐藏；读不到通知总开关和类别全集。\n" +
                    "· Shizuku：需安装并启动 Shizuku 并授权，可读取总开关、全部类别、运行中应用。\n" +
                    "· Root：同 Shizuku，走 su。\n\n" +
                    "接收类型（Android 13+ 的通知类型过滤）\n" +
                    "位含义：对话=1、提醒=2、静默=4、常驻=8；3 = 对话+提醒，15 = 全部。\n" +
                    "本应用声明 15；若系统实际是 3，静默通知与常驻（前台服务）通知可能收不到。\n" +
                    "系统策略文件是 /data/system/notification_policy.xml。\n" +
                    "可用 Root 改其中的 types 后重启，但不同 ROM 可能有校验或被系统重新生成，修改后请回来重新自检。",
                c.onSurfaceVariant, 12f).apply {
                setLineSpacing(0f, 1.15f)
                setPadding(dp(6), dp(6), dp(6), 0)
            })
        }
    }

    // ---------------- 规则（摘要 + 入口） ----------------

    private fun sectionCapture() {
        val on = Capture.enabled(this)
        val allow = Capture.allow(this)
        val box = card(c, c.surfaceContainerLow, 20, 0)
        box.addView(switchRow(
            "接管全部通知",
            if (on) "通知到达后立刻收进「历史通知」，通知栏只留一条聚合常驻通知"
            else "关闭时：通知正常留在通知栏，只记历史",
            on
        ) {
            Capture.setEnabled(this, !on)
            forceRefresh()
            toast(if (!on) "已开启接管，通知栏会只留一条聚合通知" else "已关闭接管")
        })
        box.addView(divider())
        box.addView(text(
            "接管 = 收到 → 记历史 → 立刻撤销，用一条常驻通知汇总。\n" +
                "· 常驻通知、本应用自己的通知不接管\n" +
                "· 声音 / 振动 / 横幅已经发生了，撤销只能去掉通知栏里的残留\n" +
                "· 锁屏和下拉里看到的是聚合通知，详情要点进历史通知\n" +
                "· 想少被打扰可配合系统「免打扰」用",
            c.onSurfaceVariant, 12f).apply { setPadding(dp(18), dp(10), dp(18), dp(12)) })
        box.addView(divider())
        box.addView(actionRow("接管白名单", if (allow.isEmpty()) "没有放行的应用 / 渠道（全部接管）" else "${allow.size} 项：${allow.joinToString("、").take(40)}") {
            showAllowList()
        })
        content.addView(box, lp().apply { topMargin = dp(8) })
    }

    /** 白名单管理：列出已有包（点一下移除），底部可添加 */
    private fun showAllowList() {
        val dlg = android.app.Dialog(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(14))
            background = glassBg(c, 24)
        }
        val title = text("接管白名单", c.onSurface, 17f, true)
        box.addView(title)
        box.addView(text("这些应用 / 渠道的通知不会被接管（照常留在通知栏）。\n" +
            "· 填 包名 → 放行整个应用，如 com.tencent.mm\n" +
            "· 填 包名|渠道ID → 只放行这个渠道，如 com.tencent.mm|call",
            c.onSurfaceVariant, 12.5f).apply { setPadding(0, dp(4), 0, dp(10)) })

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(list) }
        box.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(240)))

        fun rebuild() {
            list.removeAllViews()
            val allow = Capture.allow(this).sorted()
            if (allow.isEmpty()) {
                list.addView(text("还没有白名单。", c.onSurfaceVariant, 13.5f)
                    .apply { setPadding(0, dp(8), 0, dp(8)) })
            } else {
                allow.forEach { pkg ->
                    val row = text("$pkg  · 点移除", c.onSurface, 13.5f).apply {
                        setPadding(dp(10), dp(10), dp(10), dp(10))
                        isClickable = true
                        background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
                        setOnClickListener {
                            Capture.removeAllow(this@SettingsActivity, pkg)
                            rebuild()
                            forceRefresh()
                        }
                    }
                    list.addView(row)
                }
            }
        }
        rebuild()

        val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        btns.addView(text("添加包名", c.primary, 13.5f, true).apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
            isClickable = true
            setOnClickListener {
                inputDialog("添加包名或 包名|渠道", "如 com.tencent.mm 或 com.tencent.mm|call", c) { pk ->
                    val p = pk.trim()
                    if (p.isNotEmpty()) {
                        Capture.addAllow(this@SettingsActivity, p)
                        rebuild()
                        forceRefresh()
                    }
                }
            }
        })
        btns.addView(text("关闭", c.onSurfaceVariant, 13.5f).apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
            isClickable = true
            setOnClickListener { dlg.dismiss() }
        })
        box.addView(btns, lp().apply { topMargin = dp(6) })
        dlg.setContentView(box)
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        try { applyWindowBlur(dlg.window, 20) } catch (_: Throwable) { }
        dlg.show()
        dlg.window?.setLayout((resources.displayMetrics.widthPixels * 0.9f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun sectionRules() {
        val hidden = Hidden.all(this).size
        val snooze = Snoozed.all(this).size

        val box = card(c, c.surfaceContainerLow, 20, 0)
        // 摘要
        box.addView(text("隐藏规则 $hidden 条 · 延时规则 $snooze 条", c.onSurface, 14f, true)
            .apply { setPadding(dp(18), dp(14), dp(18), dp(4)) })
        box.addView(text("隐藏 = 自动撤销后续同渠道通知；延时 = 到自己设的截止时间前自动延时。",
            c.onSurfaceVariant, 12f).apply { setPadding(dp(18), 0, dp(18), dp(10)) })
        box.addView(divider())
        box.addView(actionRow("查看全部规则", "分段看 全部 / 隐藏 / 延时") {
            startActivity(Intent(this@SettingsActivity, RulesActivity::class.java))
        })
        box.addView(divider())
        box.addView(actionRow("导出规则", "保存为 JSON 文件") { exportRules() })
        box.addView(divider())
        box.addView(actionRow("导入规则", "从 JSON 合并进来，已存在的不覆盖") { importRules() })
        if (hidden + snooze > 0) {
            box.addView(divider())
            box.addView(actionRow("清空全部规则", "隐藏 $hidden 条 · 延时 $snooze 条") { askClearAllRules() })
        }
        content.addView(box, lp().apply { topMargin = dp(8) })
    }

    private fun askClearAllRules() {
        val h = Hidden.all(this).size
        val s = Snoozed.all(this).size
        confirmDialog("清空全部规则？",
            "将删除 $h 条隐藏规则和 $s 条延时规则。\n" +
                "· 隐藏规则删除后，这些渠道的新通知会重新出现；\n" +
                "· 延时规则删除后，该类型的新通知正常显示，正在延时的通知会尝试拉回来。\n" +
                "已撤销的旧通知无法恢复。",
            "继续", c) {
            confirmDialog("再次确认", "确认清空全部规则？此操作不可撤销。", "全部清空", c) {
                Hidden.removeAll(this)
                var back = 0
                Snoozed.clearAll(this).forEach { r -> r.keys.forEach { k -> if (ListenerService.unsnoozeKey(k)) back++ } }
                toast("已清空全部规则" + if (back > 0) "，$back 条通知已拉回" else "")
                runSelfCheck()
                forceRefresh()
            }
        }
    }

    // ---------- 规则导入导出（SAF 文件选择器，不需要存储权限） ----------

    private fun exportRules() {
        val n = Hidden.all(this).size + Snoozed.all(this).size
        if (n == 0) { toast("没有规则可导出"); return }
        try {
            val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, RuleBackup.defaultFileName())
            }
            startActivityForResult(i, REQ_EXPORT)
        } catch (t: Throwable) {
            toast("打不开文件选择器：${t.message ?: t}")
        }
    }

    private fun importRules() {
        try {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
            }
            startActivityForResult(i, REQ_IMPORT)
        } catch (t: Throwable) {
            toast("打不开文件选择器：${t.message ?: t}")
        }
    }

    @Deprecated("Activity.onActivityResult 在 Activity 上仍然可用")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        when (requestCode) {
            REQ_EXPORT -> {
                // 写文件放后台（主线程不做 IO）
                val app = applicationContext
                Thread {
                    var err: String? = null
                    try {
                        val text = RuleBackup.export(app)
                        contentResolver.openOutputStream(uri)?.use { os ->
                            os.write(text.toByteArray(Charsets.UTF_8))
                        } ?: throw IllegalStateException("无法写入该位置")
                    } catch (t: Throwable) { err = t.message ?: t.toString() }
                    runOnUiThread {
                        if (err == null) { toast("规则已导出"); Diag.d(this, "rules export ok") }
                        else toast("导出失败：$err")
                    }
                }.start()
            }
            REQ_IMPORT -> {
                // 读文件 + 解析放后台；有敏感规则先弹清单确认，再导入
                val app = applicationContext
                Thread {
                    var text: String? = null
                    var err: String? = null
                    var scan: RuleBackup.Scan? = null
                    try {
                        text = contentResolver.openInputStream(uri)?.use { ins ->
                            val buf = java.io.ByteArrayOutputStream()
                            val arr = ByteArray(8192)
                            var total = 0
                            while (true) {
                                val n = ins.read(arr)
                                if (n <= 0) break
                                total += n
                                if (total > 1024 * 1024) throw IllegalStateException("文件过大（>1MB）")
                                buf.write(arr, 0, n)
                            }
                            buf.toString("UTF-8")
                        } ?: throw IllegalStateException("无法读取该文件")
                        scan = RuleBackup.scan(text!!)
                    } catch (t: Throwable) { err = t.message ?: t.toString() }
                    runOnUiThread {
                        if (text == null) { toast("导入失败：$err"); return@runOnUiThread }
                        val sc = scan
                        if (sc != null && sc.risky.isNotEmpty()) {
                            val list = sc.risky.take(8).joinToString("\n") { "· $it" } +
                                (if (sc.risky.size > 8) "\n… 还有 ${sc.risky.size - 8} 条" else "")
                            confirmDialog("导入含敏感规则？",
                                "共 ${sc.hidden} 条隐藏规则、${sc.snooze} 条延时规则。\n\n" +
                                    "其中 ${sc.risky.size} 条涉及系统包或安全相关渠道：\n$list\n\n" +
                                    "这些渠道可能影响安全提示、调试状态或系统功能。解析文件不会改动任何设置，点「导入」才会写入。",
                                "导入", c) { doImport(text!!) }
                        } else {
                            doImport(text!!)
                        }
                    }
                }.start()
            }
        }
    }

    /** 实际执行合并导入（后台线程） */
    private fun doImport(text: String) {
        val app = applicationContext
        Thread {
            var res: RuleBackup.Result? = null
            var err: String? = null
            try { res = RuleBackup.import(app, text) } catch (t: Throwable) { err = t.message ?: t.toString() }
            runOnUiThread {
                val r = res
                if (r == null) { toast("导入失败：$err"); return@runOnUiThread }
                toast("已导入：隐藏 ${r.hidden} 条 · 延时 ${r.snooze} 条" +
                    (if (r.skipped > 0) "（跳过 ${r.skipped} 条）" else ""))
                runSelfCheck()
                forceRefresh()
            }
        }.start()
    }

    // ---------------- 常用操作 / 系统设置 / 外观 / 关于 ----------------

    private fun sectionOps(cur: Mode?) {
        val box = card(c, c.surfaceContainerLow, 20, 0)
        box.addView(actionRow("重新读取通知类别", "当前模式：${cur?.title ?: "未选择"}") {
            if (chansBusy) { toast("正在读取…"); return@actionRow }
            chansBusy = true
            toast("正在重新读取类别…")
            val app = applicationContext
            Thread {
                ChanStore.invalidate()
                val m = ChanStore.all(app, true)   // shell 调用放后台
                val err = ChanStore.suError
                runOnUiThread {
                    chansBusy = false
                    toast(if (err.isEmpty()) "已读取，共 ${m.size} 个应用" else "读取失败：${err.take(100)}")
                    runSelfCheck()
                    forceRefresh()
                }
            }.start()
        })
        box.addView(divider())
        box.addView(actionRow("导出诊断日志", "不含通知正文") { exportLog() })
        content.addView(box, lp().apply { topMargin = dp(8) })
    }

    /** 权限与后台：通知使用权 / 通知权限 / 电池优化 / 自启动 / 后台常驻 / 引导页入口 */
    private fun sectionPerm() {
        val box = card(c, c.surfaceContainerLow, 20, 0)

        box.addView(actionRow("权限引导",
            "4 项设置一页看完，一项一项带你开") {
            startActivity(Intent(this@SettingsActivity, OnboardActivity::class.java))
        })
        box.addView(divider())
        box.addView(actionRow("通知使用权",
            if (listenerGranted()) "已开启" else "未开启 · 收不到通知") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        box.addView(divider())
        box.addView(actionRow("应用通知权限",
            if (postGranted()) "已授权" else "未授权 · 聚合通知发不出来") {
            if (postGranted()) {
                try {
                    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                } catch (_: Throwable) { }
            } else if (android.os.Build.VERSION.SDK_INT >= 33) {
                requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 3002)
            }
        })
        box.addView(divider())
        box.addView(actionRow("电池优化白名单",
            if (ignoringBattery()) "已加入" else "未加入 · 后台容易被清") {
            if (ignoringBattery()) {
                try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Throwable) { }
            } else {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                        .setData(Uri.parse("package:$packageName")))
                } catch (t: Throwable) {
                    try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    catch (_: Throwable) { toast("打不开电池优化设置：$t") }
                }
            }
        })
        box.addView(divider())
        box.addView(actionRow("自启动 / 后台运行", "系统不给查，点开自己确认（Honor 应用启动管理）") {
            openStartupManager()
        })
        box.addView(divider())
        box.addView(switchRow("后台常驻（前台服务）",
            "通知栏常驻一条，保持进程不被清；划掉任务卡也会自己回来",
            Keep.alive(this)) {
            Keep.setAlive(this, !Keep.alive(this))
            if (Keep.alive(this)) KeepService.start(this) else KeepService.stop(this)
            forceRefresh()
        })
        content.addView(box, lp().apply { topMargin = dp(8) })
    }

    private fun listenerGranted(): Boolean {
        val s = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return s.contains(packageName)
    }

    private fun postGranted(): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= 33)
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        else true

    private fun ignoringBattery(): Boolean {
        val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    /** Honor 的「应用启动管理」；找不到退到应用详情页 */
    private fun openStartupManager() {
        val tries = listOf(
            Intent().setComponent(android.content.ComponentName(
                "com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity")),
            Intent("hihonor.intent.action.HSM_STARTUPAPP_MANAGER"),
            Intent().setComponent(android.content.ComponentName(
                "com.hihonor.systemmanager", "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity")),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:$packageName"))
        )
        for (i in tries) {
            try { startActivity(i); return } catch (_: Throwable) { }
        }
        toast("打不开启动管理页，请到 设置 → 应用 → 应用启动管理 里手动改")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 3002) forceRefresh()
    }

    private fun sectionSys() {
        val box = card(c, c.surfaceContainerLow, 20, 0)
        box.addView(actionRow("通知使用权", "系统里的通知使用权开关列表") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        box.addView(divider())
        box.addView(actionRow("本应用通知设置", "系统里本应用的通知开关") {
            try {
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            } catch (t: Throwable) {
                toast("打不开系统设置：${t.message ?: t}")
            }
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
        col.addView(text("主题设置", c.onSurface, 15f, true))
        col.addView(text(Theme.summary(this), c.onSurfaceVariant, 12f).apply { setPadding(0, dp(3), 0, 0) })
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
        val sub = "当前 v${Update.currentVersion(this)}" +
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
        col.addView(text(title, c.onSurface, 15f, true))
        if (sub.isNotEmpty()) col.addView(text(sub, c.onSurfaceVariant, 12f).apply { setPadding(0, dp(3), 0, 0) })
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
                "只做三件事：撤销当前通知、按类别延时、保存本机隐藏规则。",
            c.onSurface, 13.5f))
        box.addView(text(
            "1. 撤销当前通知：系统可能拒绝，例如常驻或前台服务通知。\n" +
                "2. 延时通知：同类新通知也会自动延时，到期自动恢复。\n" +
                "3. 隐藏规则：之后同渠道的通知到达时自动撤销。\n" +
                "4. 规则存在本机（SharedPreferences），重启后仍在；清数据或卸载会丢，建议先导出备份。\n" +
                "5. 修改渠道设置请到系统「应用通知设置」。",
            c.onSurfaceVariant, 12.5f).apply {
            setLineSpacing(0f, 1.2f)
            setPadding(0, dp(8), 0, 0)
        })
        box.addView(text(
            "已经撤销的历史通知通常无法恢复；隐藏规则可以恢复，但不会重新显示旧通知。\n" +
                "Root 失效后规则仍可能保留，但读不到系统类别和总开关。",
            COLOR_WARN, 12f).apply { setPadding(0, dp(10), 0, 0) })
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
        col.addView(text(label, c.onSurface, 15f, true))
        if (sub.isNotEmpty()) {
            col.addView(text(sub, c.onSurfaceVariant, 12f).apply { setPadding(0, dp(3), 0, 0) })
        }
        row.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(text("›", c.onSurfaceVariant, 18f).apply { setPadding(dp(8), 0, 0, 0) })
        return row
    }

    private fun select(m: Mode) {
        if (modeBusy) return
        modeBusy = true
        toast("正在切换权限方式…")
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
        box.addView(text("日志已导出", c.onSurface, 20f, true))
        val kb = (bytes + 1023) / 1024
        box.addView(text(
            "文件：${f.absolutePath}\n大小：$kb KB（$bytes 字节）\n\n" +
                "包含：设备与系统版本、应用版本、权限方式、状态自检、隐藏 / 延时规则摘要、设置、" +
                "listener.log、diag.log、logcat 片段。\n不含通知标题和正文。",
            c.onSurfaceVariant, 13f).apply { setLineSpacing(0f, 1.2f); setPadding(0, dp(12), 0, 0) })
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

    companion object {
        private const val REQ_EXPORT = 3001
        private const val REQ_IMPORT = 3002
        private val COLOR_WARN = 0xFFB26A00.toInt()
    }
}
