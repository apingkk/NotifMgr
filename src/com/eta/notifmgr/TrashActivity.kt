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
        barHolder.addView(topBar(c, "回收站", onBack = { finish() },
            icons = if (tab == 0) listOf(TopIcon(R.drawable.ic_menu_clear, "清空回收站") { askClear() })
            else emptyList()))

        content.removeAllViews()
        content.addView(segment(
            arrayOf("已删除 ${trash.size}", "已屏蔽 ${hidden.size}", "已延时 ${snoozed.size}"), tab) { tab = it; refresh() })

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
        chips.addView(text("保留", c.onSurfaceVariant, Typo.label)
            .apply { setPadding(0, 0, dp(8), 0) })
        arrayOf(3, 7, 30).forEach { d ->
            chips.addView(dayChip("$d 天", days == d) {
                getSharedPreferences("cfg", MODE_PRIVATE).edit().putInt("trash_days", d).apply()
                refresh()
                toast("已删除记录保留 $d 天，到期自动清除")
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = dp(8) })
        }
        content.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        })

        if (list.isEmpty()) {
            content.addView(text(
                "已删除是空的。\n在「消息」里左滑一条通知 → 删除，就会出现在这里（可恢复）。\n" +
                    "超过 48 小时的通知也会自动移入这里，保留 $days 天后自动清除。\n" +
                    "已屏蔽 / 已延时的类型规则在另外两栏，永不过期，清空回收站也不会动它们。",
                c.onSurfaceVariant, Typo.bodySmall).apply { setPadding(0, dp(8), 0, 0) })
            return
        }
        content.addView(text("共 ${list.size} 条 · 保留 $days 天，到期自动清除 · 点一下恢复，右边「彻底」删掉",
            c.onSurfaceVariant, Typo.label).apply { setPadding(dp(4), dp(4), dp(4), dp(10)) })

        val now = System.currentTimeMillis()
        list.forEach { g ->
            content.addView(row(g, now), lp().apply { bottomMargin = dp(8) })
        }
    }

    private fun askClear() {
        val n = History.trash(this).size
        if (n == 0) { toast("回收站没有已删除的记录"); return }
        confirmDialog("清空已删除记录？",
            "会彻底删掉 $n 条已删除的记录，不能恢复。\n已屏蔽 / 已延时的类型规则不受影响。", "清空", c) {
            confirmDialog("再确认一次", "清空已删除记录不可恢复。", "确定清空", c) {
                History.clearTrash(this)
                refresh()
                toast("已清空已删除记录")
            }
        }
    }

    /** 单条彻底删除：也走两次确认 */
    private fun askPurge(g: HistGroup, app: String) {
        val name = g.title.ifEmpty { g.latestText }.ifEmpty { app }
        confirmDialog("彻底删除？", "「$name」将不能恢复。", "删除", c) {
            confirmDialog("再确认一次", "「$name」彻底删除后找不回来。", "确定删除", c) {
                History.purge(this, g.key())
                refresh()
                toast("已彻底删除")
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
        col.addView(text(g.title.ifEmpty { g.latestText }.ifEmpty { "（无标题）" }, c.onSurface, Typo.body, true)
            .apply { setPadding(0, dp(2), 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        col.addView(text("${g.count} 条 · 删除于 ${rel(g.delTs, now)} · 点一下恢复", c.onSurfaceVariant, Typo.micro)
            .apply { setPadding(0, dp(2), 0, 0) })
        card.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })

        card.addView(text("彻底", c.error, Typo.label, true).apply {
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = rounded(this@TrashActivity, tint(c.error, 0.12f), 12)
            isClickable = true
            setOnClickListener { askPurge(g, app) }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return card
    }

    private fun restore(g: HistGroup, app: String) {
        if (History.restore(this, g.key())) {
            toast("已恢复「$app」")
            refresh()
        } else toast("恢复失败：记录已经不在了")
    }

    // ---------------- 已屏蔽（隐藏规则） ----------------

    private fun refreshHidden(hidden: Collection<String>, snoozed: Map<String, SnoozeRule>) {
        if (hidden.isEmpty()) {
            content.addView(text(
                "暂无屏蔽规则。\n在「消息」里左滑一条通知 → 屏蔽，该类型以后到达会自动撤销，规则会列在这里（永不过期）。",
                c.onSurfaceVariant, Typo.bodySmall).apply { setPadding(0, dp(12), 0, 0) })
        } else {
            content.addView(text("共 ${hidden.size} 条 · 按 应用 + 类型 生效 · 永不过期 · 点一条可恢复",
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
            "恢复只删规则：之后该类型的新通知正常显示，已撤销的旧通知回不来。\n" +
                "屏蔽不改系统的通知渠道设置，也不影响回收站里的记录。",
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
        r1.addView(tag("启用中", Tags.GREEN, c.isDark))
        row.addView(r1)
        row.addView(text("类型：${chName ?: chId}（$chId）", c.onSurfaceVariant, Typo.label)
            .apply { setPadding(0, dp(3), 0, 0) })
        row.addView(text("包名：$pkg" + (if (uid != 0) " · 分身（user $uid）" else ""), c.onSurfaceVariant, Typo.label)
            .apply { setPadding(0, dp(2), 0, 0) })
        row.addView(text(
            "创建：${Hidden.fmtTime(ri?.createdAt ?: 0L)} · 最近命中：${Hidden.fmtTime(ri?.lastHit ?: 0L)} · 命中 ${ri?.hits ?: 0} 次",
            c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(2), 0, 0) })
        return row
    }

    private fun confirmHidden(key: String, pkg: String, chId: String, appName: String, chName: String, ri: RuleInfo?, uid: Int = 0) {
        val msg = "应用：$appName\n包名：$pkg\n渠道：$chName（$chId）\n" +
            (if (uid != 0) "空间：分身（user $uid）\n" else "") +
            "创建：${Hidden.fmtTime(ri?.createdAt ?: 0L)}\n" +
            "最近命中：${Hidden.fmtTime(ri?.lastHit ?: 0L)} · 命中 ${ri?.hits ?: 0} 次\n\n" +
            "恢复只删除这条规则：之后该渠道的新通知会正常显示。\n已撤销的旧通知无法回来。"
        confirmDialog("恢复规则：$appName", msg, "恢复规则", c) {
            Hidden.remove(this, pkg, chId, uid)
            toast("已恢复：$appName / $chId")
            refresh()
        }
    }

    // ---------------- 已延时 ----------------

    private fun refreshSnooze(snoozed: Map<String, SnoozeRule>, hidden: Collection<String>) {
        if (snoozed.isEmpty()) {
            content.addView(text(
                "暂无延时规则。\n在通知上选「延时通知…」会按通知类型设置延时，到期自动失效。",
                c.onSurfaceVariant, Typo.bodySmall).apply { setPadding(0, dp(12), 0, 0) })
        } else {
            content.addView(text("共 ${snoozed.size} 条 · 按通知类型生效 · 到期自动恢复 · 点一条可取消",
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
            "取消后删掉这条规则，之后这个类型的新通知正常显示，并把当时延时的通知拉回来。",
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
        row.addView(text("包名：$pkg" + (if (uid != 0) " · 分身（user $uid）" else "") + " · 渠道：$chId",
            c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(3), 0, 0) })
        row.addView(text(
            "延时到：${Hidden.fmtTime(r.until)}" + (if (r.hits > 0) " · 已自动延时 ${r.hits} 次" else ""),
            c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(2), 0, 0) })
        return row
    }

    private fun confirmUnsnooze(pkg: String, chId: String, uid: Int, appName: String, chName: String, r: SnoozeRule) {
        confirmDialog("取消延时？",
            "类型：$appName · $chName\n包名：$pkg\n" +
                (if (uid != 0) "空间：分身（user $uid）\n" else "") +
                "渠道：$chId\n延时到：${Hidden.fmtTime(r.until)}\n\n" +
                "取消后删除这条规则，之后这个类型的新通知正常显示；\n" +
                "已被延时的通知会尝试立刻拉回来（个别拉不回就等它自然到期）。",
            "取消延时", c) {
            var back = 0
            r.keys.forEach { k -> if (ListenerService.unsnoozeKey(k)) back++ }
            Snoozed.remove(this, pkg, chId, uid)
            content.postDelayed({ if (!isFinishing) refresh() }, 600)
            toast("已取消延时" + if (back > 0) "，$back 条通知已拉回" else "")
            refresh()
        }
    }

    // ---------------- 规则导出 / 导入 / 清空 ----------------

    private fun rulesFooter(hidden: Int, snoozed: Int) {
        val box = card(c, c.surfaceContainerLow, 20, 0)
        box.addView(actionRow("导出规则", "屏蔽 $hidden 条 · 延时 $snoozed 条，保存为 JSON") { exportRules() })
        box.addView(divider())
        box.addView(actionRow("导入规则", "从 JSON 合并进来，已存在的不覆盖") { importRules() })
        if (hidden + snoozed > 0) {
            box.addView(divider())
            box.addView(actionRow("清空全部规则", "已屏蔽 $hidden 条 · 已延时 $snoozed 条") { askClearAllRules() })
        }
        content.addView(box, lp().apply { topMargin = dp(14) })
    }

    private fun askClearAllRules() {
        val h = Hidden.all(this).size
        val s = Snoozed.all(this).size
        confirmDialog("清空全部规则？",
            "将删除 $h 条屏蔽规则和 $s 条延时规则。\n" +
                "· 屏蔽规则删除后，这些渠道的新通知会重新出现；\n" +
                "· 延时规则删除后，该类型的新通知正常显示，正在延时的通知会尝试拉回来。\n" +
                "已撤销的旧通知无法恢复。",
            "继续", c) {
            confirmDialog("再次确认", "确认清空全部规则？此操作不可撤销。", "全部清空", c) {
                Hidden.removeAll(this)
                var back = 0
                Snoozed.clearAll(this).forEach { r -> r.keys.forEach { k -> if (ListenerService.unsnoozeKey(k)) back++ } }
                toast("已清空全部规则" + if (back > 0) "，$back 条通知已拉回" else "")
                refresh()
            }
        }
    }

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
                                "共 ${sc.hidden} 条屏蔽规则、${sc.snooze} 条延时规则。\n\n" +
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
                toast("已导入：屏蔽 ${r.hidden} 条 · 延时 ${r.snooze} 条" +
                    (if (r.skipped > 0) "（跳过 ${r.skipped} 条）" else ""))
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
            d < 60_000L -> "刚刚"
            d < 3_600_000L -> "${d / 60_000} 分钟前"
            d < 86_400_000L -> "${d / 3_600_000} 小时前"
            else -> "${d / 86_400_000} 天前"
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
