package com.eta.notifmgr

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView


/**
 * 自动换行的标签容器：子 View 一行放不下就换下一行，行内 / 行间间距由构造函数给（px）。
 * 应用卡片上一排标签（通知 / 渠道 / 屏蔽 / 延时 + 类型 + 状态）用它。
 */
class FlowLayout(ctx: Context, private val gapX: Int, private val gapY: Int) : ViewGroup(ctx) {
    init {
        // 子项一律贴边排，padding 由这里自己算（默认 clipToPadding 会把没算 padding 的子项裁掉一截）
        clipToPadding = false
    }

    override fun generateDefaultLayoutParams(): LayoutParams =
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val padL = paddingLeft; val padR = paddingRight
        val padT = paddingTop; val padB = paddingBottom
        // 可用宽度（一行的最大宽度）：未指定时给个足够大的数
        val avail = if (widthMode == MeasureSpec.UNSPECIFIED) 1 shl 20
                    else (widthSize - padL - padR).coerceAtLeast(0)
        var x = 0
        var y = 0
        var rowH = 0
        var maxW = 0
        for (i in 0 until childCount) {
            val ch = getChildAt(i)
            if (ch.visibility == GONE) continue
            ch.measure(MeasureSpec.makeMeasureSpec(avail, MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            val w = ch.measuredWidth
            val h = ch.measuredHeight
            if (x > 0 && x + w > avail) { x = 0; y += rowH + gapY; rowH = 0 }
            x += w + gapX
            if (x - gapX > maxW) maxW = x - gapX
            if (h > rowH) rowH = h
        }
        val contentW = maxW + padL + padR
        val contentH = y + rowH + padT + padB
        setMeasuredDimension(
            if (widthMode == MeasureSpec.UNSPECIFIED) contentW else resolveSize(contentW, widthMeasureSpec),
            resolveSize(contentH, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val padL = paddingLeft
        val padT = paddingTop
        val maxW = r - l - padL - paddingRight
        var x = 0
        var y = 0
        var rowH = 0
        for (i in 0 until childCount) {
            val ch = getChildAt(i)
            if (ch.visibility == GONE) continue
            val w = ch.measuredWidth
            val h = ch.measuredHeight
            if (x > 0 && x + w > maxW) { x = 0; y += rowH + gapY; rowH = 0 }
            val cl = padL + x
            val ct = padT + y
            ch.layout(cl, ct, cl + w, ct + h)
            x += w + gapX
            if (h > rowH) rowH = h
        }
    }
}

/** 顶栏用的圆形淡底图标按钮（首页右上角 ☰） */
fun Context.roundIconBtn(c: M3, res: Int, onClick: (View) -> Unit): View =
    roundIconBtn(c, res, contentDescription = null, onClick = onClick)

/** 顶栏图标按钮：视觉 40dp，触达区 48dp（无障碍最小建议值），带 contentDescription。
 *  透明背景、点击才有圆形涟漪 —— 不铺常显的圆底，融入顶栏（用户要求别抢眼）。 */
fun Context.roundIconBtn(c: M3, res: Int, contentDescription: String?,
                          tintColor: Int = c.primary, onClick: (View) -> Unit): View {
    val touch = 48
    val iv = ImageView(this)
    iv.setImageResource(res)
    iv.setColorFilter(tintColor, android.graphics.PorterDuff.Mode.SRC_IN)
    iv.scaleType = ImageView.ScaleType.FIT_CENTER
    iv.setPadding(dp(12), dp(12), dp(12), dp(12))
    iv.layoutParams = LinearLayout.LayoutParams(dp(touch), dp(touch)).apply { marginEnd = dp(0) }
    iv.background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.10f)),
        null, rounded(this, tint(c.onSurface, 0.12f), touch / 2))
    if (contentDescription != null) iv.contentDescription = contentDescription
    iv.setOnClickListener { onClick(it) }
    return iv
}

/** 长按图标 → 显示功能名小气泡；松手后延迟淡出（不抢焦点、不拦截点击） */
fun Context.attachIconTip(v: View, label: String, c: M3, tintColor: Int = c.primary) {
    if (label.isEmpty()) return
    // 长按只看名字，松手不要顺带触发点击动作
    v.setOnLongClickListener { true }
    var pop: PopupWindow? = null
    val show = Runnable {
        if (pop != null) return@Runnable
        val tv = text(label, tintColor, Typo.label, true).apply {
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = glassBg(c, 14)
        }
        val pw = PopupWindow(tv, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false)
        pw.isOutsideTouchable = false
        pw.setBackgroundDrawable(null)
        try {
            val spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            tv.measure(spec, spec)
            val x = (v.width - tv.measuredWidth) / 2
            pw.showAsDropDown(v, x, dp(2))
            pop = pw
        } catch (_: Throwable) { pop = null }
    }
    val hide = Runnable {
        val pw = pop ?: return@Runnable
        pop = null
        val content = pw.contentView
        content.animate().alpha(0f).setDuration(340).withEndAction {
            try { pw.dismiss() } catch (_: Throwable) { }
        }.start()
    }
    v.setOnTouchListener { _, ev ->
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> v.postDelayed(show, 360)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                v.removeCallbacks(show)
                v.postDelayed(hide, 100)
            }
            MotionEvent.ACTION_MOVE -> if (pop == null) {
                // 手指划走（滑动列表）就取消触发
                if (ev.x < -dp(8) || ev.y < -dp(8) || ev.x > v.width + dp(8) || ev.y > v.height + dp(8)) {
                    v.removeCallbacks(show)
                }
            }
        }
        false
    }
}

