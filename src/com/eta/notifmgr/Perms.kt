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
/** true 已开启 / false 未开启 / null 系统查不了（要用户自己确认） */
        val ok: Boolean?,
        /** 按钮文案：「去开启」「去授权」「加白名单」「去设置」 */
        val actionText: String,
        /** 点按钮干什么（跳系统页 / 申请运行时权限） */
        val run: (Activity) -> Unit
    )

    /** 设置页副标题：已开启 / 未开启 · 说明 */
    fun subText(it: Item): String = when (it.ok) {
        true -> Str.s(R.string.perms_001)
        false -> Str.s(R.string.perms_002, it.desc)
        null -> Str.s(R.string.perms_003, it.desc)
    }

    /**
     * 引导页顶部的一句状态（唯一判定入口）：
     * - 只有所有项都 `true` 才说「全部开启」；
     * - `null`（系统查不了、需手动确认）**不算已完成**，不能当就绪；
     * - 进度一律按实际完成数写，不能出现「已完成 3/4」却又说全部就绪。
     */
    fun summary(oks: List<Boolean?>): String = summaryOf(oks).text()

    /** 判定结果的分支（纯数据，JVM 单测直接断言它，不依赖文案语言） */
    enum class SumKind { ALL_ON, AUTO_OK_MANUAL, PROGRESS }

    data class Summary(val kind: SumKind, val total: Int, val done: Int, val todo: Int, val manual: Int) {
        fun text(): String = when (kind) {
            SumKind.ALL_ON -> Str.q(R.plurals.perms_004, total, total)
            SumKind.AUTO_OK_MANUAL -> Str.q(R.plurals.perms_005, manual, manual)
            SumKind.PROGRESS -> Str.q(R.plurals.perms_006, todo, todo, done, total)
        }
    }

    /**
     * 引导页顶部状态的判定（唯一入口）：
     * - 只有所有项都 `true` 才说「全部开启」；
     * - `null`（系统查不了、需手动确认）**不算已完成**，不能当就绪；
     * - 进度一律按实际完成数写，不能出现「已完成 3/4」却又说全部就绪。
     * - 全是 `null`（没有可自动检测的项）时走 PROGRESS，不说「自动检测项已通过」。
     */
    fun summaryOf(oks: List<Boolean?>): Summary {
        val n = oks.size
        val done = oks.count { it == true }
        val todo = n - done
        val manual = oks.count { it == null }
        val auto = n - manual            // 能自动检测的项数
        val kind = when {
            todo == 0 -> SumKind.ALL_ON
            auto > 0 && todo == manual -> SumKind.AUTO_OK_MANUAL
            else -> SumKind.PROGRESS
        }
        return Summary(kind, n, done, todo, manual)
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
        catch (_: Throwable) { Toast.makeText(a, Str.s(R.string.perms_007), Toast.LENGTH_SHORT).show() }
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
        } catch (_: Throwable) { Toast.makeText(a, Str.s(R.string.perms_008), Toast.LENGTH_SHORT).show() }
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
            catch (_: Throwable) { Toast.makeText(a, Str.s(R.string.perms_009), Toast.LENGTH_SHORT).show() }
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
        Toast.makeText(a, Str.s(R.string.perms_010), Toast.LENGTH_SHORT).show()
    }

    const val REQ_POST = 3001

    // ---------------- 四项 ----------------

    fun items(c: Context): List<Item> = listOf(
        Item(
            key = "listener",
            title = Str.s(R.string.perms_011),
            desc = Str.s(R.string.perms_012),
            ok = listenerGranted(c),
            actionText = Str.s(R.string.perms_013),
            run = { a -> openListenerSettings(a) }
        ),
        Item(
            key = "post",
            title = Str.s(R.string.perms_014),
            desc = Str.s(R.string.perms_015),
            ok = postGranted(c),
            actionText = Str.s(R.string.perms_016),
            run = { a -> requestPost(a) }
        ),
        Item(
            key = "battery",
            title = Str.s(R.string.perms_017),
            desc = Str.s(R.string.perms_018),
            ok = ignoringBattery(c),
            actionText = Str.s(R.string.perms_019),
            run = { a -> requestBattery(a) }
        ),
        Item(
            key = "startup",
            title = Str.s(R.string.perms_020),
            desc = Str.s(R.string.perms_021),
            ok = null,
            actionText = Str.s(R.string.perms_022),
            run = { a -> openStartupManager(a) }
        )
    )
}
