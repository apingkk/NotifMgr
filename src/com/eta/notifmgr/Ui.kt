package com.eta.notifmgr

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView

// ---------------- 尺寸 & 颜色小工具 ----------------

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun tint(color: Int, alpha: Float): Int =
    Color.argb((255 * alpha).toInt(), Color.red(color), Color.green(color), Color.blue(color))

fun blend(a: Int, b: Int, f: Float): Int {
    val inv = 1f - f
    return Color.argb(
        255,
        (Color.red(a) * inv + Color.red(b) * f).toInt(),
        (Color.green(a) * inv + Color.green(b) * f).toInt(),
        (Color.blue(a) * inv + Color.blue(b) * f).toInt()
    )
}

fun lp(w: Int = ViewGroup.LayoutParams.MATCH_PARENT,
       h: Int = ViewGroup.LayoutParams.WRAP_CONTENT,
       weight: Float = 0f): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(w, h).apply { this.weight = weight }

fun rounded(ctx: Context, color: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        cornerRadius = ctx.dp(radiusDp).toFloat()
        setColor(color)
        if (strokeDp > 0) setStroke(ctx.dp(strokeDp), strokeColor)
    }

// ---------------- 文本 & 标签 ----------------

fun Context.text(label: String, color: Int, sizeSp: Float, medium: Boolean = false): TextView =
    TextView(this).apply {
        text = label
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        if (medium) setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
    }

/** 状态标签（M3 里类似 assist chip 的小胶囊） */
fun Context.chip(label: String, bg: Int, fg: Int): TextView =
    this.text(label, fg, 11f, true).apply {
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = rounded(this@chip, bg, 8)
    }

// 类型标签配色（参照系统「应用/通知」列表里的绿/蓝/紫小标签）
val TAG_GREEN = 0xFF2E7D32.toInt()
val TAG_BLUE = 0xFF1565C0.toInt()
val TAG_PURPLE = 0xFF6750A4.toInt()
val TAG_GRAY = 0xFF6E6E6E.toInt()
val TAG_AMBER = 0xFFB26A00.toInt()

/**
 * 液态玻璃底（View 版）：
 * - 底色：上下渐变半透明（上亮下暗）
 * - 高光：**对角方向**的亮边（左上 + 右下亮，中间透明），用「宽软 + 窄硬」两层描边模拟
 *   弧面内阴影高光，比一圈均匀的 1px 实线更像玻璃（思路参考 liKeYun-Liquid-Glass-UI 的
 *   「对角双向内阴影高光」）。
 * 注意：View 这边只能做「半透明 + 高光」的假玻璃；真背景模糊靠窗口级 blur（见 applyWindowBlur，API 31+ 弹窗才能用）。
 */
class GlassDrawable(
    private val radius: Float,
    private val topColor: Int,
    private val bottomColor: Int,
    private val rim: Int,
    private val rimW: Float
) : Drawable() {
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private val work = RectF()
    private var grad: LinearGradient? = null
    /** 整体透明度：同时作用于底色和对角高光描边（只设 Paint.alpha 会漏掉高光） */
    private var overallAlpha = 255

    override fun onBoundsChange(bounds: Rect) {
        rect.set(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat())
        basePaint.shader = LinearGradient(
            0f, rect.top, 0f, rect.bottom,
            topColor, bottomColor, Shader.TileMode.CLAMP
        )
        // 对角线：左上亮 → 中间透明 → 右下亮
        grad = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(rim, rim and 0x00FFFFFF, rim and 0x00FFFFFF, rim),
            floatArrayOf(0f, 0.38f, 0.62f, 1f),
            Shader.TileMode.CLAMP
        )
        rimPaint.shader = grad
    }

    override fun draw(canvas: Canvas) {
        if (rect.isEmpty) return
        canvas.drawRoundRect(rect, radius, radius, basePaint)
        // 宽软层（30% 强度）+ 窄硬层，叠出柔和的弧面反光
        strokePass(canvas, rimW * 3.2f, radius - rimW * 1.6f, 78)
        strokePass(canvas, rimW, radius - rimW / 2f, 255)
    }

    private fun strokePass(canvas: Canvas, w: Float, r: Float, a: Int) {
        val h = w / 2f
        work.set(rect.left + h, rect.top + h, rect.right - h, rect.bottom - h)
        rimPaint.strokeWidth = w
        rimPaint.alpha = a * overallAlpha / 255
        canvas.drawRoundRect(work, r.coerceAtLeast(0f), r.coerceAtLeast(0f), rimPaint)
    }

    override fun setAlpha(alpha: Int) {
        overallAlpha = alpha.coerceIn(0, 255)
        basePaint.alpha = overallAlpha
        rimPaint.alpha = overallAlpha
    }

    override fun getAlpha(): Int = overallAlpha

    override fun setColorFilter(cf: android.graphics.ColorFilter?) {
        basePaint.colorFilter = cf
        rimPaint.colorFilter = cf
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}

