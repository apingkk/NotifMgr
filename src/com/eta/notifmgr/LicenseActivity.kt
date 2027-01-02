package com.eta.notifmgr

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * 开源许可页（从关于页「开源许可 ›」进来）：
 * 本应用 GPL-3.0 名称 + 指向 gnu.org 的链接；第三方组件清单；最下面是 GPL-3.0 协议正文（res/raw/gpl3.txt）。
 */
class LicenseActivity : Activity() {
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
        root.addView(topBar(c, Str.s(R.string.license_001), onBack = { finish() }).statusBarPadding(), lp())

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(32))
        }

        // ---- 本应用 ----
        val appCard = card(c, c.surfaceContainerLow, 20, 0)
        val appBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        appBox.addView(labelRow(Str.s(R.string.license_002), Str.s(R.string.license_003), Str.s(R.string.license_004)))
        appBox.addView(linkRow(Str.s(R.string.license_011), URL_GNU))
        appCard.addView(appBox, lp())
        content.addView(appCard, lp().apply { topMargin = dp(8) })

        // ---- 第三方组件 ----
        val libBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        libBox.addView(text(Str.s(R.string.license_005), c.onSurfaceVariant, Typo.label, true).apply {
            setPadding(dp(18), dp(16), dp(18), dp(4))
        })
        libBox.addView(linkRow(Str.s(R.string.license_007), URL_KOTLIN))
        libBox.addView(linkRow(Str.s(R.string.license_008), URL_SHIZUKU))
        libBox.addView(linkRow(Str.s(R.string.license_009), URL_ANDROIDX))
        libBox.addView(linkRow(Str.s(R.string.license_010), URL_SWIPE))
        val libCard = card(c, c.surfaceContainerLow, 20, 0)
        libCard.addView(libBox, lp())
        content.addView(libCard, lp().apply { topMargin = dp(12) })

        // ---- 协议正文 ----
        content.addView(text(Str.s(R.string.license_006), c.onSurfaceVariant, Typo.label, true).apply {
            setPadding(dp(4), dp(18), dp(4), dp(6))
        })
        val licenseText = try {
            resources.openRawResource(R.raw.gpl3).bufferedReader().use { it.readText() }
        } catch (_: Throwable) { "" }
        if (licenseText.isNotEmpty()) {
            val txt = text(licenseText, c.onSurfaceVariant, Typo.micro).apply {
                setLineSpacing(0f, 1.2f)
                setTextIsSelectable(true)
                setPadding(dp(4), dp(4), dp(4), 0)
            }
            content.addView(txt, lp())
        }

        root.addView(ScrollView(this).apply { addView(content) },
            lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        m3Window(c)
    }

    override fun onResume() {
        super.onResume()
        if (themeKey0 != Theme.key(this)) { themeKey0 = Theme.key(this); recreate() }
    }

    private fun labelRow(label: String, value: String, sub: String): LinearLayout {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(8))
        }
        col.addView(text(label, c.onSurfaceVariant, Typo.label))
        col.addView(text(value, c.onSurface, Typo.body, true).apply { setPadding(0, dp(3), 0, 0) })
        if (sub.isNotEmpty()) col.addView(text(sub, c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(2), 0, 0) })
        return col
    }

    /** 可点的一行（图标提示用 ↗）→ 系统浏览器 */
    private fun linkRow(label: String, url: String): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(12), dp(16), dp(12))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Throwable) { }
            }
        }
        row.addView(text(label, c.primary, Typo.bodySmall), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(text("↗", c.onSurfaceVariant, 16f).apply { setPadding(dp(8), 0, 0, 0) })
        return row
    }

    private companion object {
        const val URL_GNU = "https://www.gnu.org/licenses/gpl-3.0.html"
        const val URL_KOTLIN = "https://kotlinlang.org"
        const val URL_SHIZUKU = "https://github.com/RikkaApps/Shizuku"
        const val URL_ANDROIDX = "https://developer.android.com/jetpack/androidx/releases/core"
        const val URL_SWIPE = "https://developer.android.com/jetpack/androidx/releases/swiperefreshlayout"
    }
}
