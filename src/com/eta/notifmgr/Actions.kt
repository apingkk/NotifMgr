package com.eta.notifmgr

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import java.util.Calendar

/** 系统包：隐藏前多确认一次 */
private val SYSTEM_PKGS = setOf("android", "com.android.systemui", "com.android.settings")

/** 可能被系统强制显示 / 关掉会影响系统功能的渠道关键词（命中才多问一句，不做「可关 / 不可关」硬判定） */
private val RISKY_CH = listOf(
    "USB", "ACCESSIBILITY", "DEVICE_ADMIN", "safety_center", "FOREGROUND_SERVICE",
    "HEAVY_WEIGHT_APP", "AlertWindowNotification", "VPN", "SECURITY", "ACCOUNT"
)

/**
 * 单条通知的操作对话框。
 * 每个选项都标了执行方式：本应用只有「通知监听撤销」「本机隐藏规则」「跳系统设置」三种来源，比改渠道更保守。
 */
fun Activity.notifActions(i: ListenerService.Item, c: M3, onChanged: () -> Unit) {
    val title = if (i.title.isEmpty()) i.pkg else i.title
    val chId = i.channel
    val hiddenNow = !chId.isNullOrEmpty() && Hidden.contains(this, i.pkg, chId)
    val opts = ArrayList<String>()
    opts.add("关闭当前通知")
    opts.add("延时通知…")
    if (!chId.isNullOrEmpty()) {
        opts.add(if (hiddenNow) "取消隐藏此类" else "隐藏此类通知")
    }
    val desc = "关闭 / 延时 = 通知监听撤销（延时无回执）\n隐藏此类 = 本机规则，同渠道后续通知自动撤销"
    optionsDialog(title, opts, c, desc) { which ->
        when (which) {
            0 -> closeWithVerify(i, c, hiddenSaved = false, onChanged = onChanged)
            1 -> snoozeDialog(i, c, onChanged)
            else -> {
                if (chId.isNullOrEmpty()) return@optionsDialog
                if (hiddenNow) {
                    Hidden.remove(this, i.pkg, chId)
                    toast("已删除隐藏规则；后续通知会重新显示（已撤销的旧通知无法恢复）")
                    onChanged()
                } else {
                    val risky = i.pkg in SYSTEM_PKGS ||
                        RISKY_CH.any { chId.contains(it, ignoreCase = true) }
                    val doHide = {
                        Hidden.add(this, i.pkg, chId, ChanStore.chanName(this, i.pkg, chId), i.imp)
                        closeWithVerify(i, c, hiddenSaved = true, onChanged = onChanged)
                    }
                    if (risky) {
                        confirmDialog(
                            "隐藏系统通知？",
                            "目标：${i.pkg} / $chId\n\n" +
                                "该操作可能影响安全提示、调试状态、网络状态或系统功能。\n" +
                                "本应用只做两件事：撤销当前这条 + 以后同渠道到达时自动撤销，\n" +
                                "不修改渠道开关，也不保证系统强制通知不再出现。\n" +
                                "已撤销的通知无法找回。",
                            "继续隐藏", c
                        ) { doHide() }
                    } else doHide()
                }
            }
        }
    }
}

/**
 * 撤销当前通知并回读结果。
 * 撤销没有回执，所以 350ms 后查 activeNotifications：还在就说明系统拒绝了（常驻 / 前台服务通知），
 * 这时给出两条后续路径：去系统渠道设置 / 强行停止应用。
 */
private fun Activity.closeWithVerify(i: ListenerService.Item, c: M3, hiddenSaved: Boolean, onChanged: () -> Unit) {
    ListenerService.cancelVerified(i.key) { ok, stillThere ->
        runOnUiThread {
            when {
                !ok -> toast("撤销失败（监听器未连接？）")
                stillThere -> {
                    toast(if (hiddenSaved) "规则已保存；但当前这条系统未撤销" else "系统未撤销这条通知")
                    optionsDialog(
                        "通知仍然留在通知栏",
                        listOf("打开系统类别设置（关闭 / 降级该类别）", "强行停止 ${i.pkg}（会中断其功能）"), c
                    ) { k ->
                        if (k == 0) openChannelSetting(i.pkg, i.channel) else forceStop(i.pkg)
                        onChanged()
                    }
                }
                else -> toast(if (hiddenSaved) "规则已保存；当前这条已撤销" else "已关闭当前通知")
            }
            onChanged()
        }
    }
}

private fun Activity.forceStop(pkg: String) {
    Thread {
        Sh.run(this, "am force-stop $pkg", 8000)
        val err = Sh.lastErr
        runOnUiThread {
            toast(if (err.isEmpty()) "已请求强行停止 $pkg" else "强行停止失败：${err.take(80)}")
        }
    }.start()
}

private fun Activity.openChannelSetting(pkg: String, ch: String?) {
    if (ch.isNullOrEmpty()) return
    try {
        startActivity(
            Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                .putExtra(Settings.EXTRA_CHANNEL_ID, ch)
        )
    } catch (t: Throwable) { toast("打不开系统类别设置：$t") }
}

private fun Activity.snoozeDialog(i: ListenerService.Item, c: M3, onChanged: () -> Unit) {
    val opts = listOf("15 分钟", "1 小时", "4 小时", "明天 9 点", "9999 分钟（约 7 天）")
    optionsDialog("延时通知", opts, c, "交给系统接管，无法回读是否生效") { which ->
        val ms = when (which) {
            0 -> 15 * 60_000L
            1 -> 60 * 60_000L
            2 -> 4 * 60 * 60_000L
            3 -> msUntilTomorrow9()
            else -> 9999 * 60_000L
        }
        val ok = ListenerService.snoozeKey(i.key, ms)
        toast(if (ok) "已请求延时：${opts[which]}" else "延时失败（监听器未连接？）")
        onChanged()
    }
}

private fun msUntilTomorrow9(): Long {
    val now = Calendar.getInstance()
    val t = now.clone() as Calendar
    t.set(Calendar.HOUR_OF_DAY, 9)
    t.set(Calendar.MINUTE, 0)
    t.set(Calendar.SECOND, 0)
    t.set(Calendar.MILLISECOND, 0)
    if (!t.after(now)) t.add(Calendar.DAY_OF_YEAR, 1)
    return t.timeInMillis - now.timeInMillis
}

private fun Activity.toast(s: String) {
    Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
}
