package com.eta.notifmgr

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import rikka.shizuku.Shizuku

class SettingsActivity : Activity() {
    private lateinit var c: M3
    private lateinit var content: LinearLayout

    private val permListener = Shizuku.OnRequestPermissionResultListener { _, grant ->
        runOnUiThread {
            Toast.makeText(this, if (grant == android.content.pm.PackageManager.PERMISSION_GRANTED)
                "已授予 Shizuku 权限" else "Shizuku 权限被拒绝", Toast.LENGTH_SHORT).show()
            forceRefresh()
        }
    }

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
        root.addView(topBar(c, "设置", onBack = { finish() }), lp())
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
        try { Shizuku.addRequestPermissionResultListener(permListener) } catch (_: Throwable) {}
        forceRefresh()
    }

    override fun onPause() {
        super.onPause()
        try { Shizuku.removeRequestPermissionResultListener(permListener) } catch (_: Throwable) {}
    }

    private fun forceRefresh() { refresh() }

    private fun refresh() {
        content.removeAllViews()
        val cur = Sh.mode(this)

        // ---------- 权限方式 ----------
        content.addView(section("权限方式"))
        val modes = card(c, c.surfaceContainerLow, 20, 4)
        Mode.values().forEach { m ->
            val sel = cur == m
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(18), dp(14), dp(16), dp(14))
                isClickable = true
                background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
                setOnClickListener { select(m) }
            }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(text(m.title, if (sel) c.primary else c.onSurface, 16f, true))
            col.addView(text(m.desc, c.onSurfaceVariant, 12f).apply { setPadding(0, dp(3), 0, 0) })
            row.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(text(if (sel) "●" else "○", if (sel) c.primary else c.outline, 18f)
                .apply { setPadding(dp(10), 0, 0, 0) })
            modes.addView(row)
        }
        content.addView(modes, lp().apply { topMargin = dp(8) })

        val st = text(Sh.status(this), if (Sh.mode(this) == Mode.NORMAL || Sh.status(this).startsWith("可用"))
            c.onSurfaceVariant else c.error, 13f).apply { setPadding(dp(4), dp(8), dp(4), 0) }
        if (cur == Mode.SHIZUKU && Sh.shizukuAlive() && !Sh.shizukuGranted()) {
            st.setOnClickListener { Sh.requestShizukuPermission() }
            st.text = "未授权：点这里向 Shizuku 申请权限"
        }
        content.addView(st)
        content.addView(text("提示：如果通知栏里明明有、列表里却少了（尤其是静默/常驻通知，例如代理软件的常驻通知），" +
            "通常是系统给通知监听器的「通知类型」过滤只开了对话+提醒（notification_policy.xml 里 types=\"3\"）。" +
            "Root 可以把本应用的 types 改成 15 后重启；改完就能看到全部类型的通知。",
            c.onSurfaceVariant, 12f).apply { setPadding(dp(4), dp(6), dp(4), 0) })

        // ---------- 已隐藏的通知 ----------
        val hidden = Hidden.all(this)
        content.addView(section("已隐藏的通知（${hidden.size}）"))
        if (hidden.isEmpty()) {
            content.addView(text("没有隐藏的通知。\n在通知里选「隐藏此类通知」后，会出现在这里，随时可以取消隐藏。",
                c.onSurfaceVariant, 13f).apply { setPadding(dp(4), dp(2), dp(4), 0) })
        } else {
            val chanMap = ChanStore.all(this, false)
            hidden.sorted().forEach { key ->
                val i = key.indexOf('|')
                if (i <= 0) return@forEach
                val pkg = key.substring(0, i)
                val chId = key.substring(i + 1)
                val name = AppMeta.label(packageManager, pkg)
                val chName = chanMap[pkg]?.second?.firstOrNull { it.id == chId }?.name
                val shown = if (!chName.isNullOrEmpty()) "$chName（$chId）" else chId
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(18), dp(12), dp(18), dp(12))
                    isClickable = true
                    background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
                    setOnClickListener { askUnhide(pkg, chId) }
                }
                row.addView(text(name, c.onSurface, 15f, true))
                row.addView(text(shown, c.onSurfaceVariant, 12f).apply { setPadding(0, dp(2), 0, 0) })
                content.addView(row, lp())
                content.addView(divider())
            }
            content.addView(text("点任意一条即可取消隐藏。取消后，这个类别的通知会重新显示在通知栏。",
                c.onSurfaceVariant, 12f).apply { setPadding(dp(4), dp(8), dp(4), 0) })
        }

        // ---------- 其它 ----------
        content.addView(section("其它"))
        val other = card(c, c.surfaceContainerLow, 20, 0)
        val r1 = actionRow("打开系统通知使用权设置") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        other.addView(r1)
        other.addView(divider())
        val r2 = actionRow("重新读取通知类别与开关（当前模式：${cur?.title ?: "未选择"}）") {
            ChanStore.invalidate()
            val m = ChanStore.all(this, true)
            toast(if (ChanStore.suError.isEmpty()) "已读取，共 ${m.size} 个应用" else "读取失败：${ChanStore.suError.take(100)}")
            forceRefresh()
        }
        other.addView(r2)
        other.addView(divider())
        other.addView(actionRow("关于本应用") { startActivity(Intent(this, AboutActivity::class.java)) })
        content.addView(other, lp().apply { topMargin = dp(8) })
        content.addView(text("隐藏规则保存在本机 SharedPreferences（hidden）。关闭总开关需要到系统设置里操作。",
            c.onSurfaceVariant, 12f).apply { setPadding(dp(4), dp(8), dp(4), 0) })
    }

    private fun section(t: String): android.widget.TextView =
        text(t, c.onSurfaceVariant, 14f, true).apply { setPadding(dp(4), dp(22), dp(4), dp(8)) }

    private fun divider(): android.view.View = android.view.View(this).apply {
        setBackgroundColor(tint(c.outlineVariant, 0.55f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            marginStart = dp(18)
        }
    }

    private fun actionRow(label: String, onClick: () -> Unit): android.widget.TextView =
        text(label, c.onSurface, 15f).apply {
            setPadding(dp(18), dp(16), dp(18), dp(16))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { onClick() }
        }

    private fun select(m: Mode) {
        val err = Sh.trySetMode(this, m)
        if (err != null) toast(err)
        forceRefresh()
    }

    private fun askUnhide(pkg: String, ch: String) {
        optionsDialog("取消隐藏？", listOf("取消隐藏（恢复此类别通知）"), c) {
            Hidden.remove(this, pkg, ch)
            toast("已取消隐藏")
            forceRefresh()
        }
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }
}
