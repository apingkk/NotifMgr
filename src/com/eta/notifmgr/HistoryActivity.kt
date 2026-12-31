package com.eta.notifmgr

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 历史通知：收到过的通知（就算已经被撤销 / 清除）都留一条本机记录。
 *
 * 数据来自 [History]（files/history.json，最多 300 条）；不联网、不上传。
 */
class HistoryActivity : Activity() {
    private lateinit var c: M3
    private lateinit var content: LinearLayout
    private var themeKey0 = ""
    private var lastSig = ""
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { refresh(); handler.postDelayed(this, 2000) }
    }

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
        root.addView(topBar(c, "历史通知", onBack = { finish() },
            actions = listOf("清空" to { askClear() })), lp())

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
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }

    private fun askClear() {
        val n = History.count(this)
        if (n == 0) { toast("历史记录是空的"); return }
        confirmDialog("清空历史通知？",
            "会删掉 $n 条历史记录。\n\n" +
                "只会清空本机的历史记录，不影响正在通知栏里的通知，也不动隐藏 / 延时规则。\n\n" +
                "提示：通知栏里还在的通知会在下次同步时被重新记进来；之后新到的通知也照常记录。",
            "清空", c) {
            History.clear(this)
            refresh()
            toast("已清空 $n 条；通知栏里还在的通知会重新记录")
        }
    }

    private fun refresh() {
        val sig = History.stamp(this) + "|" + c.isDark
        if (sig == lastSig) return
        lastSig = sig
        val list = History.all(this)

        content.removeAllViews()
        if (list.isEmpty()) {
            content.addView(text(
                "还没有历史记录。\n收到过的通知会记在这里（本机保存，最多 ${History.MAX} 条）。",
                c.onSurfaceVariant, 14f).apply { setPadding(0, dp(8), 0, 0) })
            return
        }

        content.addView(text("共 ${list.size} 条 · 保存在本机，不上传 · 不导出到诊断日志",
            c.onSurfaceVariant, 12.5f).apply { setPadding(dp(4), dp(6), dp(4), dp(10)) })

        // 按日期分组（今天 / 昨天 / MM-dd）
        val dayFmt = SimpleDateFormat("MM-dd", Locale.getDefault())
        val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        val today = dayKey(System.currentTimeMillis())
        val yesterday = dayKey(System.currentTimeMillis() - 24 * 3600_000L)

        var lastDay = ""
        list.forEach { h ->
            val dk = dayKey(h.ts)
            if (dk != lastDay) {
                lastDay = dk
                val label = when (dk) {
                    today -> "今天"
                    yesterday -> "昨天"
                    else -> dayFmt.format(Date(h.ts))
                }
                content.addView(text(label, c.onSurfaceVariant, 14f, true).apply {
                    setPadding(dp(4), dp(14), dp(4), dp(6))
                })
            }
            content.addView(row(h, timeFmt), lp().apply { bottomMargin = dp(8) })
        }
    }

    private fun dayKey(ts: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = ts }
        return "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.DAY_OF_YEAR)}"
    }

    private fun row(h: HistItem, timeFmt: SimpleDateFormat): LinearLayout {
        val pm = packageManager
        val app = AppMeta.label(pm, h.pkg)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)),
                rounded(this@HistoryActivity, c.surfaceContainerLow, 16), null)
        }
        card.addView(appIcon(pm, h.pkg, 38))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(text(app, c.onSurfaceVariant, 12.5f),
            lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(text(timeFmt.format(Date(h.ts)), c.onSurfaceVariant, 12f))
        col.addView(head)
        val title = h.title.ifEmpty { "（无标题）" }
        col.addView(text(title, c.onSurface, 15.5f, true).apply { setPadding(0, dp(2), 0, 0) })
        if (h.text.isNotEmpty()) {
            col.addView(text(h.text, c.onSurfaceVariant, 13.5f).apply {
                setPadding(0, dp(2), 0, 0)
                maxLines = 4
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
        }
        card.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        return card
    }

    private fun toast(s: String) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()
    }
}
