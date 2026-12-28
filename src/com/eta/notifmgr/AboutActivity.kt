package com.eta.notifmgr

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.util.TypedValue

/**
 * 关于页（参照 RSM 的关于页排版）：图标 + 名称 + 版本，
 * 下面列出 版本 / 简介 / 制作方式 / 第三方库 / 权限 / 开源许可 / 源码与反馈。
 */
class AboutActivity : Activity() {
    private lateinit var c: M3

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        c = M3.of(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c.surface)
        }
        root.setOnApplyWindowInsetsListener { v, ins ->
            v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom)
            ins
        }
        root.addView(topBar(c, "关于", onBack = { finish() }), lp())

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(32))
            gravity = Gravity.CENTER_HORIZONTAL
        }

        // ---- 顶部：图标 + 名称 + 版本 ----
        val icon = ImageView(this).apply {
            setImageDrawable(applicationInfo.loadIcon(packageManager))
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(84))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        content.addView(icon, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(20) })

        content.addView(text("通知管理", c.onSurface, 26f, true).apply {
            setPadding(0, dp(14), 0, 0)
        })
        val verName = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "" } catch (t: Throwable) { "" }
        val verCode = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionCode
        } catch (t: Throwable) { 0 }
        content.addView(text("v$verName", c.onSurfaceVariant, 15f).apply { setPadding(0, dp(4), 0, 0) })

        // ---- 信息卡片 ----
        val cardBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 0)
        }

        fun row(label: String, value: String, sub: String = "", onClick: (() -> Unit)? = null): LinearLayout {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(14), dp(18), dp(14))
                if (onClick != null) {
                    isClickable = true
                    background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
                    setOnClickListener { onClick() }
                }
            }
            r.addView(text(label, c.onSurfaceVariant, 12f))
            r.addView(text(value, c.onSurface, 15f).apply { setPadding(0, dp(3), 0, 0) })
            if (sub.isNotEmpty()) r.addView(text(sub, c.onSurfaceVariant, 12f).apply { setPadding(0, dp(2), 0, 0) })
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

        cardBox.addView(row("版本", "v$verName（versionCode $verCode）"))
        cardBox.addView(divider())
        cardBox.addView(row("简介", "通知管理 + 通知类别 + 正在运行的应用",
            "按应用查看正在通知，展开通知类别；支持关闭 / 延时 / 隐藏此类通知；支持 Root / Shizuku / 普通（通知使用权）三种权限方式"))
        cardBox.addView(divider())
        cardBox.addView(row("制作", "Kotlin 2.5.0 + 原生 View（手写 Material 3 色板）",
            "无 Gradle / 无 Jetpack 依赖：aapt2 → kotlinc → d8 → zipalign → apksigner 手工构建；Android SDK 36 编译，最低 Android 8.0 (API 26)"))
        cardBox.addView(divider())
        cardBox.addView(row("第三方库", "Shizuku API 13.1.5（MIT）",
            "仅 Shizuku 权限方式使用；不联网、不收集任何数据"))
        cardBox.addView(divider())
        cardBox.addView(row("权限", "通知使用权 · QUERY_ALL_PACKAGES · Shizuku / Root（可选）",
            "通知使用权：读取与撤销通知；QUERY_ALL_PACKAGES：显示应用名与图标；Root / Shizuku：读取通知总开关、类别全集与运行中进程"))
        cardBox.addView(divider())
        cardBox.addView(row("开源许可", "GPL-3.0", "自由使用、修改、分发；衍生作品需同样以 GPL-3.0 开源"))
        cardBox.addView(divider())
        cardBox.addView(row("源码 / 反馈", "github.com/Apingkk/NotifMgr",
            "问题反馈、建议、PR 都欢迎",
            onClick = {
                try {
                    startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://github.com/Apingkk/NotifMgr")))
                } catch (_: Throwable) { }
            }))

        val card = card(c, c.surfaceContainerLow, 20, 0)
        card.addView(cardBox, lp())
        content.addView(card, lp().apply { topMargin = dp(24) })

        content.addView(text("© 2026 通知管理", c.onSurfaceVariant, 12f).apply { setPadding(0, dp(18), 0, 0) })

        root.addView(ScrollView(this).apply { addView(content) },
            lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        m3Window(c)
    }
}
