package com.eta.notifmgr

import android.content.Context
import android.provider.Settings
import com.eta.notifmgr.priv.Privilege

/**
 * 一项检查。level：OK 全好 / WARN 能用但受限 / FAIL 用不了。
 * hint 是给界面用的一句话处理建议（可为空）。
 */
data class CheckItem(
    val name: String,
    val level: Int,
    val detail: String,
    val hint: String = "",
    /** 稳定的机器键（如 "granted"）：判断用，别拿本地化后的 name 去比较 */
    val key: String = ""
)

/**
 * 状态自检：确认「现在这些状态是不是真的」。
 * 监听器是否连着、权限方式是否还能用、渠道能不能读到、系统给监听器的类型过滤（types）实际是多少。
 * 都是只读操作；Root / Shizuku 模式下会跑两条 shell（dumpsys + abx2xml），放后台线程调用。
 */
object SelfCheck {
    /** 通知使用权这项的稳定键（设置页靠它决定点提示去跳系统设置） */
    const val KEY_GRANTED = "granted"

    const val OK = 0
    const val WARN = 1
    const val FAIL = 2

    /** 一次自检的完整结果：状态卡用 summary 那几行，自检详情用 items */
    class Report(
        val items: List<CheckItem>,
        val granted: Boolean,
        val connected: Boolean,
        val mode: Mode?,
        val modeOk: Boolean,
        /** Sh.status(c) 的原文（后台线程已算好；界面直接用，别再在主线程调 Sh.status） */
        val modeText: String = "",
        val apps: Int,
        val channels: Int,
        val types: Int?,     // null = 没读到（普通模式 / 读失败）
        val hidden: Int,
        val snooze: Int
    ) {
        val failCount: Int get() = items.count { it.level == FAIL }
        val warnCount: Int get() = items.count { it.level == WARN }

        /** 状态卡标题 */
        val title: String
            get() = when {
                failCount > 0 -> Str.q(R.plurals.check_001, failCount, failCount)
                warnCount > 0 -> Str.s(R.string.check_002, warnCount)
                else -> Str.s(R.string.check_003)
            }

        val level: Int
            get() = when {
                failCount > 0 -> FAIL
                warnCount > 0 -> WARN
                else -> OK
            }
    }

    fun run(c: Context): Report {
        val items = ArrayList<CheckItem>()

        val granted = (Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: "")
            .contains(c.packageName)
        items.add(
            if (granted) CheckItem(Str.s(R.string.check_004), OK, Str.s(R.string.check_005), key = KEY_GRANTED)
            else CheckItem(Str.s(R.string.check_006), FAIL, Str.s(R.string.check_007), Str.s(R.string.check_008), KEY_GRANTED)
        )

        val conn = ListenerService.connected
        items.add(
            if (conn) CheckItem(Str.s(R.string.check_009), OK, Str.s(R.string.check_010))
            else CheckItem(Str.s(R.string.check_011), FAIL, Str.s(R.string.check_012), Str.s(R.string.check_013))
        )

        val mode = Sh.mode(c)
        val st = Sh.status(c)
        val modeOk = Sh.usable(c)
        items.add(when {
            mode == null -> CheckItem(Str.s(R.string.check_015), FAIL, Str.s(R.string.check_016), Str.s(R.string.check_017))
            mode == Mode.NORMAL -> CheckItem(Str.s(R.string.check_018), WARN, Str.s(R.string.check_019),
                Str.s(R.string.check_020))
            modeOk -> CheckItem(Str.s(R.string.check_021), OK, Str.s(R.string.check_022, mode.title))
            else -> CheckItem(Str.s(R.string.check_023), FAIL, st, Str.s(R.string.check_024))
        })

        val all = ChanStore.all(c, true)
        val chCount = all.values.sumOf { p -> p.second.count { !it.deleted } }
        val err = ChanStore.suError
        val okRead = err.isEmpty() && all.isNotEmpty()
        items.add(when {
            okRead -> CheckItem(Str.s(R.string.check_025), OK,
                Str.q(R.plurals.check_026, all.size, all.size) + Str.q(R.plurals.check_050, chCount, chCount))
            mode == Mode.NORMAL -> CheckItem(Str.s(R.string.check_027), WARN, Str.s(R.string.check_028), Str.s(R.string.check_029))
            else -> CheckItem(Str.s(R.string.check_030), FAIL,
                Str.s(R.string.check_031) + err.take(90).ifEmpty { Str.s(R.string.check_032) }, Str.s(R.string.check_033))
        })

        var types: Int? = null
        if (mode == Mode.ROOT || mode == Mode.SHIZUKU) {
            val comp = c.packageName + "/" + ListenerService::class.java.name
            val cmd = "abx2xml /data/system/notification_policy.xml /dev/stdout 2>/dev/null | " +
                "grep -A2 'listener component=\"$comp\"' | grep -o 'types=\"[0-9]*\"' | head -1"
            val s = Privilege.of(c).exec(cmd, 8000).out
            val n = Regex("types=\"(\\d+)\"").find(s)?.groupValues?.get(1)?.toIntOrNull()
            types = n
            if (n == null) {
                items.add(CheckItem(Str.s(R.string.check_034), WARN,
                    Str.s(R.string.check_035),
                    Str.s(R.string.check_036)))
            } else if ((n and 15) == 15) {
                items.add(CheckItem(Str.s(R.string.check_037), OK, "$n（${describe(n)}）"))
            } else {
                items.add(CheckItem(Str.s(R.string.check_038), WARN,
                    "$n（${describe(n)}）", Str.s(R.string.check_039)))
            }
        } else {
            items.add(CheckItem(Str.s(R.string.check_040), WARN, Str.s(R.string.check_041),
                Str.s(R.string.check_042)))
        }

        val hidden = Hidden.all(c).size
        val snooze = Snoozed.all(c).size
        items.add(CheckItem(Str.s(R.string.check_043), OK,
            Str.q(R.plurals.check_044, hidden, hidden) + " · " + Str.q(R.plurals.check_044b, snooze, snooze)))

        return Report(
            items = items, granted = granted, connected = conn, mode = mode,
            modeOk = modeOk, modeText = st, apps = all.size, channels = chCount, types = types,
            hidden = hidden, snooze = snooze
        )
    }

    /** types 位掩码 → 各类型名的资源 id（1=对话 2=提醒 4=静默 8=常驻）；纯函数，JVM 单测可断言 */
    fun typeParts(n: Int): List<Int> {
        val p = ArrayList<Int>(4)
        if (n and 1 != 0) p.add(R.string.check_045)
        if (n and 2 != 0) p.add(R.string.check_046)
        if (n and 4 != 0) p.add(R.string.check_047)
        if (n and 8 != 0) p.add(R.string.check_048)
        return p
    }

    /** types 位掩码 → 显示文案（1=对话 2=提醒 4=静默 8=常驻） */
    fun describe(n: Int): String {
        val p = typeParts(n)
        return if (p.isEmpty()) Str.s(R.string.check_049) else p.joinToString(" + ") { Str.s(it) }
    }
}
