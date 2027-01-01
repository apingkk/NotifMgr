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
import android.view.MotionEvent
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
    /** 当前左滑展开的卡片 key（同时只开一个） */
    private var swipeOpenKey: String? = null
    private val swipeViews = HashMap<String, View>()
    private val swipeRows = HashMap<String, View>()
    /** 面板里卡片滑动区露出的操作宽度（只放一个「删除」） */
    private val swipeW by lazy { dp(96) }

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

    private fun build(animateIn: Boolean = true) {
        swipeOpenKey = null
        swipeViews.clear()
        swipeRows.clear()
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
        head.addView(text(Str.s(R.string.sheet_001), c.onSurface, 17f, true))
        head.addView(text(Str.q(R.plurals.sheet_002, total, total), c.onSurfaceVariant, Typo.label),
            lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // 右上角：清空通知栏和全部记录
        val clearBtn = roundIconBtn(c, R.drawable.ic_menu_clear, Str.s(R.string.sheet_003)) { askClearAll() }
        attachIconTip(clearBtn, Str.s(R.string.sheet_004), c)
        head.addView(clearBtn, LinearLayout.LayoutParams(dp(40), dp(40)))
        head.addView(text(Str.s(R.string.sheet_005), c.primary, Typo.caption, true).apply {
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
            cards.addView(text(Str.s(R.string.sheet_006), c.onSurfaceVariant, Typo.caption)
                .apply { setPadding(dp(12), dp(10), dp(12), dp(14)) })
        } else {
            show.forEach { g ->
                cards.addView(swipeWrap(g, card(g, now)), lp().apply { bottomMargin = dp(8) })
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

        // 入场动画：从底部滑上来（重刷列表时不播）
        if (animateIn) {
            p.translationY = dp(60).toFloat()
            p.alpha = 0f
            p.animate().translationY(0f).alpha(1f).setDuration(180).start()
        }
    }

    /** 清空通知栏和全部记录：先确认（移入回收站 + 清空通知栏） */
    private fun askClearAll() {
        val n = History.all(this).sumOf { it.count }
        val shadeN = ListenerService.items().size
        if (n == 0 && shadeN == 0) { toast(Str.s(R.string.sheet_007)); return }
        confirmDialog(Str.s(R.string.sheet_008),
            Str.q(R.plurals.sheet_009, n, n) + Str.q(R.plurals.sheet_009b, shadeN, shadeN) +
                Str.s(R.string.sheet_010) +
                Str.s(R.string.sheet_011) +
                Str.q(R.plurals.sheet_012, History.trashDays(this), History.trashDays(this)),
            Str.s(R.string.sheet_013), c) {
            val (moved, cancelled, held) = clearAllNow(this)
            try { Capture.update(this) } catch (_: Throwable) { }
            val tail = when {
                held > 0 -> Str.s(R.string.sheet_014, cancelled, held)
                cancelled > 0 -> Str.s(R.string.sheet_015, cancelled)
                else -> ""
            }
            toast(Str.s(R.string.sheet_016, moved, tail))
            if (History.all(this).isEmpty() && ListenerService.items().isEmpty()) finish()
            else build(animateIn = false)
        }
    }

    /** 单条左滑删除：记录进回收站 + 把系统里那条也撤掉（避免 24h 后自己弹回来） */
    private fun deleteOne(g: HistGroup) {
        val app = AppMeta.labelFor(packageManager, g.pkg, g.userId)
        val title = g.title.ifEmpty { g.latestText }.ifEmpty { Str.s(R.string.sheet_017) }
        if (History.remove(this, g.key())) {
            if (g.fkey.isNotEmpty()) {
                try { ListenerService.cancelKey(g.fkey) } catch (_: Throwable) { }
            }
            try { Capture.update(this) } catch (_: Throwable) { }
            toast(Str.s(R.string.sheet_018, title))
            build(animateIn = false)
        } else toast(Str.s(R.string.sheet_019))
    }

    /** 把卡片包成可左滑的：底下露出一个「删除」按钮（和消息页同一套手势） */
    private fun swipeWrap(g: HistGroup, card: View): View {
        val key = g.key()
        val box = FrameLayout(this)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(swipeW, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END)
        }
        val del = text(Str.s(R.string.sheet_020), c.error, Typo.label, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(4), 0, dp(4), 0)
            background = RippleDrawable(ColorStateList.valueOf(tint(c.error, 0.14f)),
                rounded(this@NotiSheetActivity, tint(c.error, 0.12f), 14, tint(c.error, 0.26f), 1), null)
            isClickable = true
            setOnClickListener { deleteOne(g) }
        }
        row.addView(del, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        row.visibility = View.INVISIBLE
        box.addView(row)

        card.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        box.addView(card)
        swipeViews[key] = card
        swipeRows[key] = row

        card.setOnTouchListener(object : View.OnTouchListener {
            var downX = 0f
            var downY = 0f
            var baseX = 0f
            var dragging = false

            override fun onTouch(v: View, ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.rawX; downY = ev.rawY
                        baseX = v.translationX
                        dragging = false
                        return false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = ev.rawX - downX
                        val dy = ev.rawY - downY
                        if (!dragging) {
                            if (Math.abs(dx) > dp(8) && Math.abs(dx) > Math.abs(dy)) {
                                dragging = true
                                v.animate().cancel()
                                // 卡片有长按（进消息页）：拖动开始必须取消长按，否则按住 400ms 会误触发长按
                                v.cancelLongPress()
                                v.isPressed = false
                                if (swipeOpenKey != null && swipeOpenKey != key) collapseSwipe()
                                v.parent?.requestDisallowInterceptTouchEvent(true)
                            }
                        }
                        if (dragging) {
                            v.translationX = (baseX + dx).coerceIn(-swipeW.toFloat(), 0f)
                            row.visibility = if (v.translationX < -0.5f) View.VISIBLE else View.INVISIBLE
                            return true
                        }
                        return false
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (dragging) {
                            dragging = false
                            v.cancelLongPress()
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                            if (v.translationX < -swipeW / 2f) {
                                swipeOpenKey = key
                                row.visibility = View.VISIBLE
                                v.animate().translationX(-swipeW.toFloat()).setDuration(180).start()
                            } else {
                                if (swipeOpenKey == key) swipeOpenKey = null
                                row.visibility = View.INVISIBLE
                                v.animate().translationX(0f).setDuration(180).start()
                            }
                            return true
                        }
                        return false
                    }
                }
                return false
            }
        })
        return box
    }

    private fun collapseSwipe() {
        val k = swipeOpenKey ?: return
        swipeOpenKey = null
        swipeRows[k]?.visibility = View.INVISIBLE
        swipeViews[k]?.animate()?.translationX(0f)?.setDuration(160)?.start()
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
        line1.addView(text(app, c.onSurfaceVariant, Typo.label), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        line1.addView(text(relTime(g.lastTs, now), c.onSurfaceVariant, Typo.label))
        col.addView(line1)
        col.addView(text(g.title.ifEmpty { Str.s(R.string.sheet_021) }, c.onSurface, Typo.body, true)
            .apply { setPadding(0, dp(2), 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        if (g.latestText.isNotEmpty()) {
            col.addView(text(g.latestText, c.onSurfaceVariant, Typo.caption).apply {
                setPadding(0, dp(3), 0, 0); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
            })
        }
        head.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })

        if (g.count > 1) {
            head.addView(text("${g.count}", c.primary, Typo.label, true).apply {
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
        if (i == null) { toast(Str.s(R.string.sheet_022, app)); return }
        if (userId != 0) {
            val comp = i.component ?: return
            Thread {
                val r = com.eta.notifmgr.priv.Privilege.of(applicationContext)
                    .exec("am start --user $userId -n ${comp.packageName}/${comp.className}", 6000)
                if (!r.ok) runOnUiThread { toast(Str.s(R.string.sheet_023, app)) }
            }.start()
            finish()
            return
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { startActivity(i) } catch (t: Throwable) { toast(Str.s(R.string.sheet_024, app)) }
        finish()
    }

    private fun relTime(ts: Long, now: Long): String {
        val d = now - ts
        return when {
            d < 60_000L -> Str.s(R.string.sheet_025)
            d < 3_600_000L -> Str.s(R.string.sheet_026, d / 60_000)
            d < 86_400_000L && dayKey(ts) == dayKey(now) -> Str.s(R.string.sheet_027, d / 3_600_000)
            dayKey(ts) == dayKey(now - 86_400_000L) -> Str.s(R.string.sheet_028)
            d < 86_400_000L -> Str.s(R.string.sheet_029, d / 3_600_000)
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

/** 通知上「清除全部」动作按钮的接收器：不打开界面，直接把通知清掉 */
class NotiActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Capture.ACTION_CLEAR_ALL) {
            try {
                clearAllNow(context)
                Capture.update(context)
            } catch (_: Throwable) { }
        }
    }
}
