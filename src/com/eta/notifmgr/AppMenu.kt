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
        MenuEntry(R.drawable.ic_menu_trash, "回收站") {
            startActivity(Intent(this, TrashActivity::class.java))
        },
        MenuEntry(R.drawable.ic_menu_restore, "把收起的通知放回通知栏") { releaseHeldAll(onRefresh) },
        MenuEntry(R.drawable.ic_menu_clear, "只清空通知栏") { askClearRecorded(c, onRefresh) },
        MenuEntry(R.drawable.ic_menu_clear, "清空通知栏和全部记录") { askClearAll(c, onRefresh) },
    )
    val capture = listOf(
        MenuEntry(R.drawable.ic_menu_bell, "接管通知", switch = capOn) {
            val on = !Capture.enabled(this)
            Capture.setEnabled(this, on)
            tst(if (on) "已开启接管：通知栏只显示一条汇总通知" else "已关闭接管")
            onRefresh()
        },
        MenuEntry(R.drawable.ic_menu_tune, "已放行的应用和渠道") {
            // 白名单已并入「应用」页：直接跳到「已放行」筛选（应用卡片右侧开关就是放行）
            startActivity(Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_FILTER, "allowed")
                .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
            overridePendingTransition(0, 0)
            finish()
        },
    )
    val common = listOf(
        MenuEntry(R.drawable.ic_menu_add, "测试通知") { postTest() },
        MenuEntry(R.drawable.ic_menu_refresh, "重读渠道") { reloadChannels(onRefresh) },
        MenuEntry(R.drawable.ic_menu_run, "正在运行") {
            startActivity(Intent(this, RunningActivity::class.java))
        },
    )
    val connect = listOf(
        MenuEntry(R.drawable.ic_menu_bell, "通知使用权") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        },
        MenuEntry(R.drawable.ic_menu_link, "重连通知监听服务") {
            val ok = Foreground.rebind(this, force = true)
            tst(if (ok) "正在重新连接通知监听服务…" else "重连失败：请到系统「通知使用权」里关一次再开")
            onRefresh()
        },
        MenuEntry(R.drawable.ic_menu_battery, "电池优化") { requestIgnoreBatteryOpt() },
        MenuEntry(R.drawable.ic_menu_help, "权限引导") {
            startActivity(Intent(this, OnboardActivity::class.java))
        },
    )
    val other = listOf(
        MenuEntry(R.drawable.ic_menu_search, "按包名查看") {
            inputDialog("输入包名", "如 com.tencent.mm", c) { pk ->
                startActivity(Intent(this, ChannelsActivity::class.java).putExtra("pkg", pk))
            }
        },
        MenuEntry(R.drawable.ic_menu_help, "使用说明") { showHelp(c) },
        MenuEntry(R.drawable.ic_menu_info, "关于") {
            startActivity(Intent(this, AboutActivity::class.java))
        },
    )

    val sections: List<Pair<String, List<MenuEntry>>> = when (page) {
        MenuPage.MSG -> listOf(
            "通知" to notify, "接管" to capture, "连接" to connect, "常用" to common, "其它" to other)
        MenuPage.APPS -> listOf(
            "常用" to common, "接管" to capture, "通知" to notify, "连接" to connect, "其它" to other)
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
    if (pend.isEmpty()) { tst("没有已收起的通知"); return }
    var ok = 0
    pend.take(30).forEach { g ->
        if (ListenerService.releaseHeld(g.fkey)) {
            History.markReleased(this, g.key())
            ok++
        }
    }
    if (ok > 0) {
        val more = if (pend.size > 30) "（还有 ${pend.size - 30} 条，可再次点击放回）" else ""
        tst("已将 $ok 条通知放回通知栏$more")
    } else {
        tst("无法放回：通知监听服务未连接")
    }
    refresh()
}

