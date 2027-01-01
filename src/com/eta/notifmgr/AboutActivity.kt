package com.eta.notifmgr

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 关于页（原生 View，与其余页面同一套手写 Material 3 色板）。
 * 图标 + 名称 + 版本，下面一张信息卡：版本 / 简介 / 实现 / 依赖 / 权限 / 许可 / 源码。
 */
class AboutActivity : Activity() {
    private lateinit var c: M3
    private var themeKey0 = ""

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        themeKey0 = Theme.key(this)
        c = M3.of(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c.surface)
        }
        root.addView(topBar(c, Str.s(R.string.about_001), onBack = { finish() }, titleSize = Typo.display).statusBarPadding(), lp())

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(8), dp(20), dp(32))
        }

        // ---- 顶部：图标 + 名称 + 版本 ----
        val icon = ImageView(this).apply {
            setImageDrawable(applicationInfo.loadIcon(packageManager))
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(84))
        }
        content.addView(icon, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(20) })

        content.addView(text(Str.s(R.string.about_002), c.onSurface, Typo.display, true).apply { setPadding(0, dp(14), 0, 0) },
            lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val verName = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (_: Throwable) { "" }
        val verCode = try {
            val pi = packageManager.getPackageInfo(packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pi.longVersionCode else {
                @Suppress("DEPRECATION") pi.versionCode.toLong()
            }
        } catch (_: Throwable) { 0L }
        content.addView(text("v$verName", c.onSurfaceVariant, Typo.body).apply { setPadding(0, dp(4), 0, 0) },
            lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // ---- 信息卡片 ----
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        fun row(label: String, value: String, sub: String = "", onClick: (() -> Unit)? = null): LinearLayout {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(14), dp(18), dp(14))
            }
            if (onClick != null) {
                r.isClickable = true
                r.background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
                r.setOnClickListener { onClick() }
            }
            r.addView(text(label, c.onSurfaceVariant, Typo.label))
            r.addView(text(value, c.onSurface, Typo.body).apply { setPadding(0, dp(3), 0, 0) })
            if (sub.isNotEmpty()) r.addView(text(sub, c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(2), 0, 0) })
            return r
        }

        fun divider(): TextView = TextView(this).apply {
            height = dp(1)
            setBackgroundColor(tint(c.outlineVariant, 0.55f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                marginStart = dp(18)
                marginEnd = dp(18)
            }
        }

        box.addView(row(Str.s(R.string.about_003), Str.s(R.string.about_004, verName, verCode)))
        box.addView(divider())
        box.addView(row(Str.s(R.string.about_005), Str.s(R.string.about_006),
            Str.s(R.string.about_007)))
        box.addView(divider())
        box.addView(row(Str.s(R.string.about_008), Str.s(R.string.about_009),
            Str.s(R.string.about_010)))
        box.addView(divider())
        box.addView(row(Str.s(R.string.about_011), "Shizuku 13.1.5 · AndroidX Core · SwipeRefreshLayout",
            Str.s(R.string.about_012)))
        box.addView(divider())
        box.addView(row(Str.s(R.string.about_013), Str.s(R.string.about_014),
            Str.s(R.string.about_015)))
        box.addView(divider())
        box.addView(row(Str.s(R.string.about_016), "GPL-3.0", Str.s(R.string.about_017)))
        box.addView(divider())
        box.addView(row(Str.s(R.string.about_018), "github.com/Apingkk/NotifMgr", Str.s(R.string.about_019), onClick = {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Apingkk/NotifMgr")))
            } catch (_: Throwable) { }
        }))

        val cardBox = card(c, c.surfaceContainerLow, 20, 0)
        cardBox.addView(box, lp())
        content.addView(cardBox, lp().apply { topMargin = dp(24) })

        content.addView(text(Str.s(R.string.about_020), c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(18), 0, 0) },
            lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(ScrollView(this).apply { addView(content) },
            lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        m3Window(c)
    }

    override fun onResume() {
        super.onResume()
        if (themeKey0 != Theme.key(this)) { themeKey0 = Theme.key(this); recreate() }
    }
}
