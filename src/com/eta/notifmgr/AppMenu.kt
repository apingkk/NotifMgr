package com.eta.notifmgr

import android.app.Activity
import android.content.Context
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

/**
 * 全应用唯一的一份菜单目录：消息页、应用页（以及以后的页面）共用同一张卡片。
 *
 * - 目录固定 5 组：通知 / 接管 / 常用 / 连接 / 其它，所有页面条目与文字完全一致
 * - 只是按来源页面调整组的先后（消息页把「通知」放最前，应用页把「常用」放最前）
 * - 动作实现也都在这里（顶层函数），页面只负责传 onRefresh 回调
 */
enum class MenuPage { MSG, APPS }

/** 合并后的菜单入口：页面只需一行 `appMenu(anchor, c, MenuPage.MSG) { forceRefresh() }` */
fun Activity.appMenu(
    anchor: View,
    c: M3,
    page: MenuPage,
    onRefresh: () -> Unit = {}
) {
    val capOn = Capture.enabled(this)

    val notify = listOf(
        MenuEntry(R.drawable.ic_menu_trash, Str.s(R.string.menu_001)) {
            startActivity(Intent(this, TrashActivity::class.java))
        },
        MenuEntry(R.drawable.ic_menu_restore, Str.s(R.string.menu_002)) { releaseHeldAll(onRefresh) },
        MenuEntry(R.drawable.ic_menu_clear, Str.s(R.string.menu_003)) { askClearRecorded(c, onRefresh) },
        MenuEntry(R.drawable.ic_menu_clear, Str.s(R.string.menu_004)) { askClearAll(c, onRefresh) },
    )
    val capture = listOf(
        MenuEntry(R.drawable.ic_menu_bell, Str.s(R.string.menu_005), switch = capOn) {
            val on = !Capture.enabled(this)
            Capture.setEnabled(this, on)
            tst(if (on) Str.s(R.string.menu_006) else Str.s(R.string.menu_007))
            onRefresh()
        },
        MenuEntry(R.drawable.ic_menu_tune, Str.s(R.string.menu_008)) {
            // 白名单已并入「应用」页：直接跳到「已放行」筛选（应用卡片右侧开关就是放行）
            startActivity(Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_FILTER, "allowed")
                .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
            overridePendingTransition(0, 0)
            finish()
        },
    )
    val common = listOf(
        MenuEntry(R.drawable.ic_menu_add, Str.s(R.string.menu_009)) { postTest() },
        MenuEntry(R.drawable.ic_menu_refresh, Str.s(R.string.menu_010)) { reloadChannels(onRefresh) },
        MenuEntry(R.drawable.ic_menu_run, Str.s(R.string.menu_011)) {
            startActivity(Intent(this, RunningActivity::class.java))
        },
    )
    val connect = listOf(
        MenuEntry(R.drawable.ic_menu_bell, Str.s(R.string.menu_012)) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        },
        MenuEntry(R.drawable.ic_menu_link, Str.s(R.string.menu_013)) {
            val ok = Foreground.rebind(this, force = true)
            tst(if (ok) Str.s(R.string.menu_014) else Str.s(R.string.menu_015))
            onRefresh()
        },
        MenuEntry(R.drawable.ic_menu_battery, Str.s(R.string.menu_016)) { requestIgnoreBatteryOpt() },
        MenuEntry(R.drawable.ic_menu_help, Str.s(R.string.menu_017)) {
            startActivity(Intent(this, OnboardActivity::class.java))
        },
    )
    val other = listOf(
        MenuEntry(R.drawable.ic_menu_search, Str.s(R.string.menu_018)) {
            inputDialog(Str.s(R.string.menu_019), Str.s(R.string.menu_020), c) { pk ->
                startActivity(Intent(this, ChannelsActivity::class.java).putExtra("pkg", pk))
            }
        },
        MenuEntry(R.drawable.ic_menu_help, Str.s(R.string.menu_021)) { showHelp(c) },
        MenuEntry(R.drawable.ic_menu_info, Str.s(R.string.menu_022)) {
            startActivity(Intent(this, AboutActivity::class.java))
        },
    )

    val sections: List<Pair<String, List<MenuEntry>>> = when (page) {
        MenuPage.MSG -> listOf(
            Str.s(R.string.menu_023) to notify, Str.s(R.string.menu_024) to capture, Str.s(R.string.menu_025) to connect, Str.s(R.string.menu_026) to common, Str.s(R.string.menu_027) to other)
        MenuPage.APPS -> listOf(
            Str.s(R.string.menu_028) to common, Str.s(R.string.menu_029) to capture, Str.s(R.string.menu_030) to notify, Str.s(R.string.menu_031) to connect, Str.s(R.string.menu_032) to other)
    }
    val entries = sections.flatMap { (title, items) ->
        items.mapIndexed { i, e -> if (i == 0) e.copy(group = title) else e }
    }
    menuPopup(anchor, c, entries)
}

