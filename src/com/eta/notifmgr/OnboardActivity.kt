package com.eta.notifmgr

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * 权限引导页：要让通知实时到手，这几项得给。
 *
 * 每项一个状态（已开启 / 未开启 / 需手动确认）+ 一个按钮跳系统页面。onResume 时重新检测。
 * 只在同机型第一次用 / 用户点进来时显示，不强制。
 */
class OnboardActivity : Activity() {
    private lateinit var c: M3
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private var themeKey0 = ""

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        c = M3.of(this)
        themeKey0 = Theme.key(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c.surface)
        }
        root.setOnApplyWindowInsetsListener { v, ins ->
            v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom)
            ins
        }
        root.addView(topBar(c, Str.s(R.string.onboard_001), onBack = { finish() }), lp())
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(28))
        }
        scroll = ScrollView(this).apply { addView(content) }
        root.addView(scroll, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        m3Window(c)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (themeKey0 != Theme.key(this)) { recreate(); return }
        refresh()
    }

    // ---------------- 界面 ----------------

    private fun refresh() {
        val perms = Perms.items(this)
        // 判定只在 Perms.summary：ok == null（需手动确认）不算已完成，不能当「全部就绪」
        val allDone = perms.all { it.ok == true }

        content.removeAllViews()
        // 顶部汇总
        val head = card(c, c.surfaceContainerHigh, 20, 16)
        head.addView(text(
            Perms.summary(perms.map { it.ok }),
            if (allDone) c.primary else c.onSurface, 18f, true))
        head.addView(text(
            Str.q(R.plurals.onboard_002, perms.size, perms.size),
            c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(6), 0, 0) })
        content.addView(head, lp().apply { bottomMargin = dp(10) })

        perms.forEachIndexed { i, it ->
            content.addView(stepCard(i + 1, it), lp().apply { bottomMargin = dp(10) })
        }

        // 底部：后台常驻开关 + 接管通知
        val box = card(c, c.surfaceContainerLow, 20, 0)
        box.addView(switchRow(
            Str.s(R.string.onboard_003),
            Str.s(R.string.onboard_004),
            Keep.alive(this)
        ) {
            Keep.setAlive(this, !Keep.alive(this))
            if (Keep.alive(this)) KeepService.start(this) else KeepService.stop(this)
            refresh()
        })
        box.addView(divider())
        box.addView(actionRow(Str.s(R.string.onboard_005),
            if (Capture.enabled(this)) Str.s(R.string.onboard_006)
            else Str.s(R.string.onboard_007)) {
            Capture.setEnabled(this, !Capture.enabled(this))
            KeepService.refresh(this)
            refresh()
        })
        content.addView(box, lp().apply { topMargin = dp(4) })

        scroll.post { scroll.scrollTo(0, 0) }
    }

    private fun stepCard(no: Int, st: Perms.Item): LinearLayout {
        val box = card(c, c.surfaceContainerLow, 20, 14)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        row.addView(text("$no", if (st.ok == true) c.primary else c.onSurfaceVariant, Typo.body, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = rounded(this@OnboardActivity,
                if (st.ok == true) tint(c.primary, 0.16f) else c.surfaceContainerHigh, 12)
        })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(text(st.title, c.onSurface, Typo.body, true),
            lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(text(
            when (st.ok) {
                true -> Str.s(R.string.onboard_008)
                false -> Str.s(R.string.onboard_009)
                null -> Str.s(R.string.onboard_010)
            }, when (st.ok) {
                true -> c.primary
                false -> c.error
                null -> c.onSurfaceVariant
            }, Typo.label, true))
        col.addView(titleRow)
        col.addView(text(st.desc, c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(4), 0, 0) })
        if (st.ok != true) {
            col.addView(text(st.actionText + " ›", c.primary, Typo.caption, true).apply {
                setPadding(dp(12), dp(7), dp(12), dp(7))
                background = RippleDrawable(ColorStateList.valueOf(tint(c.primary, 0.14f)),
                    rounded(this@OnboardActivity, tint(c.primary, 0.10f), 14,
                        tint(c.primary, 0.26f), 1), null)
                isClickable = true
                setOnClickListener { st.run(this@OnboardActivity) }
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            })
        }
        row.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        box.addView(row)
        return box
    }

    // ---------------- 跳转 ----------------




    /** Honor 的「应用启动管理」；找不到就退到应用详情页 */

    private fun toast(s: String) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()
    }

    // ---------------- 行/分隔线（和设置页同款） ----------------

    private fun divider(): View = android.view.View(this).apply {
        setBackgroundColor(tint(c.outlineVariant, 0.55f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            marginStart = dp(18)
        }
    }

    private fun actionRow(label: String, sub: String = "", onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(16), dp(14))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { onClick() }
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(label, c.onSurface, Typo.body, true))
        if (sub.isNotEmpty()) col.addView(text(sub, c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(3), 0, 0) })
        row.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(text("›", c.onSurfaceVariant, 18f).apply { setPadding(dp(8), 0, 0, 0) })
        return row
    }

    private fun switchRow(title: String, sub: String, checked: Boolean, onClick: () -> Unit): View {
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
        row.addView(m3Switch(checked, c))
        return row
    }
}
