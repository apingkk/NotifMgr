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
 * 每项一个状态（已就绪 / 未开启）+ 一个按钮跳系统页面。onResume 时重新检测。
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
        root.addView(topBar(c, "权限引导", onBack = { finish() }), lp())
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

    // ---------------- 状态检测 ----------------

    private fun grantedListener(): Boolean {
        val s = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return s.contains(packageName)
    }

    private fun grantedPost(): Boolean =
        if (Build.VERSION.SDK_INT >= 33)
            checkSelfPermission("android.permission.POST_NOTIFICATIONS") == android.content.pm.PackageManager.PERMISSION_GRANTED
        else true

    private fun ignoringBattery(): Boolean {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    // ---------------- 界面 ----------------

    private fun refresh() {
        val items = listOf(
            Step("1", "通知使用权",
                "必须。没有它，App 收不到任何通知。",
                grantedListener(),
                "去开启") { openListenerSettings() },
            Step("2", "通知权限（POST_NOTIFICATIONS）",
                "必须。没有它，聚合常驻通知发不出来。",
                grantedPost(),
                "去授权") { requestPost() },
            Step("3", "电池优化白名单",
                "系统会掐后台；加进白名单才不会半夜被清。",
                ignoringBattery(),
                "加白名单") { requestBattery() },
            Step("4", "自启动 / 后台运行",
                "Honor 的「应用启动管理」里把本应用设为手动管理：允许自启动、允许后台活动。\n" +
                    "这一项系统不给查，点了会跳到对应页面，你自己确认一下。",
                null,
                "去设置") { openStartupManager() }
        )
        val done = items.count { it.ok == true }
        val need = items.count { it.ok == false }

        content.removeAllViews()
        // 顶部汇总
        val head = card(c, c.surfaceContainerHigh, 20, 16)
        head.addView(text(
            when {
                need == 0 -> "全部就绪 ✅"
                else -> "还有 $need 项没设（已就绪 $done / ${items.size}）"
            }, if (need == 0) c.primary else c.onSurface, 18f, true))
        head.addView(text(
            "下面 4 项设完后，通知才能实时到手、不被系统清掉。\n" +
                "设完不用回来确认，App 每次回到前台都会重新检测。",
            c.onSurfaceVariant, 12.5f).apply { setPadding(0, dp(6), 0, 0) })
        content.addView(head, lp().apply { bottomMargin = dp(10) })

        items.forEach { st ->
            content.addView(stepCard(st), lp().apply { bottomMargin = dp(10) })
        }

        // 底部：后台常驻开关 + 完成
        val box = card(c, c.surfaceContainerLow, 20, 0)
        box.addView(switchRow(
            "后台常驻（前台服务）",
            "通知栏里常驻一条，保持进程不被清；划掉任务卡也会自己回来",
            Keep.alive(this)
        ) {
            Keep.setAlive(this, !Keep.alive(this))
            if (Keep.alive(this)) KeepService.start(this) else KeepService.stop(this)
            refresh()
        })
        box.addView(divider())
        box.addView(actionRow("接管通知（把通知收进本应用）",
            if (Capture.enabled(this)) "已开启" else "未开启 · 可在设置里改") {
            Capture.setEnabled(this, !Capture.enabled(this))
            KeepService.refresh(this)
            refresh()
        })
        content.addView(box, lp().apply { topMargin = dp(4) })

        scroll.post { scroll.scrollTo(0, 0) }
    }

    private data class Step(
        val no: String,
        val title: String,
        val desc: String,
        /** true 就绪 / false 未设 / null 无法检测 */
        val ok: Boolean?,
        val action: String,
        val onClick: () -> Unit
    )

    private fun stepCard(st: Step): LinearLayout {
        val box = card(c, c.surfaceContainerLow, 20, 14)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        row.addView(text(st.no, if (st.ok == true) c.primary else c.onSurfaceVariant, 15f, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = rounded(this@OnboardActivity,
                if (st.ok == true) tint(c.primary, 0.16f) else c.surfaceContainerHigh, 12)
        })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(text(st.title, c.onSurface, 15f, true),
            lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(text(
            when (st.ok) {
                true -> "已就绪"
                false -> "未设置"
                null -> "需手动确认"
            }, when (st.ok) {
                true -> c.primary
                false -> c.error
                null -> c.onSurfaceVariant
            }, 12f, true))
        col.addView(titleRow)
        col.addView(text(st.desc, c.onSurfaceVariant, 12.5f).apply { setPadding(0, dp(4), 0, 0) })
        if (st.ok != true) {
            col.addView(text(st.action + " ›", c.primary, 13.5f, true).apply {
                setPadding(dp(12), dp(7), dp(12), dp(7))
                background = RippleDrawable(ColorStateList.valueOf(tint(c.primary, 0.14f)),
                    rounded(this@OnboardActivity, tint(c.primary, 0.10f), 14,
                        tint(c.primary, 0.26f), 1), null)
                isClickable = true
                setOnClickListener { st.onClick() }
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

    private fun openListenerSettings() {
        try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        catch (t: Throwable) { toast("打不开：$t") }
    }

    private fun requestPost() {
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 3001)
        }
    }

    private fun requestBattery() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData(Uri.parse("package:$packageName")))
        } catch (t: Throwable) {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            catch (_: Throwable) { toast("打不开电池优化设置：$t") }
        }
    }

    /** Honor 的「应用启动管理」；找不到就退到应用详情页 */
    private fun openStartupManager() {
        val tries = listOf(
            Intent().setComponent(android.content.ComponentName(
                "com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity")),
            Intent("hihonor.intent.action.HSM_STARTUPAPP_MANAGER"),
            Intent().setComponent(android.content.ComponentName(
                "com.hihonor.systemmanager", "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity")),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:$packageName"))
        )
        for (i in tries) {
            try {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(i)
                return
            } catch (_: Throwable) { }
        }
        toast("打不开启动管理页，请到 设置 → 应用 → 应用启动管理 里手动改")
    }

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
        col.addView(text(label, c.onSurface, 15f, true))
        if (sub.isNotEmpty()) col.addView(text(sub, c.onSurfaceVariant, 12f).apply { setPadding(0, dp(3), 0, 0) })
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
        col.addView(text(title, c.onSurface, 15f, true))
        if (sub.isNotEmpty()) col.addView(text(sub, c.onSurfaceVariant, 12f).apply { setPadding(0, dp(3), 0, 0) })
        row.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(m3Switch(checked, c))
        return row
    }
}
