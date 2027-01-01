package com.eta.notifmgr

import android.app.Activity
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 回收站：消息页左滑删除的通知（组）都在这里，可以恢复或彻底删除。
 *
 * 数据在 History（同一份 history.json 里 delTs>0 的组），最多 100 组。
 */
class TrashActivity : Activity() {
    private lateinit var c: M3
    private lateinit var content: LinearLayout
    private var themeKey0 = ""

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        c = M3.of(this)
        themeKey0 = Theme.key(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c.surface)
        }
        root.setOnApplyWindowInsetsListener { v, ins ->
            v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom)
            ins
        }
        root.addView(topBar(c, "回收站", onBack = { finish() },
            icons = listOf(TopIcon(R.drawable.ic_menu_clear, "清空回收站") { askClear() })), lp())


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

    private fun askClear() {
        val n = History.trash(this).size
        if (n == 0) { toast("回收站是空的"); return }
        confirmDialog("清空回收站？", "会彻底删掉 $n 条已删除的记录，不能恢复。", "清空", c) {
            confirmDialog("再确认一次", "清空回收站不可恢复。", "确定清空", c) {
                History.clearTrash(this)
                refresh()
                toast("已清空回收站")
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

    private fun refresh() {
        val days = History.trashDays(this)
        val list = History.trash(this)
        content.removeAllViews()

        // 回收站保留天数（到期自动清除）
        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(8))
        }
        chips.addView(text("保留", c.onSurfaceVariant, 12.5f)
            .apply { setPadding(0, 0, dp(8), 0) })
        arrayOf(3, 7, 30).forEach { d ->
            chips.addView(dayChip("$d 天", days == d) {
                getSharedPreferences("cfg", MODE_PRIVATE).edit().putInt("trash_days", d).apply()
                refresh()
                toast("回收站保留 $d 天，到期自动清除")
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = dp(8) })
        }
        content.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        })

        if (list.isEmpty()) {
            content.addView(text("回收站是空的。\n在「消息」里左滑一条通知 → 删除，就会出现在这里（可恢复）。\n超过 48 小时的通知也会自动移入这里，保留 $days 天后自动清除。",
                c.onSurfaceVariant, 14f).apply { setPadding(0, dp(8), 0, 0) })
            return
        }
        content.addView(text("共 ${list.size} 条 · 保留 $days 天，到期自动清除 · 删除后仍在本机，不上传",
            c.onSurfaceVariant, 12.5f).apply { setPadding(dp(4), dp(4), dp(4), dp(10)) })

        val now = System.currentTimeMillis()
        list.forEach { g ->
            content.addView(row(g, now), lp().apply { bottomMargin = dp(8) })
        }
    }

    private fun dayChip(label: String, selected: Boolean, onClick: () -> Unit): TextView =
        text(label, if (selected) c.primary else c.onSurfaceVariant, 12.5f, selected).apply {
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(tint(c.primary, 0.12f)),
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
        col.addView(text(app, c.onSurfaceVariant, 12.5f))
        col.addView(text(g.title.ifEmpty { g.latestText }.ifEmpty { "（无标题）" }, c.onSurface, 15f, true)
            .apply { setPadding(0, dp(2), 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        col.addView(text("${g.count} 条 · 删除于 ${rel(g.delTs, now)} · 点一下恢复", c.onSurfaceVariant, 11.5f)
            .apply { setPadding(0, dp(2), 0, 0) })
        card.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })

        card.addView(text("彻底", c.error, 12.5f, true).apply {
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
}
