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
                Str.s(R.string.settings_001) else Str.s(R.string.settings_002), Toast.LENGTH_SHORT).show()
            runSelfCheck()
            forceRefresh()
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        registerBackToMsg(Tab.SET)
        c = M3.of(this)
        themeKey0 = Theme.key(this)
        val rootF = FrameLayout(this).apply { setBackgroundColor(c.surface) }
        // 顶栏：浮在内容之上，上滑时跟导航栏一起收起
        val header = pageHeader(c, Str.s(R.string.settings_003), listOf("⟳" to { runSelfCheck() })).apply {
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

    /** 返回键 / 返回手势：从「设置」页回「消息」页，不直接退出（见 BottomNav.backToMsgTab）。 */
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!backToMsgTab(Tab.SET)) super.onBackPressed()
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
        val modeTxt = if (cur == null) Str.s(R.string.settings_004) else Str.s(R.string.settings_005, cur.short)
        group(Str.s(R.string.settings_006), "perm",
            "$modeTxt · " +
                (if (Capture.enabled(this)) Str.s(R.string.settings_007) else Str.s(R.string.settings_008)) +
                Str.s(R.string.settings_009, allowN)) { sectionPerm(cur) }
        group(Str.s(R.string.settings_010), "ops") { sectionOps(cur) }
        group(Str.s(R.string.settings_011), "look") { sectionAppearance() }
        group(Str.s(R.string.settings_012), "about") { sectionAbout() }
        group(Str.s(R.string.settings_013), "howto") { sectionHowto() }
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
        titleRow.addView(text(if (r == null) Str.s(R.string.settings_014) else r.title, c.onSurface, Typo.title, true),
            lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (r != null) {
            titleRow.addView(tag(
                when (r.level) {
                    SelfCheck.OK -> Str.s(R.string.settings_015)
                    SelfCheck.WARN -> Str.s(R.string.settings_016)
                    else -> Str.s(R.string.settings_017)
                },
                levelColor, c.isDark
            ))
        }
        box.addView(titleRow)

        if (r != null) {
            // 指标网格（3 列 × 2 行，紧凑）：标签小字 + 值加粗；数据变了才做入场动画，刷新不闪
            // 每格 = 标题 / 值 / 点击后跳回收站的分栏（-1 = 不可点）。跳转用结构化的 jump，不靠标题文案判断。
            // parts 非空 = 多行小表（每行 左标签 + 右对齐数值），如「应用 252 / 渠道 657」；否则单行 label + value
            data class Tile(val label: String, val value: String, val jump: Int = -1,
                            val parts: List<Pair<String, String>> = emptyList())
            val tiles = listOf(
                Tile(Str.s(R.string.settings_018), r.mode?.let { Str.s(R.string.settings_019, it.short) } ?: Str.s(R.string.settings_020)),
                Tile(Str.s(R.string.settings_021), if (r.connected) Str.s(R.string.settings_022) else Str.s(R.string.settings_023)),
                Tile(Str.s(R.string.settings_024), r.types?.let { if ((it and 15) == 15) Str.s(R.string.settings_025) else "$it" } ?: Str.s(R.string.settings_026)),
                if (r.apps > 0) Tile("", "", parts = listOf(
                    Str.s(R.string.settings_131) to r.apps.toString(),
                    Str.s(R.string.settings_132) to r.channels.toString()))
                else Tile(Str.s(R.string.settings_027), "—"),
                Tile(Str.s(R.string.settings_029), Str.q(R.plurals.settings_030, r.hidden, r.hidden), 1),
                Tile(Str.s(R.string.settings_031), Str.q(R.plurals.settings_032, r.snooze, r.snooze), 2)
            )
            val tileKey = tiles.joinToString("|") { t -> t.value + t.parts.joinToString(",") { it.first + it.second } } + "|" + c.isDark
            val animate = tileKey != lastTileKey
            lastTileKey = tileKey
            var idx = 0
            tiles.chunked(3).forEach { rowTiles ->
                val rowLl = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                rowTiles.forEachIndexed { i, tileInfo ->
                    val label = tileInfo.label
                    val value = tileInfo.value
                    val tile = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(10), dp(7), dp(10), dp(7))
                        background = rounded(this@SettingsActivity,
                            tint(c.surfaceContainerLowest, if (c.isDark) 0.55f else 0.75f), 11)
                    }
                    if (tileInfo.parts.isNotEmpty()) {
                        tileInfo.parts.forEach { (k, v) ->
                            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                            row.addView(text(k, c.onSurfaceVariant, Typo.micro))
                            // ⚠ 横向 LinearLayout 里 LayoutParams.gravity 只管竖直方向；数值要右对齐得设 TextView 自己的 gravity
                            row.addView(text(v, c.onSurface, Typo.bodySmall, true).apply { gravity = Gravity.END },
                                lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                            tile.addView(row)
                        }
                    } else {
                        tile.addView(text(label, c.onSurfaceVariant, Typo.micro))
                        tile.addView(text(value, c.onSurface, Typo.bodySmall, true).apply { setPadding(0, dp(1), 0, 0) })
                    }
                    // 「屏蔽规则 / 延时规则」点一下直达回收站对应分栏（规则统一收在回收站里）
                    val jump = tileInfo.jump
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
                    // 高度 MATCH_PARENT：同行三格由 LinearLayout 统一成最高那格（多行表那格更高）
                    rowLl.addView(tile, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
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
        box.addView(text(if (selfCheckOpen) Str.s(R.string.settings_035) else Str.s(R.string.settings_036),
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
                    if (it.key == SelfCheck.KEY_GRANTED && it.level != SelfCheck.OK) {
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
                Str.s(R.string.settings_038),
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
        box.addView(actionRow(Str.s(R.string.settings_039), Str.s(R.string.settings_040, cur?.title ?: Str.s(R.string.settings_020))) {
            if (chansBusy) { toast(Str.s(R.string.settings_041)); return@actionRow }
            chansBusy = true
            toast(Str.s(R.string.settings_042))
            val app = applicationContext
            Thread {
                ChanStore.invalidate()
                val m = ChanStore.all(app, true)   // shell 调用放后台
                val err = ChanStore.suError
                runOnUiThread {
                    chansBusy = false
                    toast(if (err.isEmpty()) Str.q(R.plurals.settings_043, m.size, m.size) else Str.s(R.string.settings_044, err.take(100)))
                    runSelfCheck()
                    forceRefresh()
                }
            }.start()
        })
        box.addView(divider())
        box.addView(actionRow(Str.s(R.string.settings_045), Str.s(R.string.settings_046)) {
            startActivity(Intent(this, RunningActivity::class.java))
        })
        box.addView(divider())
        box.addView(actionRow(Str.s(R.string.settings_047), Str.s(R.string.settings_048)) { exportLog() })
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
        top.addView(text(Str.s(R.string.settings_049), c.onSurfaceVariant, Typo.label, true).apply { setPadding(dp(4), 0, 0, dp(8)) })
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
        val ok = cur == Mode.NORMAL || report?.modeOk == true || st.isEmpty()
        val line = when (cur) {
            Mode.NORMAL -> Str.s(R.string.settings_051)
            Mode.ROOT -> if (ok) Str.s(R.string.settings_052) else st.ifEmpty { Str.s(R.string.settings_053) }
            Mode.SHIZUKU -> if (ok) Str.s(R.string.settings_054) else st.ifEmpty { Str.s(R.string.settings_055) }
            null -> Str.s(R.string.settings_056)
        }
        val tvSt = text(line, if (ok) c.onSurfaceVariant else c.error, Typo.label)
            .apply { setPadding(dp(4), dp(8), dp(4), 0) }
        if (cur == Mode.SHIZUKU && Sh.shizukuAlive() && !Sh.shizukuGranted()) {
            tvSt.setOnClickListener { Sh.requestShizukuPermission() }
            tvSt.text = Str.s(R.string.settings_057)
        }
        top.addView(tvSt)

        top.addView(text(if (permHelpOpen) Str.s(R.string.settings_058) else Str.s(R.string.settings_059),
            c.primary, Typo.caption, true).apply {
            setPadding(dp(4), dp(8), dp(4), 0)
            isClickable = true
            setOnClickListener { permHelpOpen = !permHelpOpen; refresh() }
        })
        if (permHelpOpen) {
            top.addView(text(
                Str.s(R.string.settings_060) +
                    Str.s(R.string.settings_061) +
                    Str.s(R.string.settings_062) +
                    Str.s(R.string.settings_063) +
                    Str.s(R.string.settings_064) +
                    Str.s(R.string.settings_065) +
                    Str.s(R.string.settings_066) +
                    Str.s(R.string.settings_067) +
                    Str.s(R.string.settings_068),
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
        box.addView(switchRow(Str.s(R.string.settings_069),
            Str.s(R.string.settings_070),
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
            Str.s(R.string.settings_071),
            if (capOn) Str.s(R.string.settings_072)
            else Str.s(R.string.settings_073),
            capOn
        ) {
            Capture.setEnabled(this, !capOn)
            forceRefresh()
            toast(if (!capOn) Str.s(R.string.settings_074) else Str.s(R.string.settings_075))
        })
        box.addView(text(
            Str.s(R.string.settings_076),
            c.onSurfaceVariant, Typo.label).apply { setPadding(dp(18), 0, dp(18), dp(4)) })
        box.addView(text(if (captureHelpOpen) Str.s(R.string.settings_077) else Str.s(R.string.settings_078),
            c.primary, Typo.caption, true).apply {
            setPadding(dp(18), dp(6), dp(18), dp(8))
            isClickable = true
            setOnClickListener { captureHelpOpen = !captureHelpOpen; refresh() }
        })
        if (captureHelpOpen) {
            box.addView(text(
                Str.s(R.string.settings_079) +
                    Str.s(R.string.settings_080) +
                    Str.s(R.string.settings_081) +
                    Str.s(R.string.settings_082) +
                    Str.s(R.string.settings_083) +
                    Str.s(R.string.settings_084),
                c.onSurfaceVariant, Typo.label).apply {
                setLineSpacing(0f, 1.15f)
                setPadding(dp(18), 0, dp(18), dp(10))
            })
        }
        box.addView(divider())
        box.addView(actionRow(Str.s(R.string.settings_085),
            if (allow.isEmpty()) Str.s(R.string.settings_086)
            else Str.s(R.string.settings_087, allow.size)) {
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
            Str.s(R.string.settings_088),
            if (recOng) Str.s(R.string.settings_089)
            else Str.s(R.string.settings_090),
            recOng
        ) {
            History.setRecordOngoing(this, !recOng)
            forceRefresh()
            toast(if (!recOng) Str.s(R.string.settings_091) else Str.s(R.string.settings_092))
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
        col.addView(text(Str.s(R.string.settings_093), c.onSurface, Typo.body, true))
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
        val sub = Str.s(R.string.settings_094, Update.currentVersion(this)) +
            (if (last > 0) Str.s(R.string.settings_095, Hidden.fmtTime(last)) else Str.s(R.string.settings_096))
        box.addView(actionRow(if (updateBusy) Str.s(R.string.settings_097) else Str.s(R.string.settings_098), sub) { checkUpdateNow() })
        box.addView(divider())
        // 自动检查开关
        box.addView(switchRow(
            Str.s(R.string.settings_099),
            Str.s(R.string.settings_100),
            Update.autoCheck(this)
        ) {
            Update.setAutoCheck(this, !Update.autoCheck(this))
            forceRefresh()
        })
        box.addView(divider())
        box.addView(actionRow(Str.s(R.string.settings_101), Str.s(R.string.settings_102)) { startActivity(Intent(this, AboutActivity::class.java)) })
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
                    !r.ok -> toast(Str.s(R.string.settings_103, r.err.take(80)))
                    r.info != null && r.hasNew -> showUpdateDialog(r.info!!, c, auto = false)
                    r.info != null && Update.compare(r.info!!.version, Update.currentVersion(this)) > 0 -> {
                        // 比当前新但是被「跳过此版本」了 → 明确告诉用户
                        toast(Str.s(R.string.settings_104, r.info!!.tag))
                        showUpdateDialog(r.info!!, c, auto = false)
                    }
                    else -> toast(Str.s(R.string.settings_105, Update.currentVersion(this)))
                }
            }
        }.start()
    }

    // ---------------- 工作原理与限制（默认折叠） ----------------

    private fun sectionHowto() {
        val box = card(c, c.surfaceContainerLow, 20, 16)
        box.addView(text(
            Str.s(R.string.settings_106) +
                Str.s(R.string.settings_107),
            c.onSurface, Typo.caption))
        box.addView(text(
            Str.s(R.string.settings_108) +
                Str.s(R.string.settings_109) +
                Str.s(R.string.settings_110) +
                Str.s(R.string.settings_111) +
                Str.s(R.string.settings_112),
            c.onSurfaceVariant, Typo.label).apply {
            setLineSpacing(0f, 1.2f)
            setPadding(0, dp(8), 0, 0)
        })
        box.addView(text(
            Str.s(R.string.settings_113) +
                Str.s(R.string.settings_114),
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
        toast(Str.s(R.string.settings_115))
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
        if (exportBusy) { toast(Str.s(R.string.settings_116)); return }
        exportBusy = true
        toast(Str.s(R.string.settings_117))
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
                if (file == null) { toast(Str.s(R.string.settings_118, err?.take(120) ?: Str.s(R.string.misc_003))); return@runOnUiThread }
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
        box.addView(text(Str.s(R.string.settings_119), c.onSurface, Typo.title, true))
        val kb = (bytes + 1023) / 1024
        box.addView(text(
            Str.s(R.string.settings_120, f.absolutePath, kb, bytes) +
                Str.s(R.string.settings_121) +
                Str.s(R.string.settings_122),
            c.onSurfaceVariant, Typo.caption).apply { setLineSpacing(0f, 1.2f); setPadding(0, dp(12), 0, 0) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        row.addView(button(Str.s(R.string.settings_123), Btn.TEXT, c) {
            try {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("log path", f.absolutePath))
                toast(Str.s(R.string.settings_124))
            } catch (t: Throwable) { toast(Str.s(R.string.settings_125, t)) }
        })
        row.addView(button(Str.s(R.string.settings_126), Btn.FILLED, c) {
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
                putExtra(Intent.EXTRA_SUBJECT, Str.s(R.string.settings_127, f.name))
                putExtra(Intent.EXTRA_TEXT, Str.s(R.string.settings_128))
                clipData = ClipData.newUri(contentResolver, "log", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(i, Str.s(R.string.settings_129)))
        } catch (t: Throwable) {
            toast(Str.s(R.string.settings_130, t.message ?: t.toString()))
        }
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }

}
