package com.eta.notifmgr

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** 底部导航的三个一级页面（整条式，参考 KernelSU 的底部导航） */
enum class Tab(val key: String, val label: String, val icon: Int, val cls: Class<out Activity>) {
    NOTI("noti", "通知", R.drawable.ic_menu_bell, MainActivity::class.java),
    RUN("run", "运行", R.drawable.ic_menu_run, RunningActivity::class.java),
    SET("set", "设置", R.drawable.ic_menu_tune, SettingsActivity::class.java)
}

@Suppress("DEPRECATION")
fun Activity.switchTab(to: Tab) {
    if (to.cls.isInstance(this)) return
    startActivity(Intent(this, to.cls).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
    overridePendingTransition(0, 0)
    finish()
}

/**
 * 底部导航栏（KernelSU 那味）：整条圆角容器 + 三等分，每项 图标 + 文字，
 * 选中项是一块圆角高亮（铺满该格），带轻微投影。
 */
fun Context.bottomNav(c: M3, current: Tab, onPick: (Tab) -> Unit): View {
    val wrap = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(4), dp(12), dp(8))
    }
    val bar = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), dp(6), dp(6), dp(6))
        background = rounded(this@bottomNav, c.surfaceContainerHigh, 30, tint(c.outlineVariant, 0.45f), 1)
        elevation = dp(6).toFloat()
        clipToOutline = false
    }
    Tab.values().forEach { t ->
        val sel = t == current
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(8), dp(4), dp(8))
            isClickable = true
            val bg = if (sel) rounded(this@bottomNav, c.surfaceContainerLowest, 24) else null
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), bg, null)
            setOnClickListener { onPick(t) }
        }
        val iv = ImageView(this)
        iv.setImageResource(t.icon)
        iv.setColorFilter(if (sel) c.primary else c.onSurfaceVariant, android.graphics.PorterDuff.Mode.SRC_IN)
        item.addView(iv, LinearLayout.LayoutParams(dp(22), dp(22)))
        // 竖排里 addView 默认宽 MATCH_PARENT，文字要显式 WRAP_CONTENT
        val label = text(t.label, if (sel) c.primary else c.onSurfaceVariant, 11f, sel)
            .apply { setPadding(0, dp(3), 0, 0); gravity = Gravity.CENTER_HORIZONTAL }
        item.addView(label, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // 每项等宽（weight=1）撑满整条
        bar.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
    wrap.addView(bar, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    return wrap
}

/**
 * 内容区上滑（往下翻）时把导航栏淡出藏起来，**同时隐藏状态栏（沉浸）**；
 * 往下拉（往回滚）或回到顶部时再露出来、恢复状态栏。
 * 用法：列表 ScrollView 的 onScrollChange 里调 onScroll(y, oldY)。
 */
class NavHider(private val nav: View, private val activity: Activity? = null) {
    private var hidden = false

    fun onScroll(y: Int, oldY: Int) {
        if (y <= dpOf(6)) { show(); return }
        val dy = y - oldY
        if (dy > dpOf(8) && !hidden) hide()
        else if (dy < -dpOf(8) && hidden) show()
    }

    private fun dpOf(v: Int): Int = (v * nav.resources.displayMetrics.density + 0.5f).toInt()

    fun hide() {
        if (hidden) return
        hidden = true
        nav.animate().cancel()
        nav.animate().translationY((nav.height + dpOf(10)).toFloat()).alpha(0f).setDuration(180).start()
        setStatusBar(hide = true)
    }

    fun show() {
        if (!hidden) return
        hidden = false
        nav.animate().cancel()
        nav.animate().translationY(0f).alpha(1f).setDuration(180).start()
        setStatusBar(hide = false)
    }

    /** 沉浸：隐藏/恢复状态栏（下拉状态栏仍可临时呼出） */
    private fun setStatusBar(hide: Boolean) {
        val a = activity ?: return
        try {
            val wic = WindowCompat.getInsetsController(a.window, a.window.decorView)
            wic.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (hide) wic.hide(WindowInsetsCompat.Type.statusBars())
            else wic.show(WindowInsetsCompat.Type.statusBars())
        } catch (_: Throwable) { }
    }
}

/**
 * 根布局用：记住状态栏高度（隐藏状态栏时 inset 会变 0，这里不让它回落），
 * 这样沉浸时内容不会往上跳。
 */
fun View.stableInsets() {
    var top = 0
    setOnApplyWindowInsetsListener { v, ins ->
        if (ins.systemWindowInsetTop > top) top = ins.systemWindowInsetTop
        v.setPadding(0, top, 0, ins.systemWindowInsetBottom)
        ins
    }
}

/** 一级页面的大标题顶栏：26sp 标题 + 右侧动作（⟳ 等） */
fun Context.pageHeader(c: M3, title: String, actions: List<Pair<String, () -> Unit>> = emptyList()): View {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(18), dp(8), dp(8), dp(2))
    }
    row.addView(text(title, c.onSurface, 26f, true), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    actions.forEach { (label, act) ->
        row.addView(text(label, c.onSurfaceVariant, 20f).apply {
            setPadding(dp(12), dp(4), dp(12), dp(4))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { act() }
        })
    }
    return row
}