/** 顶栏用的小胶囊按钮（权限方式 / 快捷入口） */
fun Context.pill(label: String, c: M3, onClick: () -> Unit): TextView =
    this.text(label, c.primary, Typo.label, true).apply {
        setPadding(dp(10), dp(5), dp(11), dp(5))
        // 淡色描边胶囊：不再用实心 primaryContainer，避免在顶栏里太抢眼
        background = RippleDrawable(ColorStateList.valueOf(tint(c.primary, 0.12f)),
            rounded(this@pill, tint(c.primary, 0.08f), 14, tint(c.primary, 0.26f), 1), null)
        isClickable = true
        setOnClickListener { onClick() }
    }

/** 应用图标 ImageView（拿不到就退回系统默认图标） */
fun Context.appIcon(pm: android.content.pm.PackageManager, pkg: String, sizeDp: Int): View {
    val iv = ImageView(this)
    val d = try {
        pm.getApplicationIcon(pkg)
    } catch (t: Throwable) {
        try { getDrawable(android.R.drawable.sym_def_app_icon) } catch (t2: Throwable) { null }
    }
    if (d != null) iv.setImageDrawable(d)
    iv.layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    iv.scaleType = ImageView.ScaleType.FIT_CENTER
    return iv
}

/** M3 风格开关外观（仅展示，点击由外层卡片处理）；compact = 菜单里用的小号 */
fun Context.m3Switch(checked: Boolean, c: M3, compact: Boolean = false): View {
    val w = if (compact) 42 else 52
    val h = if (compact) 24 else 32
    val r = if (compact) 12 else 16
    val th = if (compact) 16 else 22
    val m = if (compact) 4 else 5
    val track = FrameLayout(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(w), dp(h))
        background = if (checked) rounded(this@m3Switch, c.primary, r)
        else rounded(this@m3Switch, c.surfaceVariant, r, c.outline, 2)
    }
    val thumb = View(this).apply {
        background = rounded(this@m3Switch, if (checked) c.onPrimary else c.outline, if (compact) 8 else 11)
        layoutParams = FrameLayout.LayoutParams(dp(th), dp(th)).apply {
            gravity = Gravity.CENTER_VERTICAL or (if (checked) Gravity.END else Gravity.START)
            marginStart = dp(m)
            marginEnd = dp(m)
        }
    }
    track.addView(thumb)
    return track
}

/**
 * Ui 组件层：FlowLayout / 图标按钮 / 胶囊 / 开关 / 按钮 / 卡片 / 顶栏 / 输入框。
 * 只组合 [Ui.kt] 的基础函数，不碰对话框与窗口（见 UiDialog.kt）。
 */

// ---------------- 按钮（M3 四种样式） ----------------

enum class Btn { FILLED, TONAL, OUTLINED, TEXT }

fun Context.button(label: String, style: Btn, c: M3, onClick: () -> Unit): TextView {
    val tv = TextView(this).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, Typo.bodySmall)
        setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        gravity = Gravity.CENTER
        isClickable = true
        minHeight = dp(40)
        setPadding(dp(24), dp(10), dp(24), dp(10))
    }
    when (style) {
        Btn.FILLED -> {
            tv.setTextColor(c.onPrimary)
            tv.background = RippleDrawable(ColorStateList.valueOf(tint(c.onPrimary, 0.12f)),
                rounded(this, c.primary, 20), null)
        }
        Btn.TONAL -> {
            tv.setTextColor(c.onSecondaryContainer)
            tv.background = RippleDrawable(ColorStateList.valueOf(tint(c.onSecondaryContainer, 0.12f)),
                rounded(this, c.secondaryContainer, 20), null)
        }
        Btn.OUTLINED -> {
            tv.setTextColor(c.primary)
            tv.background = RippleDrawable(ColorStateList.valueOf(tint(c.primary, 0.12f)),
                rounded(this, Color.TRANSPARENT, 20, c.outline, 1), null)
        }
        Btn.TEXT -> {
            tv.setTextColor(c.primary)
            tv.setPadding(dp(12), dp(10), dp(12), dp(10))
            tv.background = RippleDrawable(ColorStateList.valueOf(tint(c.primary, 0.12f)), null, null)
        }
    }
    tv.setOnClickListener { onClick() }
    return tv
}

// ---------------- 卡片 / 顶栏 / 输入框 / 对话框 ----------------

