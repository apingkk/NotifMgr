package com.eta.notifmgr

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 点状态栏那条聚合通知 → 从底部弹出的「最近通知」卡片面板。
 *
 * 样式复用消息页：毛玻璃底卡片、应用图标、应用名 + 时间、标题 + 摘要、条数角标；
 * 点卡片 → 打开对应应用；长按卡片 → 进消息页；点面板外 / 返回键关闭。
 * 面板最多显示 [MAX] 条，底部有「查看全部」跳消息页。
 *
 * 主题：透明窗口 + 自己画遮罩，不用 Dialog（避免窗口类型与通知跳转冲突）。
 */
class NotiSheetActivity : Activity() {
    private lateinit var c: M3
    private var panel: LinearLayout? = null

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        c = M3.of(this)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setDimAmount(0f)
        // 状态栏图标颜色跟着主题
        try { m3Window(c) } catch (_: Throwable) { }
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        build()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        build()
    }

    private fun build() {
        val root = FrameLayout(this).apply { setBackgroundColor(0xB3000000.toInt()) }
        root.setOnClickListener { finish() }
        // 吃掉点在手柄/标题处的点击，避免误关
        root.setOnApplyWindowInsetsListener { v, ins ->
            v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom)
            ins
        }

        val p = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(10))
            background = glassBg(c, 28)
            isClickable = true          // 消费点击，不穿透到遮罩
            setOnClickListener { }
        }
        // 顶部把手
        p.addView(View(this).apply {
            background = rounded(this@NotiSheetActivity, tint(c.onSurface, 0.28f), 2)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(8)
            }
        })

        val list = History.all(this)
        val total = list.sumOf { it.count }

        // 标题行：最近通知 + 查看全部
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), dp(6))
        }
        head.addView(text("最近通知", c.onSurface, 17f, true))
        head.addView(text("  ·  $total 条", c.onSurfaceVariant, 12.5f),
            lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(text("查看全部 ›", c.primary, 13f, true).apply {
            setPadding(dp(10), dp(6), dp(8), dp(6))
            isClickable = true
            setOnClickListener {
                startActivity(Intent(this@NotiSheetActivity, HistoryActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                finish()
            }
        })
        p.addView(head)

        val cards = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(0), dp(4), dp(4))
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(cards)
        }
        p.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val now = System.currentTimeMillis()
        val show = list.take(MAX)
        if (show.isEmpty()) {
            cards.addView(text("还没有收到通知。\n收到过的通知会出现在这里。", c.onSurfaceVariant, 13.5f)
                .apply { setPadding(dp(12), dp(10), dp(12), dp(14)) })
        } else {
            show.forEach { g ->
                cards.addView(card(g, now), lp().apply { bottomMargin = dp(8) })
            }
        }

        // 面板限高：滚动区最多屏幕 58%，超出就滚动（上面留出空白能看到底下的界面）
        val dm = resources.displayMetrics
        val maxH = (dm.heightPixels * 0.58f).toInt()
        scroll.post {
            if (scroll.height > maxH) {
                val lp2 = scroll.layoutParams
                lp2.height = maxH
                scroll.layoutParams = lp2
            }
        }

        val wrap = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM).apply {
            leftMargin = dp(8); rightMargin = dp(8); bottomMargin = dp(8)
        }
        root.addView(p, wrap)
        root.setOnClickListener { finish() }
        setContentView(root)
        panel = p

        // 入场动画：从底部滑上来
        p.translationY = dp(60).toFloat()
        p.alpha = 0f
        p.animate().translationY(0f).alpha(1f).setDuration(180).start()
    }

    /** 一张通知卡片：和消息页同样的毛玻璃卡（简化版，不带左滑） */
    private fun card(g: HistGroup, now: Long): View {
        val pm = packageManager
        val app = AppMeta.labelFor(pm, g.pkg, g.userId)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = RippleDrawable(
                ColorStateList.valueOf(tint(c.onSurface, 0.08f)),
                glassBg(c, 18),
                rounded(this@NotiSheetActivity, Color.WHITE, 18))
            isClickable = true
            setOnClickListener { openApp(g.pkg, app, g.userId) }
            setOnLongClickListener {
                startActivity(Intent(this@NotiSheetActivity, HistoryActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                finish(); true
            }
        }

        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP }
        head.addView(appIcon(pm, g.pkg, 36))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val line1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        line1.addView(text(app, c.onSurfaceVariant, 12.5f), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        line1.addView(text(relTime(g.lastTs, now), c.onSurfaceVariant, 12f))
        col.addView(line1)
        col.addView(text(g.title.ifEmpty { "（无标题）" }, c.onSurface, 15.5f, true)
            .apply { setPadding(0, dp(2), 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        if (g.latestText.isNotEmpty()) {
            col.addView(text(g.latestText, c.onSurfaceVariant, 13.5f).apply {
                setPadding(0, dp(3), 0, 0); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            })
        }
        head.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })

        if (g.count > 1) {
            head.addView(text("${g.count}", c.primary, 12f, true).apply {
                setPadding(dp(7), dp(2), dp(7), dp(2))
                background = rounded(this@NotiSheetActivity, tint(c.primary, 0.14f), 9)
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { marginStart = dp(8) })
        }
        card.addView(head, lp())
        return card
    }

    private fun openApp(pkg: String, app: String, userId: Int = 0) {
        val i = packageManager.getLaunchIntentForPackage(pkg)
        if (i == null) { toast("「$app」没有可以启动的界面"); return }
        if (userId != 0) {
            val comp = i.component ?: return
            Thread {
                val r = com.eta.notifmgr.priv.Privilege.of(applicationContext)
                    .exec("am start --user $userId -n ${comp.packageName}/${comp.className}", 6000)
                if (!r.ok) runOnUiThread { toast("打不开分身「$app」") }
            }.start()
            finish()
            return
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { startActivity(i) } catch (t: Throwable) { toast("打不开「$app」") }
        finish()
    }

    private fun relTime(ts: Long, now: Long): String {
        val d = now - ts
        return when {
            d < 60_000L -> "刚刚"
            d < 3_600_000L -> "${d / 60_000} 分钟前"
            d < 86_400_000L && dayKey(ts) == dayKey(now) -> "${d / 3_600_000} 小时前"
            dayKey(ts) == dayKey(now - 86_400_000L) -> "昨天"
            d < 86_400_000L -> "${d / 3_600_000} 小时前"
            else -> SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(ts))
        }
    }

    private fun dayKey(ts: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = ts }
        return "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.DAY_OF_YEAR)}"
    }

    private fun toast(s: String) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val MAX = 12
    }
}
