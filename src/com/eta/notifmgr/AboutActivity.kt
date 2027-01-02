package com.eta.notifmgr

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 关于页（原生 View）：身份区（图标 + 名称 + 版本 + 一句话）+ 四行入口：
 * 权限说明（弹窗）、开源许可（LicenseActivity）、源码（系统浏览器）、技术信息（可展开）。
 * 细节都放进了下层（弹窗 / LicenseActivity / 展开区），主页面只留入口。
 */
class AboutActivity : Activity() {
    private lateinit var c: M3
    private var themeKey0 = ""
    private var techOpen = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        themeKey0 = Theme.key(this)
        techOpen = b?.getBoolean(KEY_TECH) ?: false
        c = M3.of(this)
        setContentView(render())
        m3Window(c)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_TECH, techOpen)
    }

    override fun onResume() {
        super.onResume()
        if (themeKey0 != Theme.key(this)) { themeKey0 = Theme.key(this); recreate() }
    }

    private fun render(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c.surface)
        }
        root.addView(topBar(c, Str.s(R.string.about_001), onBack = { finish() }, titleSize = Typo.display)
            .statusBarPadding(), lp())

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(8), dp(20), dp(32))
        }

        // ---- 顶部：完整彩色图标（自己拼的圆角底 + 图形，不用系统 loadIcon） ----
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_about_badge)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        content.addView(icon, LinearLayout.LayoutParams(dp(84), dp(84)).apply { topMargin = dp(20) })

        content.addView(text(Str.s(R.string.about_002), c.onSurface, Typo.display, true)
            .apply { setPadding(0, dp(14), 0, 0) },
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
        content.addView(text(Str.s(R.string.about_003), c.onSurfaceVariant, Typo.label).apply {
            setPadding(0, dp(6), 0, 0); gravity = Gravity.CENTER
        }, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // ---- 四行入口 ----
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(entry(Str.s(R.string.about_004), Str.s(R.string.about_005), "›") { showPermissions() })
        box.addView(divider())
        box.addView(entry(Str.s(R.string.about_006), Str.s(R.string.about_007), "›") {
            startActivity(Intent(this, LicenseActivity::class.java))
        })
        box.addView(divider())
        box.addView(entry(Str.s(R.string.about_008), Str.s(R.string.about_009), "↗") { openUrl(URL_REPO) })
        box.addView(divider())
        box.addView(entry(Str.s(R.string.about_010), "", if (techOpen) "▴" else "▾") {
            techOpen = !techOpen
            setContentView(render())
            m3Window(c)
        })
        if (techOpen) box.addView(techBlock(verName, verCode))

        val cardBox = card(c, c.surfaceContainerLow, 20, 0)
        cardBox.addView(box, lp())
        content.addView(cardBox, lp().apply { topMargin = dp(24) })

        content.addView(text(Str.s(R.string.about_020), c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(18), 0, 0) },
            lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        root.addView(ScrollView(this).apply { addView(content) },
            lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    /** 一行入口：标题 + 可选副标题，右侧 ／ › ／ ↗ 这类小符号 */
    private fun entry(title: String, sub: String, glyph: String, onClick: () -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(16), dp(14))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { onClick() }
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(title, c.onSurface, Typo.body, true))
        if (sub.isNotEmpty()) col.addView(text(sub, c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(3), 0, 0) })
        row.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(text(glyph, c.onSurfaceVariant, 18f).apply { setPadding(dp(8), 0, 0, 0) })
        return row
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(tint(c.outlineVariant, 0.55f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            marginStart = dp(18); marginEnd = dp(18)
        }
    }

    /** 技术信息（展开区）：版本 / 语言 / 第三方组件 / 致谢 / 构建 / 最低系统 */
    private fun techBlock(verName: String, verCode: Long): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(2), dp(18), dp(14))
        }

        fun item(label: String, vararg lines: Pair<String, String?>) {
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(text(label, c.onSurfaceVariant, Typo.micro).apply { setPadding(0, dp(12), 0, 0) })
            lines.forEach { (v, url) ->
                val tv = text(if (url != null) "$v  ↗" else v,
                    if (url != null) c.primary else c.onSurface, Typo.bodySmall).apply { setPadding(0, dp(3), 0, 0) }
                if (url != null) {
                    tv.isClickable = true
                    tv.setOnClickListener { openUrl(url) }
                }
                col.addView(tv)
            }
            box.addView(col)
        }

        item(Str.s(R.string.about_011), Str.s(R.string.about_012, verName, verCode.toString()) to null)
        item(Str.s(R.string.about_013), Str.s(R.string.about_014) to URL_KOTLIN)
        item(Str.s(R.string.about_023),
            Str.s(R.string.about_015) to URL_SHIZUKU,
            Str.s(R.string.about_016) to URL_ANDROIDX,
            Str.s(R.string.about_017) to URL_SWIPE)
        item(Str.s(R.string.about_024), Str.s(R.string.about_018) to URL_RSM)
        item(Str.s(R.string.about_025), Str.s(R.string.about_019) to null)
        item(Str.s(R.string.about_026), Str.s(R.string.about_027) to null)
        return box
    }

    private fun openUrl(u: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
        } catch (_: Throwable) { }
    }

    /** 权限说明弹窗（原来关于页那张「权限 / 实现」卡的明细） */
    private fun showPermissions() {
        val d = Dialog(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(22), dp(24), dp(12))
            background = glassBg(c, 28)
        }
        box.addView(text(Str.s(R.string.about_004), c.onSurface, Typo.title, true))
        val body = text(Str.s(R.string.about_021), c.onSurfaceVariant, Typo.caption).apply { setLineSpacing(0f, 1.25f) }
        box.addView(ScrollView(this).apply { addView(body) },
            lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(12) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        row.addView(button(Str.s(R.string.about_022), Btn.TEXT, c) { d.dismiss() })
        box.addView(row, lp().apply { topMargin = dp(6) })
        d.setContentView(box)
        d.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(),
                (resources.displayMetrics.heightPixels * 0.62f).toInt())
            w.setGravity(Gravity.CENTER)
            w.setDimAmount(0.20f)
            applyWindowBlur(w, 30)
        }
        d.show()
    }

    private companion object {
        const val KEY_TECH = "about_tech_open"
        const val URL_REPO = "https://github.com/Apingkk/NotifMgr"
        const val URL_KOTLIN = "https://kotlinlang.org"
        const val URL_SHIZUKU = "https://github.com/RikkaApps/Shizuku"
        const val URL_ANDROIDX = "https://developer.android.com/jetpack/androidx/releases/core"
        const val URL_SWIPE = "https://developer.android.com/jetpack/androidx/releases/swiperefreshlayout"
        const val URL_RSM = "https://github.com/biplobsd/running_services_monitor"
    }
}