fun Context.glassBg(c: M3, radiusDp: Int): Drawable {
    val base = c.surfaceContainerHigh
    val top = blend(base, Color.WHITE, if (c.isDark) 0.12f else 0.45f)
    return GlassDrawable(
        radius = dp(radiusDp).toFloat(),
        topColor = tint(top, if (c.isDark) 0.93f else 0.95f),
        bottomColor = tint(base, if (c.isDark) 0.87f else 0.90f),
        rim = tint(Color.WHITE, if (c.isDark) 0.17f else 0.62f),
        rimW = dp(1).toFloat()
    )
}

/** 让弹窗/菜单的窗口背景做系统级模糊（Android 12+ 且系统开启跨界模糊时才生效） */
fun Context.applyWindowBlur(w: android.view.Window?, radiusDp: Int = 28) {
    if (w == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    try {
        if (!w.windowManager.isCrossWindowBlurEnabled) return
        // 注意：方法在 WindowManager.LayoutParams 上，不在 Window 上
        val lp = w.attributes
        lp.blurBehindRadius = dp(radiusDp)
        w.attributes = lp
    } catch (_: Throwable) { }
}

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

/** 淡色块标签：底 7~14% 同色 + 描边 + 同色系字（浅色下把字往 onSurface 压一点，别太扎眼） */
fun Context.tag(label: String, base: Int, dark: Boolean): TextView {
    val fg = if (dark) blend(base, Color.WHITE, 0.55f) else blend(base, 0xFF1D1B20.toInt(), 0.28f)
    val bg = if (dark) tint(base, 0.14f) else tint(base, 0.07f)
    return this.text(label, fg, 11f, true).apply {
        setPadding(dp(9), dp(4), dp(9), dp(4))
        background = rounded(this@tag, bg, 8, tint(fg, if (dark) 0.28f else 0.22f), 1)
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
        val tv = text(label, tintColor, 12.5f, true).apply {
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
    this.text(label, c.primary, 12f, true).apply {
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

// ---------------- 按钮（M3 四种样式） ----------------

enum class Btn { FILLED, TONAL, OUTLINED, TEXT }

fun Context.button(label: String, style: Btn, c: M3, onClick: () -> Unit): TextView {
    val tv = TextView(this).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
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
    titleSize: Float = 20f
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
        bar.addView(this.text("←", c.onSurface, 22f).apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
            isClickable = true
            contentDescription = "返回"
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
            val v = roundIconBtn(c, R.drawable.ic_menu_refresh, "刷新") { act() }
            attachIconTip(v, "刷新", c)
            bar.addView(v)
        } else {
            bar.addView(this.text(label, c.primary, 14.5f, true).apply {
                setPadding(dp(14), dp(8), dp(14), dp(8))
                isClickable = true
                background = RippleDrawable(ColorStateList.valueOf(tint(c.primary, 0.10f)), null, null)
                setOnClickListener { act() }
            })
        }
    }
    wrap.addView(bar, lp())
    if (sub != null) {
        wrap.addView(this.text(sub, c.onSurfaceVariant, 12.5f).apply {
            setPadding(dp(if (onBack != null) 8 else 18) + dp(0), 0, dp(18), dp(8))
        }, lp())
    }
    return wrap
}

fun Context.m3Input(hint: String, c: M3): EditText {
    val et = EditText(this)
    et.hint = hint
    et.setTextColor(c.onSurface)
    et.setHintTextColor(c.onSurfaceVariant)
    et.textSize = 15f
    et.setSingleLine(true)
    et.setPadding(dp(16), dp(12), dp(16), dp(12))
    et.background = rounded(this, Color.TRANSPARENT, 12, c.outline, 1)
    return et
}

fun Context.dialogWindow(d: Dialog) {
    d.window?.let { w ->
        w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        w.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        w.setGravity(Gravity.CENTER)
        w.setDimAmount(0.20f)
        applyWindowBlur(w, 30)
    }
    d.show()
}

fun Context.optionsDialog(title: String, options: List<String>, c: M3, desc: String = "", onPick: (Int) -> Unit) {
    val d = Dialog(this)
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(24), dp(24), dp(12))
        background = glassBg(c, 28)
    }
    root.addView(this.text(title, c.onSurface, 20f, true).apply { setPadding(dp(4), 0, dp(4), dp(8)) })
    if (desc.isNotEmpty()) {
        root.addView(this.text(desc, c.onSurfaceVariant, 12f).apply {
            setLineSpacing(0f, 1.15f)
            setPadding(dp(4), 0, dp(4), dp(4))
        })
    }
    options.forEachIndexed { i, opt ->
        val row = this.text(opt, c.onSurface, 16f).apply {
            setPadding(dp(4), dp(16), dp(4), dp(16))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { d.dismiss(); onPick(i) }
        }
        root.addView(row, lp())
    }
    val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
    btnRow.addView(button("取消", Btn.TEXT, c) { d.dismiss() })
    root.addView(btnRow, lp())
    d.setContentView(root)
    dialogWindow(d)
}

/** 确认对话框：标题 + 多行说明 + 取消 / 确认 */
fun Context.confirmDialog(title: String, message: String, okLabel: String, c: M3, onOk: () -> Unit) {
    val d = Dialog(this)
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(24), dp(24), dp(12))
        background = glassBg(c, 28)
    }
    root.addView(this.text(title, c.onSurface, 20f, true))
    root.addView(this.text(message, c.onSurfaceVariant, 14f).apply {
        setLineSpacing(0f, 1.2f)
        setPadding(0, dp(12), 0, 0)
    })
    val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
    btnRow.addView(button("取消", Btn.TEXT, c) { d.dismiss() })
    btnRow.addView(button(okLabel, Btn.TEXT, c) { d.dismiss(); onOk() })
    root.addView(btnRow, lp().apply { topMargin = dp(12) })
    d.setContentView(root)
    dialogWindow(d)
}

