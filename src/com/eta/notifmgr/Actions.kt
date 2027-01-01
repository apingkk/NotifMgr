package com.eta.notifmgr

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import com.eta.notifmgr.priv.Privilege
import java.util.Calendar

/** 系统包：隐藏 / 强行停止前多确认一次 */
internal val SYSTEM_PKGS = setOf("android", "com.android.systemui", "com.android.settings")

/** 可能被系统强制显示 / 关掉会影响系统功能的渠道关键词（命中才多问一句，不做「可关 / 不可关」硬判定） */
internal val RISKY_CH = listOf(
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
    val hiddenNow = !chId.isNullOrEmpty() && Hidden.contains(this, i.pkg, chId, i.userId)
    val opts = ArrayList<String>()
    opts.add("关闭当前通知")
    opts.add("延时这个渠道…")
    if (!chId.isNullOrEmpty()) {
        opts.add(if (hiddenNow) "取消屏蔽这个渠道" else "屏蔽这个渠道")
    }
    val desc = "关闭 = 只关掉这一条通知；常驻通知可能关不掉\n延时 = 这个渠道的通知一起延后，之后新到的也自动延后，到期自动恢复\n屏蔽 = 本机规则，之后这个渠道的通知会自动关闭"
    optionsDialog(title, opts, c, desc) { which ->
        when (which) {
            0 -> closeWithVerify(i, c, hiddenSaved = false, onChanged = onChanged)
            1 -> snoozeDialog(i, c, onChanged)
            else -> {
                if (chId.isNullOrEmpty()) return@optionsDialog
                if (hiddenNow) {
                    Hidden.remove(this, i.pkg, chId, i.userId)
                    Diag.d(this, "act unhide ${i.pkg}|$chId")
                    toast("已取消屏蔽；之后这个渠道的通知会重新显示。已经关闭的通知无法找回。")
                    onChanged()
                } else {
                    val risky = i.pkg in SYSTEM_PKGS ||
                        RISKY_CH.any { chId.contains(it, ignoreCase = true) }
                    val doHide = {
                        Diag.d(this, "act hide ${i.pkg}|$chId risky=$risky ongoing=${i.ongoing}")
                        Hidden.add(this, i.pkg, chId, ChanStore.chanName(this, i.pkg, chId, i.userId), i.imp, i.userId)
                        // 与「延时此类型」对齐：同渠道当前还在通知栏里的其它通知也一并撤销（常驻的跳过，系统会拒）
                        ListenerService.items()
                            .filter { it.pkg == i.pkg && it.channel == chId && it.userId == i.userId && it.key != i.key && !it.ongoing }
                            .forEach { other -> ListenerService.cancelKey(other.key) }
                        closeWithVerify(i, c, hiddenSaved = true, onChanged = onChanged)
                    }
                    when {
                        risky -> confirmDialog(
                            "屏蔽系统渠道的通知？",
                            "目标：${i.pkg} / $chId\n\n" +
                                "该操作可能影响安全提示、调试状态、网络状态或系统功能。\n" +
                                "本应用只做两件事：关闭当前这条 + 以后同渠道到达时自动关闭，\n" +
                                "不修改渠道开关，也不保证系统强制通知不再出现。\n" +
                                "已经关闭的通知无法找回。",
                            "仍要屏蔽", c
                        ) { doHide() }
                        i.ongoing -> confirmDialog(
                            "这条是常驻通知",
                            "目标：${i.pkg} / $chId\n\n" +
                                "这条通知带常驻标记（如前台服务通知），系统通常会拒绝关闭，\n" +
                                "所以屏蔽规则对当前这条基本不生效（命中也不会再记次数）。\n" +
                                "规则保存后，对以后同渠道的普通通知仍然有效。\n\n" +
                                "要彻底关掉这个渠道，请到系统渠道设置里处理。",
                            "仍然保存规则", c
                        ) { doHide() }
                        else -> doHide()
                    }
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
    val diagTarget = "${i.pkg}|${i.channel ?: "-"}"
    ListenerService.cancelVerified(i.key) { ok, stillThere ->
        runOnUiThread {
            Diag.d(this, "act close $diagTarget ok=$ok stillThere=$stillThere hiddenSaved=$hiddenSaved")
            when {
                !ok -> toast("关闭失败：通知监听服务未连接")
                stillThere -> {
                    toast(if (hiddenSaved) "规则已保存；但当前这条系统不允许关闭" else "系统不允许关闭这条通知")
                    optionsDialog(
                        "通知仍然留在通知栏",
                        listOf("打开系统渠道设置（关闭 / 降级该渠道）", "强行停止 ${i.pkg}（会中断其功能）"), c
                    ) { k ->
                        if (k == 0) openChannelSetting(i.pkg, i.channel) else forceStop(i.pkg)
                        onChanged()
                    }
                }
                else -> toast(if (hiddenSaved) "规则已保存；当前这条已关闭" else "已关闭当前通知")
            }
            onChanged()
        }
    }
}

private fun Activity.forceStop(pkg: String) {
    Thread {
        val r = Privilege.of(this).exec("am force-stop $pkg", 8000)
        val err = r.errOrEmpty()
        runOnUiThread {
            toast(if (r.ok) "已强行停止 $pkg" else "强行停止失败：${err.take(80)}")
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
    } catch (_: Throwable) { toast("无法打开系统渠道设置，请手动进入 系统设置 → 通知。") }
}

/** 永久：系统对 snooze 时长没有上限（实测 10 年也接受），这里就按 10 年算 */
internal const val PERMANENT_MS = 315360000000L
/** 延时档位（渠道页长按菜单的快捷档） */
internal const val MS_1H = 60 * 60_000L
internal const val MS_1D = 24 * 60 * 60_000L
internal const val MS_30D = 30 * 24 * 60 * 60_000L

/**
 * 屏蔽某类型（本机隐藏规则），三件事一起做：
 * 写 Hidden 规则 → 撤掉通知栏里还在显示的同类（常驻跳过）→ 把还压着的同类 key 撤掉 → 历史同类记录移入回收站。
 * 返回移入回收站的记录组数。Channel页长按菜单与消息页左滑「屏蔽」共用。
 */
internal fun hideTypeNow(a: Activity, pkg: String, ch: String, userId: Int, chName: String, imp: Int): Int {
    Hidden.add(a, pkg, ch, chName, imp, userId)
    Diag.d(a, "act hide-type $pkg|$ch${if (userId != 0) "|u$userId" else ""}")
    ListenerService.items()
        .filter { it.pkg == pkg && it.channel == ch && it.userId == userId && !it.ongoing }
        .forEach { ListenerService.cancelKey(it.key) }
    History.all(a)
        .filter { it.pkg == pkg && it.channel == ch && it.userId == userId && it.fkey.isNotEmpty() && it.relTs == 0L }
        .forEach { try { ListenerService.cancelKey(it.fkey) } catch (_: Throwable) { } }
    return History.moveChannelToTrash(a, pkg, ch, userId)
}

/** 按类型延时：先把通知栏里这个类型当前的通知延后，再写规则（之后同类型新通知到达也会自动延时）。返回延时的条数 */
internal fun snoozeTypeNow(a: Activity, pkg: String, ch: String, chName: String, ms: Long, userId: Int = 0): Int {
    val keys = ListenerService.items().filter { it.pkg == pkg && it.channel == ch && it.userId == userId }.map { it.key }
    keys.forEach { ListenerService.snoozeKey(it, ms) }
    Snoozed.put(a, pkg, ch, System.currentTimeMillis() + ms, chName, keys, userId)
    Diag.d(a, "act snooze-type ${RuleKey.of(pkg, ch, userId)} ms=$ms keys=${keys.size}")
    return keys.size
}

/** 取消某类型的延时：删规则 + 把当时被延时的通知用极短 snooze 拉回来，返回拉回条数 */
internal fun cancelSnoozeTypeNow(a: Activity, pkg: String, ch: String, userId: Int = 0): Int {
    Diag.d(a, "act unsnooze-type ${RuleKey.of(pkg, ch, userId)}")
    val r = Snoozed.remove(a, pkg, ch, userId)
    var back = 0
    (r?.keys ?: emptyList()).forEach { k -> if (ListenerService.unsnoozeKey(k)) back++ }
    return back
}

/**
 * 延时通知 —— 按「通知类型」（包名 + 渠道）生效：
 * 当前同类型的所有通知一起延时，之后同类型的新通知到达也会自动延时，直到到期。
 * 没有渠道 ID 的旧式通知只能单条延时。
 */
private fun Activity.snoozeDialog(i: ListenerService.Item, c: M3, onChanged: () -> Unit) {
    val chId = i.channel
    val now = System.currentTimeMillis()
    if (chId.isNullOrEmpty()) {
        // 没有渠道：退化为单条
        val opts = listOf("15 分钟", "1 小时", "4 小时", "明天 9 点", "1 天", "7 天", "30 天")
        optionsDialog("延时这条通知", opts, c, "这个通知没有渠道，只能单条延时") { which ->
            val ms = if (which == 3) msUntilTomorrow9() else durMs(which)
            val ok = ListenerService.snoozeKey(i.key, ms)
            Diag.d(this, "act snooze-key ${i.pkg}|- ms=$ms ok=$ok")
            toast(if (ok) "已延时 ${opts[which]}" else "延时失败：通知监听服务未连接")
            onChanged()
        }
        return
    }
    val rule = Snoozed.get(this, i.pkg, chId, i.userId)
    val chName = ChanStore.chanName(this, i.pkg, chId, i.userId).takeIf { it.isNotEmpty() } ?: chId
    val names = listOf("15 分钟", "1 小时", "4 小时", "明天 9 点", "1 天", "7 天", "30 天", "永久（手动取消）")
    val opts = ArrayList<String>()
    if (rule != null) opts.add("取消延时（恢复这个渠道）")
    opts.addAll(names)
    val desc = if (rule != null) {
        "渠道：$chName\n正在延时中，到 ${Hidden.fmtTime(rule.until)} 自动恢复" +
            (if (rule.hits > 0) " · 已自动延时 ${rule.hits} 次" else "")
    } else "渠道：$chName\n该渠道一起延时，之后的新通知也会自动延时；到期自动恢复"
    optionsDialog("延时这个渠道", opts, c, desc) { which ->
        val off = if (rule != null) 1 else 0
        if (rule != null && which == 0) { cancelTypeSnooze(i.pkg, chId, i.userId); onChanged(); return@optionsDialog }
        val k = which - off
        val ms = if (k == 3) msUntilTomorrow9() else durMs(k)
        val until = now + ms
        val keys = ListenerService.items().filter { it.pkg == i.pkg && it.channel == chId && it.userId == i.userId }.map { it.key }
        keys.forEach { ListenerService.snoozeKey(it, ms) }
        Snoozed.put(this, i.pkg, chId, until, chName, keys, i.userId)
        Diag.d(this, "act snooze-type ${RuleKey.of(i.pkg, chId, i.userId)} idx=$k ms=$ms keys=${keys.size}")
        toast(
            if (k == names.size - 1) "已永久延时这个渠道（可在「回收站 → 延时规则」取消）"
            else "已延时这个渠道：${names[k]}（${keys.size} 条）"
        )
        onChanged()
    }
}

/** 延时档位：0 15分 / 1 1时 / 2 4时 / 3 明天9点（返回 0，由调用方换算）/ 4 1天 / 5 7天 / 6 30天 / 7 永久 */
private fun durMs(idx: Int): Long = when (idx) {
    0 -> 15 * 60_000L
    1 -> 60 * 60_000L
    2 -> 4 * 60 * 60_000L
    3 -> 0L
    4 -> 24 * 60 * 60_000L
    5 -> 7 * 24 * 60 * 60_000L
    6 -> 30 * 24 * 60 * 60_000L
    else -> PERMANENT_MS
}

/** 取消某类型的延时：删规则 + 把当时被延时的通知用极短 snooze 拉回来 */
private fun Activity.cancelTypeSnooze(pkg: String, chId: String, userId: Int = 0) {
    Diag.d(this, "act unsnooze-type ${RuleKey.of(pkg, chId, userId)}")
    val r = Snoozed.remove(this, pkg, chId, userId)
    val keys = r?.keys ?: emptyList()
    var back = 0
    keys.forEach { k -> if (ListenerService.unsnoozeKey(k)) back++ }
    toast("已取消这个渠道的延时" + if (back > 0) "，$back 条通知已放回" else "（没有正在延时的通知）")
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
