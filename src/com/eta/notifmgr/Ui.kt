package com.eta.notifmgr

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView


/**
 * Ui 基础层：尺寸 / 颜色位运算 / 圆角 / 文本 / 类型标签 / 液态玻璃 [GlassDrawable]。
 * 只依赖 M3 色板与 Tags，不依赖任何页面；上面的「组件」在 UiControls.kt，「弹窗菜单」在 UiDialog.kt。
 */

// ---------------- 尺寸 & 颜色小工具 ----------------

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

/** 纯位运算（不碰 android.graphics.Color）：M3 的玻璃 token 和单测都要用 */
fun tint(color: Int, alpha: Float): Int {
    val a = (255 * alpha).toInt().coerceIn(0, 255)
    return (a shl 24) or (color and 0x00FFFFFF)
}

fun blend(a: Int, b: Int, f: Float): Int {
    val inv = 1f - f
    fun mix(sh: Int): Int {
        val ca = (a shr sh) and 0xFF
        val cb = (b shr sh) and 0xFF
        return (ca * inv + cb * f).toInt().coerceIn(0, 255)
    }
    return (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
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

/**
 * 无边框圆角填充 + 按压整块加深：normal = fill，pressed = pressedFill。
 * pressedFill 用 `blend(fill, onSurface, 0.10)` —— 浅色模式向深色混（变暗），深色模式向浅色混（变亮），两边都是「加深」。
 */
fun Context.pressFill(fill: Int, pressedFill: Int, radiusDp: Int): Drawable =
    StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), rounded(this@pressFill, pressedFill, radiusDp))
        addState(intArrayOf(), rounded(this@pressFill, fill, radiusDp))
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
    this.text(label, fg, Typo.micro, true).apply {
        setPadding(dp(10), dp(4), dp(10), dp(4))
        background = rounded(this@chip, bg, 8)
    }

// 类型标签配色已收口到 Tags（见 Tags.kt）：页面里不要直接写 0xFF… 语义色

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

fun Context.glassBg(c: M3, radiusDp: Int): Drawable = GlassDrawable(
    radius = dp(radiusDp).toFloat(),
    topColor = c.glassTop,
    bottomColor = c.glassBottom,
    rim = c.glassRim,
    rimW = dp(1).toFloat()
)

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
    val fg = Tags.fg(base, dark)
    val bg = Tags.bg(base, dark)
    return this.text(label, fg, Typo.micro, true).apply {
        setPadding(dp(9), dp(4), dp(9), dp(4))
        background = rounded(this@tag, bg, 8, tint(fg, if (dark) 0.28f else 0.22f), 1)
    }
}