fun Context.inputDialog(title: String, hint: String, c: M3, onOk: (String) -> Unit) {
    val d = Dialog(this)
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(24), dp(24), dp(12))
        background = glassBg(c, 28)
    }
    root.addView(this.text(title, c.onSurface, 20f, true))
    val et = m3Input(hint, c)
    root.addView(et, lp().apply { topMargin = dp(16) })
    val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
    btnRow.addView(button("取消", Btn.TEXT, c) { d.dismiss() })
    btnRow.addView(button("确定", Btn.TEXT, c) {
        val v = et.text.toString().trim()
        d.dismiss()
        if (v.isNotEmpty()) onOk(v)
    })
    root.addView(btnRow, lp().apply { topMargin = dp(8) })
    d.setContentView(root)
    dialogWindow(d)
}

/** 顶栏弹出菜单的一项：图标 + 文字 + 可选勾选态 / 开关；group 非空时在它前面画一个分组小标题 */
data class MenuEntry(
    val icon: Int,
    val label: String,
    val checked: Boolean = false,
    val group: String? = null,
    /** 非 null = 开关项：右侧显示 m3Switch，点击不关闭菜单、就地切换 */
    val switch: Boolean? = null,
    val onClick: () -> Unit
)

/**
 * 右上角悬浮菜单：圆角毛玻璃卡片、每项图标 + 文字，宽度按最长文字自适应并右侧贴边，
 * 纵向跟随 anchor（按下的按钮）下方弹出；底部放不下时上移，不会跑出屏幕。
 * 背景轻微 dim（0.10），点外面或返回键即关闭。
 */