// ---------------- 动作实现（各页面共用） ----------------

private fun Activity.tst(s: String) {
    Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}

/** 把还收起的常驻通知放回通知栏：snooze(key, 1) → 原通知立刻回来；一次最多 30 条 */
fun Activity.releaseHeldAll(refresh: () -> Unit = {}) {
    val pend = History.pendingRelease(this, includeOngoing = true)
    if (pend.isEmpty()) { tst(Str.s(R.string.menu_033)); return }
    var ok = 0
    pend.take(30).forEach { g ->
        if (ListenerService.releaseHeld(g.fkey)) {
            History.markReleased(this, g.key())
            ok++
        }
    }
    if (ok > 0) {
        val more = if (pend.size > 30) Str.s(R.string.menu_034, pend.size - 30) else ""
        tst(Str.q(R.plurals.menu_035, ok, ok, more))
    } else {
        tst(Str.s(R.string.menu_036))
    }
    refresh()
}

/** 清空通知栏和全部记录：记录全部移入回收站（可恢复），并清空通知栏 */
fun Activity.askClearAll(c: M3, refresh: () -> Unit = {}) {
    val n = History.all(this).sumOf { it.count }
    if (n == 0) { tst(Str.s(R.string.menu_037)); return }
    confirmDialog(Str.s(R.string.menu_038),
        Str.q(R.plurals.menu_039, n, n) +
            Str.s(R.string.menu_040) +
            Str.s(R.string.menu_041) +
            Str.q(R.plurals.menu_042, History.trashDays(this), History.trashDays(this)),
        Str.s(R.string.menu_043), c) {
        val (moved, cancelled, held) = clearAllNow(this)
        refresh()
        val tail = when {
            held > 0 -> Str.s(R.string.menu_044, cancelled, held)
            cancelled > 0 -> Str.s(R.string.menu_045, cancelled)
            else -> ""
        }
        tst(Str.s(R.string.menu_046, moved, tail))
    }
}

/** 清空通知栏（普通撤销 / 常驻收纳），并把本应用实时列表和聚合计数归零。返回 (撤销数, 收纳数, 失败数) */
fun clearShadeAndReset(c: Context): Triple<Int, Int, Int> {
    val r = ListenerService.clearShade()
    ListenerService.clear()
    try { Capture.resetCount(c) } catch (_: Throwable) { }
    return r
}

/**
 * 立即执行「清除全部通知」：历史全进回收站 + 清空通知栏 + 计数归零。
 * 面板里的清除按钮和通知上的「清除全部」动作都走这里。返回 (移入条数, 撤销数, 收纳数)
 */
fun clearAllNow(c: Context): Triple<Int, Int, Int> {
    val moved = History.moveAllToTrash(c)
    val (cancelled, held, _) = clearShadeAndReset(c)
    return Triple(moved, cancelled, held)
}

/** 只清空通知栏（本应用内存里的实时列表，不碰历史文件）：先确认，并说明不会动记录与规则 */
fun Activity.askClearRecorded(c: M3, refresh: () -> Unit = {}) {
    val n = ListenerService.items().size
    if (n == 0) { tst(Str.s(R.string.menu_047)); return }
    confirmDialog(Str.s(R.string.menu_048),
        Str.q(R.plurals.menu_049, n, n) +
            Str.s(R.string.menu_050) +
            Str.s(R.string.menu_051),
        Str.s(R.string.menu_052), c) {
        val (cancelled, held, failed) = clearShadeAndReset(this)
        refresh()
        val tail = when {
            held > 0 -> Str.s(R.string.menu_053, held)
            failed > 0 -> Str.s(R.string.menu_054, failed)
            else -> ""
        }
        tst(Str.q(R.plurals.menu_055, cancelled, cancelled, tail))
    }
}

