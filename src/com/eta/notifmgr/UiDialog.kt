package com.eta.notifmgr

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView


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
    root.addView(this.text(title, c.onSurface, Typo.title, true).apply { setPadding(dp(4), 0, dp(4), dp(8)) })
    if (desc.isNotEmpty()) {
        root.addView(this.text(desc, c.onSurfaceVariant, Typo.label).apply {
            setLineSpacing(0f, 1.15f)
            setPadding(dp(4), 0, dp(4), dp(4))
        })
    }
    options.forEachIndexed { i, opt ->
        val row = this.text(opt, c.onSurface, Typo.bodyLarge).apply {
            setPadding(dp(4), dp(16), dp(4), dp(16))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { d.dismiss(); onPick(i) }
        }
        root.addView(row, lp())
    }
    val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
    btnRow.addView(button(Str.s(R.string.uidlg_001), Btn.TEXT, c) { d.dismiss() })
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
    root.addView(this.text(title, c.onSurface, Typo.title, true))
    root.addView(this.text(message, c.onSurfaceVariant, Typo.bodySmall).apply {
        setLineSpacing(0f, 1.2f)
        setPadding(0, dp(12), 0, 0)
    })
    val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
    btnRow.addView(button(Str.s(R.string.uidlg_002), Btn.TEXT, c) { d.dismiss() })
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
    root.addView(this.text(title, c.onSurface, Typo.title, true))
    val et = m3Input(hint, c)
    root.addView(et, lp().apply { topMargin = dp(16) })
    val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
    btnRow.addView(button(Str.s(R.string.uidlg_003), Btn.TEXT, c) { d.dismiss() })
    btnRow.addView(button(Str.s(R.string.uidlg_004), Btn.TEXT, c) {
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
    val labelSp = Typo.bodySmall
    var lastGroup: String? = null
    entries.forEachIndexed { i, e ->
        val g = e.group
        if (g != null && g != lastGroup) {
            // 分组小标题（10sp onSurfaceVariant），不参与点击
            box.addView(this.text(g, c.onSurfaceVariant, Typo.micro, true).apply {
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
                row.addView(this.text("✓", c.primary, Typo.bodySmall, true).apply { setPadding(dp(8), 0, 0, 0) })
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
        box.addView(this.text(header, c.onSurfaceVariant, Typo.micro, true).apply {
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
        row.addView(this.text(e.label, if (e.checked) c.primary else c.onSurface, Typo.body, e.checked),
            lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (e.checked) row.addView(this.text("✓", c.primary, Typo.bodySmall, true).apply { setPadding(dp(8), 0, 0, 0) })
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

/**
 * Ui 弹窗层：dialogWindow / 三种对话框 / 右上角菜单与小菜单 / m3Window（状态栏图标深浅 + 窗口底色）。
 */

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
