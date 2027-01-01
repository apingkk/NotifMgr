package com.eta.notifmgr

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 主题设置页（参考 KernelSU 的主题设置页）：
 * - 顶部：浅色 / 深色 预览卡（点一下切过去，等于关掉「跟随系统」）
 * - 跟组开关：跟随系统（深浅）、启用 Monet 颜色、强调色、纯黑背景
 */
class ThemeActivity : Activity() {
    private lateinit var c: M3
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private var themeKey0 = ""

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        c = M3.of(this)
        themeKey0 = Theme.key(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c.surface)
        }
        root.setOnApplyWindowInsetsListener { v, ins ->
            v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom)
            ins
        }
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
        if (themeKey0 != Theme.key(this)) applyThemeNow()
    }

    /** 改了设置：重新采样色板原地重画（不重建 Activity，滚动位置保留） */
    private fun applyThemeNow() {
        c = M3.of(this)
        themeKey0 = Theme.key(this)
        root.setBackgroundColor(c.surface)
        m3Window(c)
        refresh()
    }

    private fun refresh() {
        content.removeAllViews()
        content.addView(header(Str.s(R.string.themepage_001)))

        // ---------- 浅色 / 深色 预览卡 ----------
        val previewRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(14), 0, dp(6))
        }
        val dark = Theme.dark(this)
        previewRow.addView(previewCard(Str.s(R.string.themepage_002), false, !dark) {
            Theme.setDarkMode(this, Theme.MODE_LIGHT); applyThemeNow()
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        previewRow.addView(previewCard(Str.s(R.string.themepage_003), true, dark) {
            Theme.setDarkMode(this, Theme.MODE_DARK); applyThemeNow()
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        content.addView(previewRow)

        // ---------- 开关组 ----------
        val box = card(c, c.surfaceContainerLow, 20, 0)
        val followDark = Theme.darkMode(this) == Theme.MODE_SYSTEM
        val monet = Theme.followSystem(this)
        val canMonet = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val pureBlack = Theme.pureBlack(this)

        // 跟随系统（深浅）
        box.addView(switchRow(
            Str.s(R.string.themepage_004),
            if (followDark) Str.s(R.string.themepage_005) else Str.s(R.string.themepage_006, if (dark) Str.s(R.string.theme_010) else Str.s(R.string.theme_009)),
            followDark
        ) {
            if (followDark) {
                // 关掉「跟随系统」：保持现在的深浅，之后不再跟着系统变
                Theme.setDarkMode(this, if (Theme.dark(this)) Theme.MODE_DARK else Theme.MODE_LIGHT)
            } else {
                Theme.setDarkMode(this, Theme.MODE_SYSTEM)
            }
            applyThemeNow()
        })
        box.addView(divider())

        // 启用 Monet 颜色（跟随系统配色）
        box.addView(switchRow(
            Str.s(R.string.themepage_007),
            if (canMonet) Str.s(R.string.themepage_008)
            else Str.s(R.string.themepage_009),
            monet, enabled = canMonet
        ) {
            Theme.setFollowSystem(this, !Theme.followSystem(this))
            applyThemeNow()
        })
        box.addView(divider())

        // 强调色（6 套预设）
        box.addView(valueRow(
            Str.s(R.string.themepage_010),
            if (monet) Str.s(R.string.themepage_011) else Str.s(R.string.themepage_012, Theme.preset(this).label),
            enabled = true
        ) {
            val ps = ThemePreset.values()
            optionsDialog(Str.s(R.string.themepage_013), ps.map { it.label + Str.s(R.string.themepage_014) }, c) { which ->
                Theme.setPreset(this, ps[which])
                Theme.setFollowSystem(this, false)
                applyThemeNow()
            }
        })
        box.addView(divider())

        // 纯黑背景（仅深色可用）
        box.addView(switchRow(
            Str.s(R.string.themepage_015),
            if (dark) Str.s(R.string.themepage_016) else Str.s(R.string.themepage_017),
            pureBlack, enabled = dark
        ) {
            Theme.setPureBlack(this, !Theme.pureBlack(this))
            applyThemeNow()
        })
        content.addView(box, lp().apply { topMargin = dp(10) })

        content.addView(text(
            Str.s(R.string.themepage_018),
            c.onSurfaceVariant, Typo.label).apply { setPadding(dp(4), dp(10), dp(4), 0) })
    }

    // ---------------- 小组件 ----------------

    private fun header(title: String): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val back = text("←", c.onSurface, Typo.symbol).apply {
            setPadding(dp(6), dp(4), dp(14), dp(4))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { finish() }
        }
        col.addView(back, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(text(title, c.onSurface, 28f, true).apply { setPadding(dp(6), dp(2), 0, dp(4)) })
        return col
    }

    /** 预览卡：内部两条「文本行」色块示意；选中态外框描边 */
    private fun previewCard(label: String, dark: Boolean, active: Boolean, onClick: () -> Unit): View {
        val p = M3.preview(this, dark)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { onClick() }
        }
        val card = FrameLayout(this).apply {
            background = rounded(this@ThemeActivity, p.surface, 20,
                if (active) c.primary else Color.TRANSPARENT, if (active) 2 else 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150))
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        inner.addView(bar(p.primaryContainer, p.onPrimaryContainer))
        inner.addView(bar(p.surfaceVariant, p.onSurfaceVariant).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)
        })
        card.addView(inner)
        col.addView(card)
        col.addView(text(label, if (active) c.primary else c.onSurfaceVariant, Typo.label, active)
            .apply { setPadding(0, dp(8), 0, dp(4)) })
        return col
    }

    private fun bar(bg: Int, fg: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(this@ThemeActivity, bg, 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46))
        }
        row.addView(View(this).apply {
            background = rounded(this@ThemeActivity, fg, 3)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6))
        })
        row.addView(View(this).apply {
            background = rounded(this@ThemeActivity, tint(fg, 0.55f), 3)
            layoutParams = LinearLayout.LayoutParams(0, dp(6)).apply {
                width = dp(86)
                topMargin = dp(6)
            }
        })
        return row
    }

    private fun switchRow(title: String, sub: String, checked: Boolean, enabled: Boolean = true, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(16), dp(14))
            isClickable = enabled
            isEnabled = enabled
            if (enabled) {
                background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
                setOnClickListener { onClick() }
            }
            alpha = if (enabled) 1f else 0.45f
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(title, c.onSurface, Typo.body, true))
        if (sub.isNotEmpty()) {
            col.addView(text(sub, c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(3), 0, 0) })
        }
        row.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(m3Switch(checked, c))
        return row
    }

    private fun valueRow(title: String, value: String, enabled: Boolean = true, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(16), dp(14))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { onClick() }
        }
        row.addView(text(title, c.onSurface, Typo.body, true), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(text(value, c.onSurfaceVariant, Typo.caption))
        row.addView(text("›", c.onSurfaceVariant, 18f).apply { setPadding(dp(8), 0, 0, 0) })
        return row
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(tint(c.outlineVariant, 0.55f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            marginStart = dp(18)
        }
    }
}