fun Context.card(c: M3, container: Int, radius: Int = 16, pad: Int = 16,
                 onClick: (() -> Unit)? = null, onLong: (() -> Unit)? = null): LinearLayout {
    val ll = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
        background = rounded(this@card, container, radius)
    }
    if (onClick != null) {
        val bg = ll.background
        ll.background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), bg, null)
        ll.isClickable = true
        ll.setOnClickListener { onClick() }
    }
    if (onLong != null) {
        ll.setOnLongClickListener { onLong(); true }
        ll.isLongClickable = true
    }
    return ll
}

/** 顶栏图标按钮（右上角那一排）：图标 + 无障碍描述 + 点击 */
class TopIcon(val res: Int, val desc: String, val onClick: (View) -> Unit)

/**
 * 通用顶栏：返回箭头（可选）+ 标题 + 图标按钮 / 小号文字按钮。
 * - titles 用 20f（子页面）；主页面传 titleSize = 26f 与底部导航的页面标题对齐
 * - icons 走 roundIconBtn（40dp 视觉 / 48dp 触达、透明底、点击涟漪），比纯文字按钮干净
 * - sub 是标题下的一行小字（如「共 109 条 · 仅存本机」），需要动态更新就自己拿到 TextView
 */
fun Context.topBar(
    c: M3,
    title: String,
    onBack: (() -> Unit)? = null,
    actions: List<Pair<String, () -> Unit>> = emptyList(),
    icons: List<TopIcon> = emptyList(),
    sub: String? = null,
    titleSize: Float = Typo.title
): LinearLayout {
    val wrap = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(c.surface)
    }
    val bar = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(if (onBack != null) 8 else 18), dp(10), dp(6), dp(if (sub != null) 0 else 6))
    }
    if (onBack != null) {
        bar.addView(this.text("←", c.onSurface, Typo.symbol).apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
            isClickable = true
            contentDescription = Str.s(R.string.uictl_001)
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { onBack() }
        })
    }
    bar.addView(this.text(title, c.onSurface, titleSize, true).apply {
        setPadding(if (onBack != null) dp(6) else 0, 0, 0, 0)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    icons.forEach { ic ->
        val v = roundIconBtn(c, ic.res, ic.desc) { ic.onClick(it) }
        attachIconTip(v, ic.desc, c)
        bar.addView(v)
    }
    actions.forEach { (label, act) ->
        if (label == "⟳") {
            val v = roundIconBtn(c, R.drawable.ic_menu_refresh, Str.s(R.string.uictl_002)) { act() }
            attachIconTip(v, Str.s(R.string.uictl_003), c)
            bar.addView(v)
        } else {
            bar.addView(this.text(label, c.primary, Typo.bodySmall, true).apply {
                setPadding(dp(14), dp(8), dp(14), dp(8))
                isClickable = true
                background = RippleDrawable(ColorStateList.valueOf(tint(c.primary, 0.10f)), null, null)
                setOnClickListener { act() }
            })
        }
    }
    wrap.addView(bar, lp())
    if (sub != null) {
        wrap.addView(this.text(sub, c.onSurfaceVariant, Typo.label).apply {
            setPadding(dp(if (onBack != null) 8 else 18) + dp(0), 0, dp(18), dp(8))
        }, lp())
    }
    return wrap
}

fun Context.m3Input(hint: String, c: M3, clearable: Boolean = false): EditText {
    val et = EditText(this)
    et.hint = hint
    et.setTextColor(c.onSurface)
    et.setHintTextColor(c.onSurfaceVariant)
    et.textSize = Typo.body
    et.setSingleLine(true)
    et.setPadding(dp(16), dp(12), dp(16), dp(12))
    et.background = rounded(this, Color.TRANSPARENT, 12, c.outline, 1)
    if (clearable) et.attachClearButton(c)
    return et
}

/**
 * 搜索框右侧的「全部清除」×（用 compound drawable 画在框内，不改布局结构）：
 * 有文字才显示，点一下清空（清空会走 EditText 自己的 TextWatcher，调用方不用再接回调）。
 * 触达区比图标本身往左放宽 8dp，省得点不准。
 */
@Suppress("ClickableViewAccessibility")
fun EditText.attachClearButton(c: M3, tintColor: Int = c.onSurfaceVariant) {
    val et = this
    et.setCompoundDrawablePadding(context.dp(6))
    et.setCompoundDrawableTintList(ColorStateList.valueOf(tintColor))
    fun syncIcon() {
        val show = et.text?.isNotEmpty() == true
        et.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, if (show) R.drawable.ic_close else 0, 0)
    }
    et.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
        override fun afterTextChanged(s: android.text.Editable?) = syncIcon()
    })
    syncIcon()
    et.setOnTouchListener { v, e ->
        val d = (v as EditText).compoundDrawablesRelative[2]
        if (d == null || v.width == 0) return@setOnTouchListener false
        val hit = e.x >= v.width - v.paddingRight - d.bounds.width() - context.dp(8)
        if (!hit) return@setOnTouchListener false
        when (e.action) {
            MotionEvent.ACTION_DOWN -> true
            MotionEvent.ACTION_UP -> { v.setText(""); true }
            else -> false
        }
    }
}
