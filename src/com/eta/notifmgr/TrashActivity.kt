package com.eta.notifmgr

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 回收站，三个分栏（顶部胶囊分段）：
 *  - 已删除：消息页左滑删除 / 超 48 小时自动移入的通知记录（可恢复、可彻底删除；保留 3/7/30 天）
 *  - 已屏蔽：本机隐藏规则（按 包名 + 渠道 生效，永久，不会过期；清空回收站不动它）
 *  - 已延时：按通知类型的延时规则（到点自动失效；取消会把当时延时的通知拉回来）
 * 规则的导出 / 导入 / 清空在「已屏蔽 / 已延时」分栏底部。
 * 数据：History（history.json 里 delTs>0 的组）、Hidden（hidden prefs）、Snoozed（snooze prefs）。
 */
class TrashActivity : Activity() {
    private lateinit var c: M3
    private lateinit var barHolder: LinearLayout
    private lateinit var content: LinearLayout
    private var themeKey0 = ""
    /** 0 已删除 / 1 已屏蔽 / 2 已延时 */
    private var tab = 0

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        c = M3.of(this)
        themeKey0 = Theme.key(this)
        tab = intent.getIntExtra(EXTRA_TAB, 0).coerceIn(0, 2)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c.surface)
        }
        root.setOnApplyWindowInsetsListener { v, ins ->
            v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom)
            ins
        }
        barHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(barHolder, lp())

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(28))
        }
        root.addView(ScrollView(this).apply { addView(content) },
            lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        m3Window(c)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (themeKey0 != Theme.key(this)) { recreate(); return }
        refresh()
    }

    // ---------------- 顶栏 + 分栏 ----------------

    private fun refresh() {
        val trash = History.trash(this)
        val hidden = Hidden.all(this)
        val snoozed = Snoozed.all(this)

        // 顶栏（清空回收站只在「已删除」分栏出现）
        barHolder.removeAllViews()
        barHolder.addView(topBar(c, Str.s(R.string.trash_001), onBack = { finish() },
            icons = if (tab == 0) listOf(TopIcon(R.drawable.ic_menu_clear, Str.s(R.string.trash_002)) { askClear() })
            else emptyList()))

        content.removeAllViews()
        content.addView(segment(
            arrayOf(Str.s(R.string.trash_003, trash.size), Str.q(R.plurals.trash_004, hidden.size, hidden.size), Str.q(R.plurals.trash_005, snoozed.size, snoozed.size)), tab) { tab = it; refresh() })

        when (tab) {
            0 -> refreshTrash(trash)
            1 -> refreshHidden(hidden, snoozed)
            2 -> refreshSnooze(snoozed, hidden)
        }
    }

    private fun segment(labels: Array<String>, selected: Int, onPick: (Int) -> Unit): View {
        val seg = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rounded(this@TrashActivity, c.surfaceContainerLow, 14)
        }
        labels.forEachIndexed { i, label ->
            val sel = selected == i
            val cell = LinearLayout(this).apply {
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(8), dp(2), dp(8))
                isClickable = true
                background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)),
                    if (sel) rounded(this@TrashActivity, tint(c.primary, 0.12f), 11) else null, null)
                setOnClickListener { onPick(i) }
            }
            cell.addView(text(label, if (sel) c.primary else c.onSurfaceVariant, Typo.caption, sel))
            seg.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(2); marginEnd = dp(2)
            })
        }
        return seg
    }

    // ---------------- 已删除 ----------------

    private fun refreshTrash(list: List<HistGroup>) {
        val days = History.trashDays(this)

        // 保留天数（只管「已删除」的记录，不影响屏蔽 / 延时规则）
        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(8))
        }
        chips.addView(text(Str.s(R.string.trash_006), c.onSurfaceVariant, Typo.label)
            .apply { setPadding(0, 0, dp(8), 0) })
        arrayOf(3, 7, 30).forEach { d ->
            chips.addView(dayChip(Str.q(R.plurals.trash_007, d, d), days == d) {
                getSharedPreferences("cfg", MODE_PRIVATE).edit().putInt("trash_days", d).apply()
                refresh()
                toast(Str.q(R.plurals.trash_008, d, d))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = dp(8) })
        }
        content.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        })

        if (list.isEmpty()) {
            content.addView(text(
                Str.s(R.string.trash_009) +
                    Str.q(R.plurals.trash_010, days, days) +
                    Str.s(R.string.trash_011),
                c.onSurfaceVariant, Typo.bodySmall).apply { setPadding(0, dp(8), 0, 0) })
            return
        }
        content.addView(text(Str.q(R.plurals.trash_012, list.size, list.size, days),
            c.onSurfaceVariant, Typo.label).apply { setPadding(dp(4), dp(4), dp(4), dp(10)) })

        val now = System.currentTimeMillis()
        list.forEach { g ->
            content.addView(row(g, now), lp().apply { bottomMargin = dp(8) })
        }
    }

    private fun askClear() {
        val n = History.trash(this).size
        if (n == 0) { toast(Str.s(R.string.trash_013)); return }
        confirmDialog(Str.s(R.string.trash_014),
            Str.q(R.plurals.trash_015, n, n), Str.s(R.string.trash_016), c) {
            confirmDialog(Str.s(R.string.trash_017), Str.s(R.string.trash_018), Str.s(R.string.trash_019), c) {
                History.clearTrash(this)
                refresh()
                toast(Str.s(R.string.trash_020))
            }
        }
    }

    /** 单条彻底删除：也走两次确认 */
    private fun askPurge(g: HistGroup, app: String) {
        val name = g.title.ifEmpty { g.latestText }.ifEmpty { app }
        confirmDialog(Str.s(R.string.trash_021), Str.s(R.string.trash_022, name), Str.s(R.string.trash_023), c) {
            confirmDialog(Str.s(R.string.trash_024), Str.s(R.string.trash_025, name), Str.s(R.string.trash_026), c) {
                History.purge(this, g.key())
                refresh()
                toast(Str.s(R.string.trash_027))
            }
        }
    }

    private fun dayChip(label: String, selected: Boolean, onClick: () -> Unit): TextView =
        text(label, if (selected) c.primary else c.onSurfaceVariant, Typo.label, selected).apply {
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = RippleDrawable(
                ColorStateList.valueOf(tint(c.primary, 0.12f)),
                rounded(this@TrashActivity,
                    if (selected) tint(c.primary, 0.16f) else c.surfaceContainerLow, 16,
                    if (selected) tint(c.primary, 0.38f) else 0, 1),
                null)
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun row(g: HistGroup, now: Long): LinearLayout {
        val pm = packageManager
        val app = AppMeta.labelFor(pm, g.pkg, g.userId)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(12), dp(12))
            background = rounded(this@TrashActivity, c.surfaceContainerLow, 16)
            isClickable = true
            setOnClickListener { restore(g, app) }
        }
        card.addView(appIcon(pm, g.pkg, 36))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(app, c.onSurfaceVariant, Typo.label))
        col.addView(text(g.title.ifEmpty { g.latestText }.ifEmpty { Str.s(R.string.trash_028) }, c.onSurface, Typo.body, true)
            .apply { setPadding(0, dp(2), 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        col.addView(text(Str.q(R.plurals.trash_029, g.count, g.count, rel(g.delTs, now)), c.onSurfaceVariant, Typo.micro)
            .apply { setPadding(0, dp(2), 0, 0) })
        card.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })

        card.addView(text(Str.s(R.string.trash_030), c.error, Typo.label, true).apply {
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = rounded(this@TrashActivity, tint(c.error, 0.12f), 12)
            isClickable = true
            setOnClickListener { askPurge(g, app) }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return card
    }

    private fun restore(g: HistGroup, app: String) {
        if (History.restore(this, g.key())) {
            toast(Str.s(R.string.trash_031, app))
            refresh()
        } else toast(Str.s(R.string.trash_032))
    }

    // ---------------- 已屏蔽（隐藏规则） ----------------

    private fun refreshHidden(hidden: Collection<String>, snoozed: Map<String, SnoozeRule>) {
        if (hidden.isEmpty()) {
            content.addView(text(
                Str.s(R.string.trash_033),
                c.onSurfaceVariant, Typo.bodySmall).apply { setPadding(0, dp(12), 0, 0) })
        } else {
            content.addView(text(Str.q(R.plurals.trash_034, hidden.size, hidden.size),
                c.onSurfaceVariant, Typo.label).apply { setPadding(dp(4), dp(8), dp(4), dp(8)) })
            val box = card(c, c.surfaceContainerLow, 20, 0)
            hidden.sortedByDescending { Hidden.info(this, it)?.createdAt ?: 0L }
                .forEachIndexed { idx, key ->
                    val sp = Hidden.split(key) ?: return@forEachIndexed
                    val (pkg, chId, uid) = sp
                    if (idx > 0) box.addView(divider())
                    box.addView(hiddenRow(key, pkg, chId, uid))
                }
            content.addView(box, lp().apply { topMargin = dp(4) })
        }
        content.addView(text(
            Str.s(R.string.trash_035) +
                Str.s(R.string.trash_036),
            c.onSurfaceVariant, Typo.label).apply { setPadding(dp(4), dp(10), dp(4), 0) })
        rulesFooter(hidden.size, snoozed.size)
    }

    private fun hiddenRow(key: String, pkg: String, chId: String, uid: Int = 0): View {
        val ri = Hidden.info(this, key)
        val chName = ri?.chanName?.takeIf { it.isNotEmpty() }
            ?: ChanStore.chanName(this, pkg, chId, uid).takeIf { it.isNotEmpty() }
        val name = AppMeta.labelFor(packageManager, pkg, uid)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { confirmHidden(key, pkg, chId, name, chName ?: chId, ri, uid) }
        }
        val r1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        r1.addView(text(name, c.onSurface, Typo.body, true), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        r1.addView(tag(Str.s(R.string.trash_037), Tags.GREEN, c.isDark))
        row.addView(r1)
        row.addView(text(Str.s(R.string.trash_038, chName ?: chId, chId), c.onSurfaceVariant, Typo.label)
            .apply { setPadding(0, dp(3), 0, 0) })
        row.addView(text(Str.s(R.string.trash_039, pkg) + (if (uid != 0) Str.s(R.string.trash_040, uid) else ""), c.onSurfaceVariant, Typo.label)
            .apply { setPadding(0, dp(2), 0, 0) })
        row.addView(text(
            Str.s(R.string.trash_041, Hidden.fmtTime(ri?.createdAt ?: 0L), Hidden.fmtTime(ri?.lastHit ?: 0L), ri?.hits ?: 0),
            c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(2), 0, 0) })
        return row
    }

    private fun confirmHidden(key: String, pkg: String, chId: String, appName: String, chName: String, ri: RuleInfo?, uid: Int = 0) {
        val msg = Str.s(R.string.trash_042, appName, pkg, chName, chId) +
            (if (uid != 0) Str.s(R.string.trash_043, uid) else "") +
            Str.s(R.string.trash_044, Hidden.fmtTime(ri?.createdAt ?: 0L)) +
            Str.s(R.string.trash_045, Hidden.fmtTime(ri?.lastHit ?: 0L), ri?.hits ?: 0) +
            Str.s(R.string.trash_046)
        confirmDialog(Str.s(R.string.trash_047, appName), msg, Str.s(R.string.trash_048), c) {
            Hidden.remove(this, pkg, chId, uid)
            toast(Str.s(R.string.trash_049, appName, chId))
            refresh()
        }
    }

    // ---------------- 已延时 ----------------

    private fun refreshSnooze(snoozed: Map<String, SnoozeRule>, hidden: Collection<String>) {
        if (snoozed.isEmpty()) {
            content.addView(text(
                Str.s(R.string.trash_050),
                c.onSurfaceVariant, Typo.bodySmall).apply { setPadding(0, dp(12), 0, 0) })
        } else {
            content.addView(text(Str.q(R.plurals.trash_051, snoozed.size, snoozed.size),
                c.onSurfaceVariant, Typo.label).apply { setPadding(dp(4), dp(8), dp(4), dp(8)) })
            val box = card(c, c.surfaceContainerLow, 20, 0)
            snoozed.entries.sortedBy { it.value.until }.forEachIndexed { idx, (key, r) ->
                val rk = RuleKey.split(key) ?: return@forEachIndexed
                if (idx > 0) box.addView(divider())
                box.addView(snoozeRow(rk.first, rk.second, rk.third, r))
            }
            content.addView(box, lp().apply { topMargin = dp(4) })
        }
        content.addView(text(
            Str.s(R.string.trash_052),
            c.onSurfaceVariant, Typo.label).apply { setPadding(dp(4), dp(10), dp(4), 0) })
        rulesFooter(hidden.size, snoozed.size)
    }

    private fun snoozeRow(pkg: String, chId: String, uid: Int, r: SnoozeRule): View {
        val chName = r.chanName.takeIf { it.isNotEmpty() }
            ?: ChanStore.chanName(this, pkg, chId, uid).takeIf { it.isNotEmpty() } ?: chId
        val name = AppMeta.labelFor(packageManager, pkg, uid)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { confirmUnsnooze(pkg, chId, uid, name, chName, r) }
        }
        row.addView(text("$name · $chName", c.onSurface, Typo.body, true))
        row.addView(text(Str.s(R.string.trash_053, pkg) + (if (uid != 0) Str.s(R.string.trash_054, uid) else "") + Str.s(R.string.trash_055, chId),
            c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(3), 0, 0) })
        row.addView(text(
            Str.s(R.string.trash_056, Hidden.fmtTime(r.until)) + (if (r.hits > 0) Str.s(R.string.trash_057, r.hits) else ""),
            c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(2), 0, 0) })
        return row
    }

    private fun confirmUnsnooze(pkg: String, chId: String, uid: Int, appName: String, chName: String, r: SnoozeRule) {
        confirmDialog(Str.s(R.string.trash_058),
            Str.s(R.string.trash_059, appName, chName, pkg) +
                (if (uid != 0) Str.s(R.string.trash_060, uid) else "") +
                Str.s(R.string.trash_061, chId, Hidden.fmtTime(r.until)) +
                Str.s(R.string.trash_062) +
                Str.s(R.string.trash_063),
            Str.s(R.string.trash_064), c) {
            var back = 0
            r.keys.forEach { k -> if (ListenerService.unsnoozeKey(k)) back++ }
            Snoozed.remove(this, pkg, chId, uid)
            content.postDelayed({ if (!isFinishing) refresh() }, 600)
            toast(Str.s(R.string.trash_065) + if (back > 0) Str.q(R.plurals.trash_066, back, back) else "")
            refresh()
        }
    }

    // ---------------- 规则导出 / 导入 / 清空 ----------------

    private fun rulesFooter(hidden: Int, snoozed: Int) {
        val box = card(c, c.surfaceContainerLow, 20, 0)
        box.addView(actionRow(Str.s(R.string.trash_067),
            Str.q(R.plurals.trash_068, hidden, hidden) + " · " + Str.q(R.plurals.trash_068b, snoozed, snoozed)) { exportRules() })
        box.addView(divider())
        box.addView(actionRow(Str.s(R.string.trash_069), Str.s(R.string.trash_070)) { importRules() })
        if (hidden + snoozed > 0) {
            box.addView(divider())
            box.addView(actionRow(Str.s(R.string.trash_071),
                Str.q(R.plurals.trash_072, hidden, hidden) + " · " + Str.q(R.plurals.trash_072b, snoozed, snoozed)) { askClearAllRules() })
        }
        content.addView(box, lp().apply { topMargin = dp(14) })
    }

    private fun askClearAllRules() {
        val h = Hidden.all(this).size
        val s = Snoozed.all(this).size
        confirmDialog(Str.s(R.string.trash_073),
            Str.q(R.plurals.trash_074, h, h) + Str.q(R.plurals.trash_074b, s, s) +
                Str.s(R.string.trash_075) +
                Str.s(R.string.trash_076) +
                Str.s(R.string.trash_077),
            Str.s(R.string.trash_078), c) {
            confirmDialog(Str.s(R.string.trash_079), Str.s(R.string.trash_080), Str.s(R.string.trash_081), c) {
                Hidden.removeAll(this)
                var back = 0
                Snoozed.clearAll(this).forEach { r -> r.keys.forEach { k -> if (ListenerService.unsnoozeKey(k)) back++ } }
                toast(Str.s(R.string.trash_082) + if (back > 0) Str.q(R.plurals.trash_083, back, back) else "")
                refresh()
            }
        }
    }

    private fun exportRules() {
        val n = Hidden.all(this).size + Snoozed.all(this).size
        if (n == 0) { toast(Str.s(R.string.trash_084)); return }
        try {
            val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, RuleBackup.defaultFileName())
            }
            startActivityForResult(i, REQ_EXPORT)
        } catch (t: Throwable) {
            toast(Str.s(R.string.trash_085, t.message ?: t))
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
            toast(Str.s(R.string.trash_086, t.message ?: t))
        }
    }

    @Deprecated("Activity.onActivityResult 在 Activity 上仍然可用")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        when (requestCode) {
            REQ_EXPORT -> {
                val app = applicationContext
                Thread {
                    var err: String? = null
                    try {
                        val text = RuleBackup.export(app)
                        contentResolver.openOutputStream(uri)?.use { os ->
                            os.write(text.toByteArray(Charsets.UTF_8))
                        } ?: throw IllegalStateException(Str.s(R.string.trash_088))
                    } catch (t: Throwable) { err = t.message ?: t.toString() }
                    runOnUiThread {
                        if (err == null) { toast(Str.s(R.string.trash_089)); Diag.d(this, "rules export ok") }
                        else toast(Str.s(R.string.trash_090, err))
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
                                if (total > 1024 * 1024) throw IllegalStateException(Str.s(R.string.trash_091))
                                buf.write(arr, 0, n)
                            }
                            buf.toString("UTF-8")
                        } ?: throw IllegalStateException(Str.s(R.string.trash_092))
                        scan = RuleBackup.scan(text!!)
                    } catch (t: Throwable) { err = t.message ?: t.toString() }
                    runOnUiThread {
                        if (text == null) { toast(Str.s(R.string.trash_093, err)); return@runOnUiThread }
                        val sc = scan
                        if (sc != null && sc.risky.isNotEmpty()) {
                            val list = sc.risky.take(8).joinToString("\n") { "· $it" } +
                                (if (sc.risky.size > 8) Str.s(R.string.trash_094, sc.risky.size - 8) else "")
                            confirmDialog(Str.s(R.string.trash_095),
                                Str.q(R.plurals.trash_096, sc.hidden, sc.hidden) + Str.q(R.plurals.trash_096b, sc.snooze, sc.snooze) +
                                    Str.s(R.string.trash_097, sc.risky.size, list) +
                                    Str.s(R.string.trash_098),
                                Str.s(R.string.trash_099), c) { doImport(text!!) }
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
                if (r == null) { toast(Str.s(R.string.trash_100, err)); return@runOnUiThread }
                toast(Str.q(R.plurals.trash_101, r.hidden, r.hidden) + " · " +
                    Str.q(R.plurals.trash_101b, r.snooze, r.snooze) +
                    (if (r.skipped > 0) Str.s(R.string.trash_102, r.skipped) else ""))
                refresh()
            }
        }.start()
    }

    // ---------------- 小工具 ----------------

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

    private fun rel(ts: Long, now: Long): String {
        val d = (now - ts).coerceAtLeast(0L)
        return when {
            d < 60_000L -> Str.s(R.string.trash_103)
            d < 3_600_000L -> Str.s(R.string.trash_104, d / 60_000)
            d < 86_400_000L -> Str.s(R.string.trash_105, d / 3_600_000)
            else -> Str.q(R.plurals.trash_106, (d / 86_400_000).toInt(), d / 86_400_000)
        }
    }

    private fun toast(s: String) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val EXTRA_TAB = "tab"
        private const val REQ_EXPORT = 3101
        private const val REQ_IMPORT = 3102

        /** 打开回收站并停在指定分栏：0 已删除 / 1 已屏蔽 / 2 已延时 */
        fun start(ctx: Context, tab: Int = 0) {
            ctx.startActivity(Intent(ctx, TrashActivity::class.java).putExtra(EXTRA_TAB, tab))
        }
    }
}
