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
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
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
        rimPaint.alpha = a
        canvas.drawRoundRect(work, r.coerceAtLeast(0f), r.coerceAtLeast(0f), rimPaint)
    }

    override fun setAlpha(alpha: Int) {
        basePaint.alpha = alpha
        rimPaint.alpha = alpha
    }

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
fun Context.roundIconBtn(c: M3, res: Int, contentDescription: String?, onClick: (View) -> Unit): View {
    val touch = 48
    val iv = ImageView(this)
    iv.setImageResource(res)
    iv.setColorFilter(c.onSurfaceVariant, android.graphics.PorterDuff.Mode.SRC_IN)
    iv.scaleType = ImageView.ScaleType.FIT_CENTER
    iv.setPadding(dp(12), dp(12), dp(12), dp(12))
    iv.layoutParams = LinearLayout.LayoutParams(dp(touch), dp(touch)).apply { marginEnd = dp(0) }
    iv.background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.10f)),
        null, rounded(this, tint(c.onSurface, 0.12f), touch / 2))
    if (contentDescription != null) iv.contentDescription = contentDescription
    iv.setOnClickListener { onClick(it) }
    return iv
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

/** M3 风格开关外观（仅展示，点击由外层卡片处理） */
fun Context.m3Switch(checked: Boolean, c: M3): View {
    val track = FrameLayout(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(52), dp(32))
        background = if (checked) rounded(this@m3Switch, c.primary, 16)
        else rounded(this@m3Switch, c.surfaceVariant, 16, c.outline, 2)
    }
    val thumb = View(this).apply {
        background = rounded(this@m3Switch, if (checked) c.onPrimary else c.outline, 11)
        layoutParams = FrameLayout.LayoutParams(dp(22), dp(22)).apply {
            gravity = Gravity.CENTER_VERTICAL or (if (checked) Gravity.END else Gravity.START)
            marginStart = dp(5)
            marginEnd = dp(5)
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
class TopIcon(val res: Int, val desc: String, val onClick: () -> Unit)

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
        bar.addView(roundIconBtn(c, ic.res, ic.desc) { ic.onClick() })
    }
    actions.forEach { (label, act) ->
        if (label == "⟳") {
            bar.addView(roundIconBtn(c, R.drawable.ic_menu_refresh, "刷新") { act() })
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

/** 顶栏弹出菜单的一项：图标 + 文字 + 可选勾选态；group 非空时在它前面画一个分组小标题（如「快捷操作」） */
data class MenuEntry(
    val icon: Int,
    val label: String,
    val checked: Boolean = false,
    val group: String? = null,
    val onClick: () -> Unit
)

/**
 * 仿系统 PopupMenu 的右上角悬浮菜单：圆角大卡片、每项图标 + 文字、贴着 anchor 下方右侧弹出。
 * 背景有轻微 dim（0.10），点外面或返回键即关闭。
 */
fun Activity.menuPopup(anchor: View, c: M3, entries: List<MenuEntry>) {
    val d = Dialog(this)
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(8), dp(8), dp(8))
        background = glassBg(c, 24)
        elevation = dp(8).toFloat()
    }
    var lastGroup: String? = null
    entries.forEachIndexed { i, e ->
        val g = e.group
        if (g != null && g != lastGroup) {
            // 分组小标题（11sp onSurfaceVariant），不参与点击
            box.addView(this.text(g, c.onSurfaceVariant, 11f, true).apply {
                setPadding(dp(16), dp(10), dp(16), dp(4))
            })
            lastGroup = g
        }
        if (i > 0 && g == null && entries[i - 1].group == null &&
            entries[i - 1].checked != e.checked && e.checked) {
            // 在「开关类」项前画一条细分隔线（对应系统菜单里开关组的分组样式）
            box.addView(View(this).apply {
                setBackgroundColor(tint(c.outlineVariant, 0.6f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    marginStart = dp(20)
                    marginEnd = dp(20)
                    topMargin = dp(4)
                    bottomMargin = dp(4)
                }
            })
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { d.dismiss(); e.onClick() }
        }
        row.addView(ImageView(this).apply {
            setImageResource(e.icon)
            setColorFilter(if (e.checked) c.primary else c.onSurfaceVariant)
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
        })
        row.addView(this.text(e.label, if (e.checked) c.primary else c.onSurface, 16f),
            lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(14) })
        if (e.checked) {
            row.addView(this.text("✓", c.primary, 16f, true).apply { setPadding(dp(10), 0, 0, 0) })
        }
        box.addView(row)
    }
    d.setContentView(box)
    d.window?.let { w ->
        w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        val dm = resources.displayMetrics
        // 宽度按最长那一项的文字长度自适应（不撑满到 66% 屏宽）
        val maxW = (dm.widthPixels * 0.66f).toInt()
        var textW = 0
        entries.forEach { e ->
            val tv = this.text(e.label, c.onSurface, 16f)
            tv.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            if (tv.measuredWidth > textW) textW = tv.measuredWidth
        }
        val hasCheck = entries.any { it.checked }
        val width = (dp(8 + 8 + 16 + 16 + 22 + 14) + textW +
            (if (hasCheck) dp(30) else 0) + dp(10)).coerceIn(dp(168), maxW)
        w.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
        w.setGravity(Gravity.TOP or Gravity.END)
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val attrs = w.attributes
        attrs.x = dp(8)
        attrs.y = loc[1] + anchor.height + dp(4)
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