fun Activity.menuPopup(anchor: View, c: M3, entries: List<MenuEntry>, top: View? = null) {
    val d = Dialog(this)
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(6), dp(6), dp(6), dp(6))
        background = glassBg(c, 22)
        elevation = dp(8).toFloat()
    }
    if (top != null) box.addView(top)
    // 行内统一尺寸（紧凑版，比 v1.5.8 整体小一圈）
    val rowV = dp(9)
    val rowH = dp(13)
    val iconD = dp(18)
    val labelSp = 14.5f
    var lastGroup: String? = null
    entries.forEachIndexed { i, e ->
        val g = e.group
        if (g != null && g != lastGroup) {
            // 分组小标题（10sp onSurfaceVariant），不参与点击
            box.addView(this.text(g, c.onSurfaceVariant, 10f, true).apply {
                setPadding(dp(13), dp(7), dp(13), dp(2))
            })
            lastGroup = g
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(rowH, rowV, rowH, rowV)
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
        }
        val active = e.switch == true || e.checked
        row.addView(ImageView(this).apply {
            setImageResource(e.icon)
            setColorFilter(if (active) c.primary else c.onSurfaceVariant)
            layoutParams = LinearLayout.LayoutParams(iconD, iconD)
        })
        row.addView(this.text(e.label, if (active) c.primary else c.onSurface, labelSp),
            lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(11) })
        if (e.switch != null) {
            // 开关项：右侧小号 M3 开关，点整行就地切换，不关闭菜单
            var st: Boolean = e.switch
            val sw = m3Switch(st, c, compact = true) as FrameLayout
            fun paint(on: Boolean) {
                sw.background = if (on) rounded(this@menuPopup, c.primary, 12)
                                else rounded(this@menuPopup, c.surfaceVariant, 12, c.outline, 2)
                sw.getChildAt(0)?.let { th ->
                    th.background = rounded(this@menuPopup, if (on) c.onPrimary else c.outline, 8)
                    th.layoutParams = FrameLayout.LayoutParams(dp(16), dp(16)).apply {
                        gravity = Gravity.CENTER_VERTICAL or (if (on) Gravity.END else Gravity.START)
                        marginStart = dp(4); marginEnd = dp(4)
                    }
                }
                (row.getChildAt(1) as? android.widget.TextView)?.setTextColor(if (on) c.primary else c.onSurface)
                (row.getChildAt(0) as? ImageView)?.setColorFilter(if (on) c.primary else c.onSurfaceVariant)
            }
            row.addView(sw, LinearLayout.LayoutParams(dp(42), dp(24)).apply { marginStart = dp(10) })
            row.setOnClickListener {
                st = !st
                e.onClick()
                paint(st)
            }
        } else {
            if (e.checked) {
                row.addView(this.text("✓", c.primary, 14f, true).apply { setPadding(dp(8), 0, 0, 0) })
            }
            row.setOnClickListener { d.dismiss(); e.onClick() }
        }
        box.addView(row)
    }
    d.setContentView(box)
    d.window?.let { w ->
        w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val dm = resources.displayMetrics
        // 宽度：按最长一项的文字实测（图标 + 间距 + 右侧勾选/开关），右侧贴边
        var textW = 0
        entries.forEach { e ->
            val tv = this.text(e.label, c.onSurface, labelSp)
            tv.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            if (tv.measuredWidth > textW) textW = tv.measuredWidth
        }
        val sideExtra = entries.maxOf { e ->
            when {
                e.switch != null -> dp(42 + 10)
                e.checked -> dp(24)
                else -> 0
            }
        }
        val fixed = dp(6 + 6 + 13 + 13 + 18 + 11)
        val width = (fixed + textW + sideExtra + dp(4)).coerceAtMost((dm.widthPixels * 0.76f).toInt())
        // 量一下卡片实际高度：超过屏幕 66% 就套 ScrollView 可滚动；底部放不下就往上收
        box.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val screenH = dm.heightPixels
        val maxH = (screenH * 0.66f).toInt()
        val fullH = box.measuredHeight
        val h = if (fullH > maxH) maxH else fullH
        if (fullH > maxH) {
            // box 先被 d.setContentView(box) 挂到 Dialog 上了，塞进 ScrollView 前要先摘下来
            (box.parent as? ViewGroup)?.removeView(box)
            box.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            val sv = ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                addView(box)
            }
            d.setContentView(sv)
        }
        w.setLayout(width, if (fullH > maxH) maxH else ViewGroup.LayoutParams.WRAP_CONTENT)
        w.setGravity(Gravity.TOP or Gravity.END)
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        var y = loc[1] + anchor.height + dp(4)
        if (y + h > screenH - dp(16)) y = (screenH - h - dp(16)).coerceAtLeast(dp(8))
        val attrs = w.attributes
        attrs.x = dp(8)
        attrs.y = y
        w.attributes = attrs
        w.setDimAmount(0.10f)
        applyWindowBlur(w, 22)
    }
    d.show()
}