/** 清空通知栏和全部记录：记录全部移入回收站（可恢复），并清空通知栏 */
fun Activity.askClearAll(c: M3, refresh: () -> Unit = {}) {
    val n = History.all(this).sumOf { it.count }
    if (n == 0) { tst("通知记录是空的"); return }
    confirmDialog("清空通知栏和全部记录？",
        "会把 $n 条通知记录移入回收站，并清空通知栏。\n" +
            "· 普通通知直接关闭；常驻通知会收起，24 小时后自动放回。\n" +
            "· 屏蔽规则、延时规则和放行设置不受影响。\n" +
            "· 移入回收站的记录可在回收站恢复（保留 ${History.trashDays(this)} 天）。",
        "清空", c) {
        val (moved, cancelled, held) = clearAllNow(this)
        refresh()
        val tail = when {
            held > 0 -> "；通知栏关闭 $cancelled 条、收起 $held 条常驻"
            cancelled > 0 -> "；通知栏关闭 $cancelled 条"
            else -> ""
        }
        tst("已把 $moved 条移入回收站$tail")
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
    if (n == 0) { tst("通知栏里没有通知"); return }
    confirmDialog("只清空通知栏？",
        "会关闭通知栏里当前的 $n 条通知；通知记录、屏蔽 / 延时规则和放行设置不受影响。\n" +
            "· 普通通知直接关闭。\n" +
            "· 常驻通知会收起，24 小时后自动放回；也可在菜单中手动放回。",
        "清空", c) {
        val (cancelled, held, failed) = clearShadeAndReset(this)
        refresh()
        val tail = when {
            held > 0 -> "，另有 $held 条常驻已收起"
            failed > 0 -> "，$failed 条失败"
            else -> ""
        }
        tst("已清除 $cancelled 条通知$tail")
    }
}

/** 重读渠道（后台读 dumpsys，主线程只回调） */
private var chansReloading = false

fun Activity.reloadChannels(refresh: () -> Unit = {}) {
    if (chansReloading) { tst("正在读取…"); return }
    chansReloading = true
    tst("正在重新读取渠道…")
    val app = applicationContext
    Thread {
        try { ChanStore.all(app, true) } catch (_: Throwable) { }
        runOnUiThread {
            chansReloading = false
            tst(if (ChanStore.suError.isEmpty()) "已重新读取渠道" else "读取通知渠道失败：${ChanStore.suError.take(80)}")
            refresh()
        }
    }.start()
}

/** 把本应用加进系统电池优化白名单 */
fun Activity.requestIgnoreBatteryOpt() {
    try {
        val pm = getSystemService(Activity.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            tst("本应用已在电池优化白名单里"); return
        }
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:$packageName")))
    } catch (t: Throwable) {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: Throwable) { tst("打不开电池优化设置：$t") }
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
    if (ok) doPostTest(act) else Toast.makeText(act, "没有通知权限，发不了测试通知", Toast.LENGTH_SHORT).show()
    return true
}

private fun doPostTest(act: Activity) {
    val nm = act.getSystemService(Activity.NOTIFICATION_SERVICE) as NotificationManager
    val ch = "test"
    nm.createNotificationChannel(NotificationChannel(ch, "测试", NotificationManager.IMPORTANCE_HIGH))
    val n = Notification.Builder(act, ch)
        .setSmallIcon(android.R.drawable.stat_notify_chat)
        .setContentTitle("测试通知 ${++testCount}")
        .setContentText("来自通知管理器自己")
        .setAutoCancel(true)
        .build()
    nm.notify(1000 + testCount, n)
    Diag.d(act, "test notification posted count=$testCount")
}

// ---------------- 使用说明 ----------------

/** 使用说明：重点解释「过夜后监听器未连接」的原因和处置 */
fun Activity.showHelp(c: M3) {
    val helpText = """
为什么过夜后会显示「通知监听服务未连接」？

• 手机厂商的省电策略（部分机型叫「应用清理 / 睡眠清理 / 智能省电」）会在深夜把后台进程杀掉。
  进程被杀后，系统的通知监听服务不会自动重新绑定，于是隔天打开应用看到的就是「未连接」，
  期间的通知也没有被记录。
• 本应用会在打开时 / 通知使用权已开但未连接时自动重连（Root / Shizuku 下是让系统重新走一遍
  绑定流程，一般几秒内就会显示「通知监听服务已连接」）；也可以点状态行或 ☰ →「重连通知监听服务」。
  普通模式只能自己去系统「通知使用权」里把开关关一次再打开。

想彻底减少被清理（推荐做一下）：

1. 系统设置 → 应用 → 应用启动管理 → 通知管理器 → 关闭「自动管理」→
   打开「允许自启动 / 允许关联启动 / 允许后台活动」（各家叫法不同）。
2. 最近任务里长按/下拉本应用的卡片 → 加锁（部分系统）。
3. 电池 → 更多电池设置 → 把本应用设为「不限制 / 允许后台高耗电」；
   或点 ☰ →「电池优化」把本应用加进去。
4. 通知使用权开关保持开启。
5. 设置 → 权限与后台 → 「后台常驻（前台服务）」保持开启（本应用会在通知栏常驻一条）。

三种动作分别做什么（渠道页长按 / 通知对话框里都能选到）：

• 关闭：只关闭当前这一条通知，常驻通知可能无法关闭。
• 延时：这个渠道的通知暂缓显示，之后该渠道新到的通知也会自动延后，到期自动恢复。
• 屏蔽：本机规则，之后这个渠道的通知会自动关闭；规则可在「回收站 → 屏蔽规则」取消，
  已经关闭的通知无法找回。

说明：系统没有给本应用后台豁免时，被厂商清理是正常的；能做的是常驻前台服务保活、被杀后自动重连，
以及在「权限引导」里把该开的权限都开齐。
""".trimIndent()
    val d = android.app.Dialog(this)
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(22), dp(24), dp(12))
        background = glassBg(c, 28)
    }
    box.addView(text("使用说明", c.onSurface, Typo.title, true))
    val body = text(helpText, c.onSurfaceVariant, Typo.caption).apply { setLineSpacing(0f, 1.25f) }
    box.addView(ScrollView(this).apply { addView(body) },
        lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(12) })
    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
    row.addView(button("知道了", Btn.TEXT, c) { d.dismiss() })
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