/** 重读渠道（后台读 dumpsys，主线程只回调） */
private var chansReloading = false

fun Activity.reloadChannels(refresh: () -> Unit = {}) {
    if (chansReloading) { tst(Str.s(R.string.menu_056)); return }
    chansReloading = true
    tst(Str.s(R.string.menu_057))
    val app = applicationContext
    Thread {
        try { ChanStore.all(app, true) } catch (_: Throwable) { }
        runOnUiThread {
            chansReloading = false
            tst(if (ChanStore.suError.isEmpty()) Str.s(R.string.menu_058) else Str.s(R.string.menu_059, ChanStore.suError.take(80)))
            refresh()
        }
    }.start()
}

/** 把本应用加进系统电池优化白名单 */
fun Activity.requestIgnoreBatteryOpt() {
    try {
        val pm = getSystemService(Activity.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            tst(Str.s(R.string.menu_060)); return
        }
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:$packageName")))
    } catch (t: Throwable) {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: Throwable) { tst(Str.s(R.string.menu_061, t)) }
    }
}

// ---------------- 测试通知（含 POST_NOTIFICATIONS 授权） ----------------

private const val REQ_TEST_NOTIFY = 1002
private var pendingTest = false
private var testCount = 0

/** 发测试通知：Android 13+ 需要 POST_NOTIFICATIONS 运行时权限，没授权就先申请 */
fun Activity.postTest() {
    if (Build.VERSION.SDK_INT >= 33 &&
        checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
        pendingTest = true
        requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), REQ_TEST_NOTIFY)
        return
    }
    doPostTest(this)
}

/**
 * 权限回调：各 Activity 的 onRequestPermissionsResult 里调一次。
 * 返回 true 表示这次请求是发测试通知触发的（已处理）。
 */
fun handleTestPermissionResult(act: Activity, requestCode: Int, grantResults: IntArray): Boolean {
    if (requestCode != REQ_TEST_NOTIFY || !pendingTest) return false
    pendingTest = false
    val ok = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
    Diag.d(act, "POST_NOTIFICATIONS granted=$ok")
    if (ok) doPostTest(act) else Toast.makeText(act, Str.s(R.string.menu_062), Toast.LENGTH_SHORT).show()
    return true
}

private fun doPostTest(act: Activity) {
    val nm = act.getSystemService(Activity.NOTIFICATION_SERVICE) as NotificationManager
    val ch = "test"
    nm.createNotificationChannel(NotificationChannel(ch, Str.s(R.string.menu_063), NotificationManager.IMPORTANCE_HIGH))
    val n = Notification.Builder(act, ch)
        .setSmallIcon(android.R.drawable.stat_notify_chat)
        .setContentTitle(Str.s(R.string.menu_064, ++testCount))
        .setContentText(Str.s(R.string.menu_065))
        .setAutoCancel(true)
        .build()
    nm.notify(1000 + testCount, n)
    Diag.d(act, "test notification posted count=$testCount")
}

// ---------------- 使用说明 ----------------

/** 使用说明：重点解释「过夜后监听器未连接」的原因和处置 */
fun Activity.showHelp(c: M3) {
    val helpText = Str.s(R.string.menu_066).trimIndent()
    val d = android.app.Dialog(this)
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(22), dp(24), dp(12))
        background = glassBg(c, 28)
    }
    box.addView(text(Str.s(R.string.menu_067), c.onSurface, Typo.title, true))
    val body = text(helpText, c.onSurfaceVariant, Typo.caption).apply { setLineSpacing(0f, 1.25f) }
    box.addView(ScrollView(this).apply { addView(body) },
        lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(12) })
    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
    row.addView(button(Str.s(R.string.menu_068), Btn.TEXT, c) { d.dismiss() })
    box.addView(row, lp().apply { topMargin = dp(6) })
    d.setContentView(box)
    d.window?.let { w ->
        w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        w.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(),
            (resources.displayMetrics.heightPixels * 0.72f).toInt())
        w.setGravity(Gravity.CENTER)
        w.setDimAmount(0.20f)
        applyWindowBlur(w, 30)
    }
    d.show()
}
