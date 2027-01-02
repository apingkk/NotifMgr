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
    opts.add(Str.s(R.string.actions_001))
    opts.add(Str.s(R.string.actions_002))
    if (!chId.isNullOrEmpty()) {
        opts.add(if (hiddenNow) Str.s(R.string.actions_003) else Str.s(R.string.actions_004))
    }
    val desc = Str.s(R.string.actions_005)
    optionsDialog(title, opts, c, desc) { which ->
        when (which) {
            0 -> closeWithVerify(i, c, hiddenSaved = false, onChanged = onChanged)
            1 -> snoozeDialog(i, c, onChanged)
            else -> {
                if (chId.isNullOrEmpty()) return@optionsDialog
                if (hiddenNow) {
                    Hidden.remove(this, i.pkg, chId, i.userId)
                    Diag.d(this, "act unhide ${i.pkg}|$chId")
                    toast(Str.s(R.string.actions_006))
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
                            Str.s(R.string.actions_007),
                            Str.s(R.string.actions_008, i.pkg, chId) +
                                Str.s(R.string.actions_009) +
                                Str.s(R.string.actions_010) +
                                Str.s(R.string.actions_011) +
                                Str.s(R.string.actions_012),
                            Str.s(R.string.actions_013), c
                        ) { doHide() }
                        i.ongoing -> confirmDialog(
                            Str.s(R.string.actions_014),
                            Str.s(R.string.actions_015, i.pkg, chId) +
                                Str.s(R.string.actions_016) +
                                Str.s(R.string.actions_017) +
                                Str.s(R.string.actions_018) +
                                Str.s(R.string.actions_019),
                            Str.s(R.string.actions_020), c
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
                !ok -> toast(Str.s(R.string.actions_021))
                stillThere -> {
                    toast(if (hiddenSaved) Str.s(R.string.actions_022) else Str.s(R.string.actions_023))
                    optionsDialog(
                        Str.s(R.string.actions_024),
                        listOf(Str.s(R.string.actions_025), Str.s(R.string.actions_026, i.pkg)), c
                    ) { k ->
                        if (k == 0) openChannelSetting(i.pkg, i.channel) else forceStop(i.pkg)
                        onChanged()
                    }
                }
                else -> toast(if (hiddenSaved) Str.s(R.string.actions_027) else Str.s(R.string.actions_028))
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
            toast(if (r.ok) Str.s(R.string.actions_029, pkg) else Str.s(R.string.actions_030, err.take(80)))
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
    } catch (_: Throwable) { toast(Str.s(R.string.actions_031)) }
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
internal fun snoozeTypeNow(a: Activity, pkg: String, ch: String, chName: String, ms: Long, userId: Int = 0): Int =
    snoozeTypeUntil(a, pkg, ch, chName, System.currentTimeMillis() + ms, userId)

/** 按类型延时到指定时刻（自定义时间用）。返回延时的条数 */
internal fun snoozeTypeUntil(a: Activity, pkg: String, ch: String, chName: String, until: Long, userId: Int = 0): Int {
    val keys = ListenerService.items().filter { it.pkg == pkg && it.channel == ch && it.userId == userId }.map { it.key }
    val ms = (until - System.currentTimeMillis()).coerceAtLeast(1L)
    keys.forEach { ListenerService.snoozeKey(it, ms) }
    Snoozed.put(a, pkg, ch, until, chName, keys, userId)
    Diag.d(a, "act snooze-type ${RuleKey.of(pkg, ch, userId)} until=$until ms=$ms keys=${keys.size}")
    return keys.size
}

/**
 * 选一个「日期 + 时间」（到分钟）作为延时到期时刻；结果必须晚于现在，否则提示后不回调。
 * 先弹日期再弹时间，两步都是系统原生对话框。
 */
internal fun Activity.pickUntilThen(onPicked: (Long) -> Unit) {
    val now = Calendar.getInstance()
    val dp = android.app.DatePickerDialog(this, { _, y, m, d ->
        val tp = android.app.TimePickerDialog(this, { _, hh, mm ->
            val t = Calendar.getInstance()
            t.set(y, m, d, hh, mm, 0)
            t.set(Calendar.MILLISECOND, 0)
            val until = t.timeInMillis
            if (until <= System.currentTimeMillis()) toast(Str.s(R.string.misc_005)) else onPicked(until)
        }, now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), true)
        tp.show()
    }, now.get(Calendar.YEAR), now.get(Calendar.MONTH), now.get(Calendar.DAY_OF_MONTH))
    dp.datePicker.minDate = System.currentTimeMillis()
    dp.show()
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
        val opts = listOf(Str.s(R.string.actions_032), Str.s(R.string.actions_033), Str.s(R.string.actions_034), Str.s(R.string.actions_035), Str.s(R.string.actions_036), Str.s(R.string.actions_037), Str.s(R.string.actions_038), Str.s(R.string.actions_061))
        val custom = opts.size - 1
        optionsDialog(Str.s(R.string.actions_039), opts, c, Str.s(R.string.actions_040)) { which ->
            if (which == custom) {
                pickUntilThen { until ->
                    val ok = ListenerService.snoozeKey(i.key, until - System.currentTimeMillis())
                    Diag.d(this, "act snooze-key ${i.pkg}|- until=$until ok=$ok")
                    toast(if (ok) Str.s(R.string.actions_041, Hidden.fmtTime(until)) else Str.s(R.string.actions_042))
                    onChanged()
                }
                return@optionsDialog
            }
            val ms = if (which == 3) msUntilTomorrow9() else durMs(which)
            val ok = ListenerService.snoozeKey(i.key, ms)
            Diag.d(this, "act snooze-key ${i.pkg}|- ms=$ms ok=$ok")
            toast(if (ok) Str.s(R.string.actions_041, opts[which]) else Str.s(R.string.actions_042))
            onChanged()
        }
        return
    }
    val rule = Snoozed.get(this, i.pkg, chId, i.userId)
    val chName = ChanStore.chanName(this, i.pkg, chId, i.userId).takeIf { it.isNotEmpty() } ?: chId
    val names = listOf(Str.s(R.string.actions_043), Str.s(R.string.actions_044), Str.s(R.string.actions_045), Str.s(R.string.actions_046), Str.s(R.string.actions_047), Str.s(R.string.actions_048), Str.s(R.string.actions_049), Str.s(R.string.actions_050), Str.s(R.string.actions_061))
    val custom = names.size - 1
    val opts = ArrayList<String>()
    if (rule != null) opts.add(Str.s(R.string.actions_051))
    opts.addAll(names)
    val desc = if (rule != null) {
        Str.s(R.string.actions_052, chName, Hidden.fmtTime(rule.until)) +
            (if (rule.hits > 0) Str.s(R.string.actions_053, rule.hits) else "")
    } else Str.s(R.string.actions_054, chName)
    optionsDialog(Str.s(R.string.actions_055), opts, c, desc) { which ->
        val off = if (rule != null) 1 else 0
        if (rule != null && which == 0) { cancelTypeSnooze(i.pkg, chId, i.userId); onChanged(); return@optionsDialog }
        val k = which - off
        if (k == custom) {
            pickUntilThen { until ->
                val n = snoozeTypeUntil(this, i.pkg, chId, chName, until, i.userId)
                toast(Str.q(R.plurals.actions_057, n, Hidden.fmtTime(until), n))
                onChanged()
            }
            return@optionsDialog
        }
        val ms = if (k == 3) msUntilTomorrow9() else durMs(k)
        val until = now + ms
        val keys = ListenerService.items().filter { it.pkg == i.pkg && it.channel == chId && it.userId == i.userId }.map { it.key }
        keys.forEach { ListenerService.snoozeKey(it, ms) }
        Snoozed.put(this, i.pkg, chId, until, chName, keys, i.userId)
        Diag.d(this, "act snooze-type ${RuleKey.of(i.pkg, chId, i.userId)} idx=$k ms=$ms keys=${keys.size}")
        toast(
            if (k == names.size - 2) Str.s(R.string.actions_056)
            else Str.q(R.plurals.actions_057, keys.size, names[k], keys.size)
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
    toast(Str.s(R.string.actions_058) + if (back > 0) Str.q(R.plurals.actions_059, back, back) else Str.s(R.string.actions_060))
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