/** 小号随手菜单的一项（不带图标，勾选态用 ✓ 表示） */
data class SmallEntry(val label: String, val checked: Boolean = false, val onClick: () -> Unit)

/**
 * 贴着手指点击位置弹出的小号菜单（权限方式切换用）。
 * 宽度固定窄一些、行距更紧凑；超出屏幕会自动往左 / 往上挪。
 */
fun Activity.smallMenuAt(px: Float, py: Float, c: M3, header: String, entries: List<SmallEntry>) {
    val d = Dialog(this)
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(6), dp(6), dp(6), dp(6))
        background = glassBg(c, 20)
        elevation = dp(8).toFloat()
    }
    if (header.isNotEmpty()) {
        box.addView(this.text(header, c.onSurfaceVariant, 11f, true).apply {
            setPadding(dp(14), dp(8), dp(14), dp(2))
        })
    }
    entries.forEach { e ->
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(11), dp(12), dp(11))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { d.dismiss(); e.onClick() }
        }
        row.addView(this.text(e.label, if (e.checked) c.primary else c.onSurface, 15f, e.checked),
            lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (e.checked) row.addView(this.text("✓", c.primary, 14f, true).apply { setPadding(dp(8), 0, 0, 0) })
        box.addView(row)
    }
    d.setContentView(box)
    d.window?.let { w ->
        w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val dm = resources.displayMetrics
        val width = dp(180)
        w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        w.setGravity(Gravity.TOP or Gravity.START)
        val estH = dp(6 + 6 + entries.size * 44 + if (header.isNotEmpty()) 26 else 0)
        val attrs = w.attributes
        attrs.x = px.toInt().coerceIn(dp(8), maxOf(dp(8), dm.widthPixels - width - dp(8)))
        var y = (py + dp(6)).toInt()
        if (y + estH > dm.heightPixels - dp(90)) y = (py.toInt() - estH - dp(6)).coerceAtLeast(dp(40))
        attrs.y = y
        w.attributes = attrs
        w.setDimAmount(0.08f)
        applyWindowBlur(w, 20)
    }
    d.show()
}

// ---------------- 窗口（状态栏图标深色模式 + 背景） ----------------

fun Activity.m3Window(c: M3) {
    window.setBackgroundDrawable(ColorDrawable(c.surface))
    val light = !c.isDark
    // 必须在 setContentView 之后调用：DecorView 还没创建时 insetsController 为 null
    try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.setSystemBarsAppearance(
                if (light) WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS else 0,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
            )
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = if (light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR else 0
        }
    } catch (_: Throwable) { }
}
