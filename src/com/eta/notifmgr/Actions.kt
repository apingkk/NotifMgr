package com.eta.notifmgr

import android.app.Activity
import android.widget.Toast
import java.util.Calendar

/** 单条通知的操作对话框：关闭当前 / 延时 / 隐藏此类（同渠道以后自动撤销） */
fun Activity.notifActions(i: ListenerService.Item, c: M3, onChanged: () -> Unit) {
    val title = if (i.title.isEmpty()) i.pkg else i.title
    val chId = i.channel
    val hiddenNow = !chId.isNullOrEmpty() && Hidden.contains(this, i.pkg, chId)
    val opts = ArrayList<String>()
    opts.add("关闭当前通知")
    opts.add("延时通知…")
    if (!chId.isNullOrEmpty()) {
        opts.add(if (hiddenNow) "取消隐藏此类通知" else "隐藏此类通知（同渠道以后自动隐藏）")
    }
    optionsDialog(title, opts, c) { which ->
        when (which) {
            0 -> {
                val ok = ListenerService.cancelKey(i.key)
                toast(if (ok) "已关闭当前通知" else "关闭失败（监听器未连接？）")
                onChanged()
            }
            1 -> snoozeDialog(i, c, onChanged)
            else -> {
                if (!chId.isNullOrEmpty()) {
                    if (hiddenNow) {
                        Hidden.remove(this, i.pkg, chId)
                        toast("已取消隐藏 ${i.pkg} / $chId")
                    } else {
                        Hidden.add(this, i.pkg, chId)
                        ListenerService.cancelKey(i.key)
                        toast("已隐藏 ${i.pkg} / $chId")
                    }
                    onChanged()
                }
            }
        }
    }
}

private fun Activity.snoozeDialog(i: ListenerService.Item, c: M3, onChanged: () -> Unit) {
    val opts = listOf("15 分钟", "1 小时", "4 小时", "明天 9 点")
    optionsDialog("延时通知", opts, c) { which ->
        val ms = when (which) {
            0 -> 15 * 60_000L
            1 -> 60 * 60_000L
            2 -> 4 * 60 * 60_000L
            else -> msUntilTomorrow9()
        }
        val ok = ListenerService.snoozeKey(i.key, ms)
        toast(if (ok) "已延时：${opts[which]}" else "延时失败（监听器未连接？）")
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
