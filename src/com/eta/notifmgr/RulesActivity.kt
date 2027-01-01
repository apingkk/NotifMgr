package com.eta.notifmgr

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * 规则页（设置 → 规则 → 查看全部规则）：
 * 分段「全部 | 隐藏 | 延时」，列出本机保存的隐藏规则（自动撤销）与延时规则，点一条可恢复 / 取消。
 */
class RulesActivity : Activity() {
    private lateinit var c: M3
    private lateinit var content: LinearLayout
    private lateinit var svScroll: ScrollView
    private var tab = 0            // 0 全部 / 1 隐藏 / 2 延时
    private var themeKey0 = ""
    private lateinit var sv: ScrollView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        c = M3.of(this)
        themeKey0 = Theme.key(this)
        val root = FrameLayout(this).apply { setBackgroundColor(c.surface) }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c.surface)
        }
        header.statusBarPadding()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(2))
        }
        row.addView(text("←", c.onSurface, 22f).apply {
            setPadding(dp(12), dp(4), dp(12), dp(4))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { finish() }
        })
        row.addView(text("规则", c.onSurface, 26f, true), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            .apply { marginStart = dp(6) })
        header.addView(row, lp())
        root.addView(header, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(28))
        }
        content.padTopFor(header)
        svScroll = ScrollView(this).apply { addView(content) }
        root.addView(svScroll, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        header.bringToFront()
        setContentView(root)
        m3Window(c)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (themeKey0 != Theme.key(this)) { recreate(); return }
        refresh()
    }

    private fun refresh() {
        content.removeAllViews()
        val hidden = Hidden.all(this)
        val snoozed = Snoozed.all(this)

        // ---- 分段：全部 | 隐藏 | 延时 ----
        val seg = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rounded(this@RulesActivity, c.surfaceContainerLow, 14)
        }
        val labels = arrayOf("全部 ${hidden.size + snoozed.size}", "隐藏 ${hidden.size}", "延时 ${snoozed.size}")
        labels.forEachIndexed { i, label ->
            val sel = tab == i
            val cell = LinearLayout(this).apply {
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(8), dp(4), dp(8))
                isClickable = true
                background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)),
                    if (sel) rounded(this@RulesActivity, tint(c.primary, 0.12f), 11) else null, null)
                setOnClickListener { tab = i; refresh() }
            }
            cell.addView(text(label, if (sel) c.primary else c.onSurfaceVariant, 13f, sel))
            seg.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(2); marginEnd = dp(2)
            })
        }
        content.addView(seg, lp().apply { topMargin = dp(6) })

        val showHidden = tab == 0 || tab == 1
        val showSnooze = tab == 0 || tab == 2

        if (showHidden) {
            if (tab == 0) subTitle("已隐藏（自动撤销）${hidden.size}")
            if (hidden.isEmpty()) {
                content.addView(text("暂无隐藏规则。\n在通知上选「隐藏此类通知」后，会出现在这里。",
                    c.onSurfaceVariant, 13f).apply { setPadding(dp(4), dp(10), dp(4), 0) })
            } else {
                val box = card(c, c.surfaceContainerLow, 20, 0)
                hidden.sortedByDescending { Hidden.info(this, it)?.createdAt ?: 0L }
                    .forEachIndexed { idx, key ->
                        val sp = Hidden.split(key) ?: return@forEachIndexed
                        val (pkg, chId, uid) = sp
                        if (idx > 0) box.addView(divider())
                        box.addView(hiddenRow(key, pkg, chId, uid))
                    }
                content.addView(box, lp().apply { topMargin = dp(8) })
            }
        }

        if (showSnooze) {
            if (tab == 0) subTitle("已延时（按通知类型）${snoozed.size}")
            if (snoozed.isEmpty()) {
                content.addView(text("暂无延时规则。\n可按通知类别设置延时，到期自动恢复。",
                    c.onSurfaceVariant, 13f).apply { setPadding(dp(4), dp(10), dp(4), 0) })
            } else {
                val box = card(c, c.surfaceContainerLow, 20, 0)
                snoozed.entries.sortedBy { it.value.until }.forEachIndexed { idx, (key, r) ->
                    val i = key.indexOf('|')
                    if (i <= 0) return@forEachIndexed
                    if (idx > 0) box.addView(divider())
                    box.addView(snoozeRow(key.substring(0, i), key.substring(i + 1), r))
                }
                content.addView(box, lp().apply { topMargin = dp(8) })
            }
        }

        content.addView(text(
            "点一条可查看详情并恢复。已隐藏：只删规则，之后该渠道的新通知正常显示（已撤销的旧通知不会回来）。\n" +
                "已延时：取消后该类型的新通知正常显示，并把当时延时的通知拉回来。",
            c.onSurfaceVariant, 12f).apply { setPadding(dp(4), dp(12), dp(4), 0) })
    }

    private fun subTitle(t: String) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(16), dp(4), dp(2))
        }
        row.addView(View(this).apply {
            background = rounded(this@RulesActivity, c.primary, 2)
            layoutParams = LinearLayout.LayoutParams(dp(3), dp(13)).apply { marginEnd = dp(8) }
        })
        row.addView(text(t, c.primary, 13f, true))
        content.addView(row)
    }

    private fun hiddenRow(key: String, pkg: String, chId: String, uid: Int = 0): View {
        val ri = Hidden.info(this, key)
        val chName = ri?.chanName?.takeIf { it.isNotEmpty() }
            ?: ChanStore.chanName(this, pkg, chId).takeIf { it.isNotEmpty() }
        val name = AppMeta.labelFor(packageManager, pkg, uid)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { confirmHidden(key, pkg, chId, name, chName ?: chId, ri, uid) }
        }
        val r1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        r1.addView(text(name, c.onSurface, 15f, true), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        r1.addView(tag("启用中", TAG_GREEN, c.isDark))
        row.addView(r1)
        row.addView(text("渠道：${chName ?: chId}（$chId）", c.onSurfaceVariant, 12f)
            .apply { setPadding(0, dp(3), 0, 0) })
        row.addView(text("包名：$pkg", c.onSurfaceVariant, 12f).apply { setPadding(0, dp(2), 0, 0) })
        row.addView(text(
            "创建：${Hidden.fmtTime(ri?.createdAt ?: 0L)} · 最近命中：${Hidden.fmtTime(ri?.lastHit ?: 0L)} · 命中 ${ri?.hits ?: 0} 次",
            c.onSurfaceVariant, 12f).apply { setPadding(0, dp(2), 0, 0) })
        return row
    }

    private fun snoozeRow(pkg: String, chId: String, r: SnoozeRule): View {
        val chName = r.chanName.takeIf { it.isNotEmpty() }
            ?: ChanStore.chanName(this, pkg, chId).takeIf { it.isNotEmpty() } ?: chId
        val name = AppMeta.label(packageManager, pkg)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(12))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { confirmUnsnooze(pkg, chId, name, chName, r) }
        }
        row.addView(text("$name · $chName", c.onSurface, 15f, true))
        row.addView(text("包名：$pkg · 渠道：$chId", c.onSurfaceVariant, 12f).apply { setPadding(0, dp(3), 0, 0) })
        row.addView(text(
            "延时到：${Hidden.fmtTime(r.until)}" + (if (r.hits > 0) " · 已自动延时 ${r.hits} 次" else ""),
            c.onSurfaceVariant, 12f).apply { setPadding(0, dp(2), 0, 0) })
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

    private fun confirmUnsnooze(pkg: String, chId: String, appName: String, chName: String, r: SnoozeRule) {
        confirmDialog("取消延时？",
            "类型：$appName · $chName\n包名：$pkg\n渠道：$chId\n延时到：${Hidden.fmtTime(r.until)}\n\n" +
                "取消后删除这条规则，之后这个类型的新通知正常显示；\n" +
                "已被延时的通知会尝试立刻拉回来（个别拉不回就等它自然到期）。",
            "取消延时", c) {
            var back = 0
            r.keys.forEach { k -> if (ListenerService.unsnoozeKey(k)) back++ }
            Snoozed.remove(this, pkg, chId)
            content.postDelayed({ if (!isFinishing) refresh() }, 600)
            toast("已取消延时" + if (back > 0) "，$back 条通知已拉回" else "")
            refresh()
        }
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(tint(c.outlineVariant, 0.55f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            marginStart = dp(18)
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
