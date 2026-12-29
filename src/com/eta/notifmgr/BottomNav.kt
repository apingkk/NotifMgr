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

/** 底部导航的三个一级页面（参考 KernelSU 的底部胶囊导航） */
enum class Tab(val key: String, val label: String, val icon: Int, val cls: Class<out Activity>) {
    NOTI("noti", "通知管理", R.drawable.ic_menu_bell, MainActivity::class.java),
    RUN("run", "运行中", R.drawable.ic_menu_run, RunningActivity::class.java),
    SET("set", "设置", R.drawable.ic_menu_tune, SettingsActivity::class.java)
}

@Suppress("DEPRECATION")
fun Activity.switchTab(to: Tab) {
    if (to.cls.isInstance(this)) return
    startActivity(Intent(this, to.cls).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
    overridePendingTransition(0, 0)
    finish()
}

/** 底部悬浮胶囊导航栏：图标 + 文字，选中项圆角高亮（淡 primary 底 + primary 字） */
fun Context.bottomNav(c: M3, current: Tab, onPick: (Tab) -> Unit): View {
    val wrap = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(6), dp(16), dp(10))
        background = null
    }
    val bar = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = rounded(this@bottomNav, c.surfaceContainer, 28, tint(c.outlineVariant, 0.55f), 1)
    }
    Tab.values().forEach { t ->
        val sel = t == current
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(8), dp(4), dp(8))
            isClickable = true
            val bg = if (sel) rounded(this@bottomNav, tint(c.primary, 0.12f), 20) else null
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), bg, null)
            setOnClickListener { onPick(t) }
        }
        val iv = ImageView(this)
        iv.setImageResource(t.icon)
        iv.setColorFilter(if (sel) c.primary else c.onSurfaceVariant, android.graphics.PorterDuff.Mode.SRC_IN)
        item.addView(iv, LinearLayout.LayoutParams(dp(22), dp(22)))
        item.addView(text(t.label, if (sel) c.primary else c.onSurfaceVariant, 11f, sel)
            .apply { setPadding(0, dp(3), 0, 0); gravity = Gravity.CENTER_HORIZONTAL })
        bar.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(4); marginEnd = dp(4); topMargin = dp(4); bottomMargin = dp(4)
        })
    }
    wrap.addView(bar)
    return wrap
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
