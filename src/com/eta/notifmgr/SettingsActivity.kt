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
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku

class SettingsActivity : Activity() {
    private lateinit var c: M3
    private lateinit var content: LinearLayout
    private var checks: List<CheckItem>? = null
    private var checkBusy = false
    private var exportBusy = false
    /** 折叠起来的分组 key（"mode" / "check" / "snoozed" / "hidden" / "look" / "other"） */
    private val collapsed = mutableSetOf<String>()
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
        body.bottomInsetPadding()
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
            val r = try { SelfCheck.run(app) } catch (t: Throwable) {
                listOf(CheckItem("自检", false, "出错：$t"))
            }
            runOnUiThread {
                checkBusy = false
                checks = r
                refresh()
            }
        }.start()
    }

    private fun refresh() {
        content.removeAllViews()
        val cur = Sh.mode(this)

        group("外观", "look") { sectionAppearance() }
        group("权限方式", "mode") { sectionMode(cur) }
        group("状态自检" + if (checkBusy) "（检查中…）" else "", "check") { sectionCheck() }
        group("规则（${Hidden.all(this).size + Snoozed.all(this).size}）", "rules") {
            subTitle("已隐藏（${Hidden.all(this).size}）")
            sectionHidden()
            subTitle("已延时（${Snoozed.all(this).size}）")
            sectionSnoozed()
        }
        group("其它", "other") { sectionOther(cur) }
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

    /** 权限方式：三格分段选择（普通 / Shizuku / Root），下面是所选方式的说明 + 当前状态 */
    /** 分组内的二级小标题（已隐藏 / 已延时）：primary 小字 + 左侧短竖条 */
    private fun subTitle(t: String) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(14); leftMargin = dp(4)
            }
        }
        row.addView(View(this).apply {
            background = rounded(this@SettingsActivity, c.primary, 2)
            layoutParams = LinearLayout.LayoutParams(dp(3), dp(13)).apply { marginEnd = dp(8) }
        })
        row.addView(text(t, c.primary, 13f, true))
        content.addView(row)
    }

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

        // 所选方式的说明
        val now = Mode.values().firstOrNull { it == cur }
        content.addView(text(now?.desc ?: "还没选过权限方式", c.onSurfaceVariant, 12.5f)
            .apply { setPadding(dp(6), dp(8), dp(6), 0) })

        val status = Sh.status(this)
        val st = text(status, if (cur == Mode.NORMAL || status.startsWith("可用")) c.onSurfaceVariant else c.error, 13f)
            .apply { setPadding(dp(6), dp(6), dp(6), 0) }
        if (cur == Mode.SHIZUKU && Sh.shizukuAlive() && !Sh.shizukuGranted()) {
            st.setOnClickListener { Sh.requestShizukuPermission() }
            st.text = "未授权：点这里向 Shizuku 申请权限"
        }
        content.addView(st)

        content.addView(text(
            "关于通知监听器的「接收类型」（Android 13+）：\n" +
                "位含义 对话=1、提醒=2、静默=4、常驻=8，即 3 = 对话+提醒，15 = 全部。\n" +
                "本应用安装时声明的是 15；如果系统里实际是 3，那么静默通知、常驻（前台服务）通知不会回调到本应用。\n" +
                "Root 可以改 notification_policy.xml 里的 types 再重启，但这是系统策略文件，\n" +
                "不同 ROM 可能有额外校验，也可能被系统重新生成——改完请用上面的「⟳」自检看实际值，别只看改没改成功。",
            c.onSurfaceVariant, 12f).apply { setPadding(dp(4), dp(10), dp(4), 0) })
    }

    private fun sectionCheck() {
        val ck = checks
        if (ck == null) {
            content.addView(text("正在检查…", c.onSurfaceVariant, 13f).apply { setPadding(dp(4), dp(2), dp(4), 0) })
        } else {
            val box = card(c, c.surfaceContainerLow, 20, 4)
            ck.forEachIndexed { i, it ->
                if (i > 0) box.addView(divider())
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(18), dp(12), dp(18), dp(12))
                }
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                r.addView(text(it.name, c.onSurface, 15f, true), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                r.addView(text(if (it.ok) "✓" else "!", if (it.ok) TAG_GREEN else c.error, 16f, true))
                row.addView(r)
                row.addView(text(it.detail, if (it.ok) c.onSurfaceVariant else c.error, 12f)
                    .apply { setPadding(0, dp(3), 0, 0) })
                box.addView(row)
            }
            content.addView(box, lp().apply { topMargin = dp(8) })
            content.addView(text("只读检查：监听器连接 · 权限方式 · 类别能不能读到 · 系统给监听器的 types · 本机规则条数。",
                c.onSurfaceVariant, 12f).apply { setPadding(dp(4), dp(8), dp(4), 0) })
        }

    }

    private fun sectionSnoozed() {
        val snoozedNow = Snoozed.all(this)
        if (snoozedNow.isNotEmpty()) {
            val sbox = card(c, c.surfaceContainerLow, 20, 0)
            snoozedNow.entries.sortedBy { it.value.until }.forEachIndexed { idx, (key, r) ->
                val i = key.indexOf('|')
                if (i <= 0) return@forEachIndexed
                val pkg = key.substring(0, i)
                val chId = key.substring(i + 1)
                val appName = AppMeta.label(packageManager, pkg)
                val chName = r.chanName.takeIf { it.isNotEmpty() }
                    ?: ChanStore.all(this, false)[pkg]?.second?.firstOrNull { it.id == chId }?.name?.takeIf { it.isNotEmpty() }
                    ?: chId
                if (idx > 0) sbox.addView(divider())
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(18), dp(12), dp(18), dp(12))
                    isClickable = true
                    background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
                    setOnClickListener { askUnSnooze(pkg, chId, appName, chName, r) }
                }
                row.addView(text("$appName · $chName", c.onSurface, 15f, true))
                row.addView(text("包名：$pkg · 渠道：$chId", c.onSurfaceVariant, 12f).apply { setPadding(0, dp(3), 0, 0) })
                row.addView(text(
                    "延时到：${Hidden.fmtTime(r.until)}" + (if (r.hits > 0) " · 已自动延时 ${r.hits} 次" else ""),
                    c.onSurfaceVariant, 12f).apply { setPadding(0, dp(2), 0, 0) })
                sbox.addView(row)
            }
            content.addView(sbox, lp().apply { topMargin = dp(8) })
            content.addView(text("这段时间里这个类型的通知到达会被自动延时（不显示），到期自动恢复。点任意一条可取消延时。",
                c.onSurfaceVariant, 12f).apply { setPadding(dp(4), dp(8), dp(4), 0) })
        } else {
            content.addView(text("没有延时的通知类型。", c.onSurfaceVariant, 12f)
                .apply { setPadding(dp(4), dp(2), dp(4), 0) })
        }
    }

    private fun sectionHidden() {
        val hidden = Hidden.all(this)
        if (hidden.isEmpty()) {
            content.addView(text("没有隐藏的通知。\n在通知里选「隐藏此类通知」后，会出现在这里，随时可以恢复。",
                c.onSurfaceVariant, 13f).apply { setPadding(dp(4), dp(2), dp(4), 0) })
        } else {
            val chanMap = ChanStore.all(this, false)
            val box = card(c, c.surfaceContainerLow, 20, 0)
            hidden.sortedByDescending { Hidden.info(this, it)?.createdAt ?: 0L }
                .forEachIndexed { idx, key ->
                    val i = key.indexOf('|')
                    if (i <= 0) return@forEachIndexed
                    val pkg = key.substring(0, i)
                    val chId = key.substring(i + 1)
                    val ri = Hidden.info(this, key)
                    val name = AppMeta.label(packageManager, pkg)
                    val chName = chanMap[pkg]?.second?.firstOrNull { it.id == chId }?.name?.takeIf { it.isNotEmpty() }
                        ?: ri?.chanName?.takeIf { it.isNotEmpty() }
                    val shown = if (!chName.isNullOrEmpty()) "$chName（$chId）" else chId
                    if (idx > 0) box.addView(divider())
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(18), dp(12), dp(18), dp(12))
                        isClickable = true
                        background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
                        setOnClickListener { showRule(key, pkg, chId, name, shown, ri) }
                    }
                    val r1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                    r1.addView(text(name, c.onSurface, 15f, true), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    r1.addView(tag("启用中", TAG_GREEN, c.isDark))
                    row.addView(r1)
                    row.addView(text("渠道：$shown", c.onSurfaceVariant, 12f).apply { setPadding(0, dp(3), 0, 0) })
                    row.addView(text("包名：$pkg", c.onSurfaceVariant, 12f).apply { setPadding(0, dp(2), 0, 0) })
                    row.addView(text(
                        "隐藏方式：规则隐藏（后续通知自动撤销）\n" +
                            "创建：${Hidden.fmtTime(ri?.createdAt ?: 0L)} · 最近命中：${Hidden.fmtTime(ri?.lastHit ?: 0L)} · 命中 ${ri?.hits ?: 0} 次",
                        c.onSurfaceVariant, 12f).apply { setPadding(0, dp(2), 0, 0) })
                    box.addView(row)
                }
            content.addView(box, lp().apply { topMargin = dp(8) })
            content.addView(text("点任意一条可以看详情并恢复规则。恢复后只会让后续新通知正常显示；已经被撤销的旧通知无法恢复。",
                c.onSurfaceVariant, 12f).apply { setPadding(dp(4), dp(8), dp(4), 0) })

            val reset = card(c, c.surfaceContainerLow, 20, 0)
            reset.addView(actionRow("恢复全部隐藏规则（${hidden.size} 条）") { askResetAll() })
            content.addView(reset, lp().apply { topMargin = dp(10) })
        }

    }

    // sectionAppearance 见下方

    private fun sectionOther(cur: Mode?) {
        val other = card(c, c.surfaceContainerLow, 20, 0)
        other.addView(actionRow("通知使用权", "系统里的通知使用权开关列表") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        })
        other.addView(divider())
        other.addView(actionRow("重读类别", "当前模式：${cur?.title ?: "未选择"}") {
            ChanStore.invalidate()
            val m = ChanStore.all(this, true)
            toast(if (ChanStore.suError.isEmpty()) "已读取，共 ${m.size} 个应用" else "读取失败：${ChanStore.suError.take(100)}")
            runSelfCheck()
            forceRefresh()
        })
        other.addView(divider())
        other.addView(actionRow("导出日志", "生成排查用文本，不含通知正文") { exportLog() })
        other.addView(divider())
        other.addView(actionRow("关于", "版本、许可、源码") { startActivity(Intent(this, AboutActivity::class.java)) })
        content.addView(other, lp().apply { topMargin = dp(8) })
        content.addView(text(
            "本应用不改任何渠道设置（开关 / 重要度 / 锁屏 / 铃声），只做三件事：\n" +
                "1. 通知监听撤销当前这一条（系统可拒绝，比如常驻 / 前台服务通知）；\n" +
                "2. 按通知类型延时（snooze）：整类一起延时，之后同类型新通知也自动延时，到期自动恢复；\n" +
                "3. 本机隐藏规则：后续同渠道通知到达时自动撤销。\n" +
                "规则都保存在本机 SharedPreferences（hidden / snooze），重启后仍在；改渠道请去系统「应用通知设置」。",
            c.onSurfaceVariant, 12f).apply { setPadding(dp(4), dp(8), dp(4), 0) })
    }

    /** 一条规则的详情 + 恢复入口 */
    private fun showRule(key: String, pkg: String, chId: String, appName: String, shown: String, ri: RuleInfo?) {
        val msg = "应用：$appName\n包名：$pkg\n渠道：$shown\n" +
            "隐藏方式：规则隐藏（后续同渠道通知到达时自动撤销）\n" +
            "创建：${Hidden.fmtTime(ri?.createdAt ?: 0L)}\n" +
            "最近命中：${Hidden.fmtTime(ri?.lastHit ?: 0L)} · 命中 ${ri?.hits ?: 0} 次\n" +
            "状态：启用中\n\n" +
            "恢复只删除这条规则：之后该渠道的新通知会正常显示。\n已被撤销的旧通知无法回来（监听器不能把取消掉的通知重新发出来）。\n" +
            "本应用没改过渠道设置，所以不需要也不存在「恢复渠道原始值」。"
        confirmDialog("规则：$appName / $chId", msg, "恢复规则", c) {
            Hidden.remove(this, pkg, chId)
            toast("已恢复：$appName / $chId（后续新通知会正常显示）")
            runSelfCheck()
            forceRefresh()
        }
    }

    private fun askUnSnooze(pkg: String, chId: String, appName: String, chName: String, r: SnoozeRule) {
        confirmDialog("取消延时？",
            "类型：$appName · $chName\n包名：$pkg\n渠道：$chId\n延时到：${Hidden.fmtTime(r.until)}\n\n" +
                "取消后删除这条规则，之后这个类型的新通知正常显示；\n" +
                "已被延时的通知会尝试立刻拉回来（个别拉不回就等它自然到期）。",
            "取消延时", c) {
            val keys = r.keys
            var back = 0
            keys.forEach { k -> if (ListenerService.unsnoozeKey(k)) back++ }
            Snoozed.remove(this, pkg, chId)
            // 通知回来后会重新进列表，等一会儿再刷一次页面
            content.postDelayed({ if (!isFinishing) forceRefresh() }, 600)
            toast("已取消延时" + if (back > 0) "，$back 条通知已拉回" else "")
            forceRefresh()
        }
    }

    private fun askResetAll() {
        val n = Hidden.all(this).size
        if (n == 0) return
        confirmDialog("恢复全部隐藏规则？",
            "将删除全部 $n 条隐藏规则，之后这些渠道的新通知会重新出现在通知栏。\n" +
                "已经被撤销的旧通知无法恢复。",
            "继续", c) {
            confirmDialog("再次确认", "确认删除全部 $n 条隐藏规则？此操作不可撤销。", "全部恢复", c) {
                Hidden.removeAll(this)
                toast("已恢复全部隐藏规则（$n 条）")
                runSelfCheck()
                forceRefresh()
            }
        }
    }

    /** 外观：跟随系统配色开关 + 6 套固定配色色块 */
    /** 外观 → 「主题设置」入口行（点进二级页） */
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
        val err = Sh.trySetMode(this, m)
        Diag.d(this, "mode -> ${m.key} err=${err ?: "ok"}")
        if (err != null) toast(err)
        runSelfCheck()
        forceRefresh()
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
            background = rounded(this@SettingsActivity, c.surfaceContainerHigh, 28)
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
}
