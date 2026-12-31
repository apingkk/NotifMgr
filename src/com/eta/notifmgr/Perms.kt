package com.eta.notifmgr

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast

/**
 * 权限项的唯一数据源：设置页「权限与后台」和引导页（OnboardActivity）都从这里取，
 * 加一项只改这里，两边自动同步（别再各写一份内联列表）。
 */
object Perms {
    /** 一项权限的状态与动作 */
    class Item(
        val key: String,
        /** 标题（设置页 / 引导页共用） */
        val title: String,
        /** 一句话说明（引导页用） */
        val desc: String,
        /** true 已就绪 / false 未设置 / null 系统查不了（要用户自己确认） */
        val ok: Boolean?,
        /** 按钮文案：「去开启」「去授权」「加白名单」「去设置」 */
        val actionText: String,
        /** 点按钮干什么（跳系统页 / 申请运行时权限） */
        val run: (Activity) -> Unit
    )

    /** 设置页副标题：已就绪 / 未设置 · 说明 */
    fun subText(it: Item): String = when (it.ok) {
        true -> "已就绪"
        false -> "未设置 · ${it.desc}"
        null -> "需手动确认 · ${it.desc}"
    }

    // ---------------- 状态检测 ----------------

    fun listenerGranted(c: Context): Boolean {
        val s = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: return false
        return s.contains(c.packageName)
    }

    fun postGranted(c: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 33)
            c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        else true

    fun ignoringBattery(c: Context): Boolean {
        val pm = c.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(c.packageName)
    }

    // ---------------- 动作 ----------------

    fun openListenerSettings(a: Activity) {
        try { a.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        catch (t: Throwable) { Toast.makeText(a, "打不开：$t", Toast.LENGTH_SHORT).show() }
    }

    /** 已授权 → 跳本应用的通知设置页；未授权 → 申请运行时权限 */
    fun requestPost(a: Activity) {
        if (!postGranted(a)) {
            if (Build.VERSION.SDK_INT >= 33) {
                a.requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), REQ_POST)
            }
            return
        }
        try {
            a.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, a.packageName))
        } catch (t: Throwable) { Toast.makeText(a, "打不开系统设置：$t", Toast.LENGTH_SHORT).show() }
    }

    fun requestBattery(a: Activity) {
        if (ignoringBattery(a)) {
            try { a.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            catch (_: Throwable) { }
            return
        }
        try {
            a.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData(Uri.parse("package:${a.packageName}")))
        } catch (t: Throwable) {
            try { a.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            catch (_: Throwable) { Toast.makeText(a, "打不开电池优化设置：$t", Toast.LENGTH_SHORT).show() }
        }
    }

    /** 系统不给查，只能跳到 Honor 的「应用启动管理」让用户自己确认 */
    fun openStartupManager(a: Activity) {
        val tries = listOf(
            Intent().setComponent(ComponentName(
                "com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity")),
            Intent("hihonor.intent.action.HSM_STARTUPAPP_MANAGER"),
            Intent().setComponent(ComponentName(
                "com.hihonor.systemmanager", "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity")),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:${a.packageName}"))
        )
        for (i in tries) {
            try { a.startActivity(i); return } catch (_: Throwable) { }
        }
        Toast.makeText(a, "打不开启动管理页，请到 设置 → 应用 → 应用启动管理 里手动改", Toast.LENGTH_SHORT).show()
    }

    const val REQ_POST = 3001

    // ---------------- 四项 ----------------

    fun items(c: Context): List<Item> = listOf(
        Item(
            key = "listener",
            title = "通知使用权",
            desc = "没有它收不到任何通知",
            ok = listenerGranted(c),
            actionText = "去开启",
            run = { a -> openListenerSettings(a) }
        ),
        Item(
            key = "post",
            title = "通知权限",
            desc = "没有它聚合常驻通知发不出来",
            ok = postGranted(c),
            actionText = "去授权",
            run = { a -> requestPost(a) }
        ),
        Item(
            key = "battery",
            title = "电池优化白名单",
            desc = "不加会被系统掐后台",
            ok = ignoringBattery(c),
            actionText = "加白名单",
            run = { a -> requestBattery(a) }
        ),
        Item(
            key = "startup",
            title = "自启动 / 后台运行",
            desc = "Honor 应用启动管理里设为手动管理：允许自启动、允许后台活动",
            ok = null,
            actionText = "去设置",
            run = { a -> openStartupManager(a) }
        )
    )
}
