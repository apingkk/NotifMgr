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
    val hint: String = ""
)

/**
 * 状态自检：确认「现在这些状态是不是真的」。
 * 监听器是否连着、权限方式是否还能用、渠道能不能读到、系统给监听器的类型过滤（types）实际是多少。
 * 都是只读操作；Root / Shizuku 模式下会跑两条 shell（dumpsys + abx2xml），放后台线程调用。
 */
object SelfCheck {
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
                failCount > 0 -> "需要处理（$failCount 项）"
                warnCount > 0 -> "部分可用（$warnCount 项受限）"
                else -> "运行正常"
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
            if (granted) CheckItem("通知使用权", OK, "已开启")
            else CheckItem("通知使用权", FAIL, "未开启", "点这里去开启")
        )

        val conn = ListenerService.connected
        items.add(
            if (conn) CheckItem("通知监听服务", OK, "已连接")
            else CheckItem("通知监听服务", FAIL, "未连接", "未连接时回首页点状态行重连")
        )

        val mode = Sh.mode(c)
        val st = Sh.status(c)
        val modeOk = st.startsWith("可用")
        items.add(when {
            mode == null -> CheckItem("权限模式", FAIL, "还没选择权限模式", "点「权限模式」选一个")
            mode == Mode.NORMAL -> CheckItem("权限模式", WARN, "普通模式（只使用通知使用权）",
                "只能查看并关闭通知，读不到渠道全集与运行中应用")
            modeOk -> CheckItem("权限模式", OK, "${mode.title} · 可用")
            else -> CheckItem("权限模式", FAIL, st, "在「权限模式」里重新授权")
        })

        val all = ChanStore.all(c, true)
        val chCount = all.values.sumOf { p -> p.second.count { !it.deleted } }
        val err = ChanStore.suError
        val okRead = err.isEmpty() && all.isNotEmpty()
        items.add(when {
            okRead -> CheckItem("通知渠道", OK, "已读取 ${all.size} 个应用 / $chCount 个渠道")
            mode == Mode.NORMAL -> CheckItem("通知渠道", WARN, "读不到（普通模式）", "需要 Root 或 Shizuku")
            else -> CheckItem("通知渠道", FAIL,
                "没读到：" + err.take(90).ifEmpty { "未知原因" }, "重新读取试试")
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
                items.add(CheckItem("接收类型", WARN,
                    "读不到 notification_policy.xml 里的本应用记录",
                    "系统可能还没写入，重新自检看看"))
            } else if ((n and 15) == 15) {
                items.add(CheckItem("接收类型", OK, "$n（${describe(n)}）"))
            } else {
                items.add(CheckItem("接收类型", WARN,
                    "$n（${describe(n)}）", "静默 / 常驻通知可能收不到"))
            }
        } else {
            items.add(CheckItem("接收类型", WARN, "需 Root / Shizuku 才能读",
                "普通模式下读不到 notification_policy.xml"))
        }

        val hidden = Hidden.all(c).size
        val snooze = Snoozed.all(c).size
        items.add(CheckItem("本地规则", OK, "屏蔽规则 $hidden 条 · 延时规则 $snooze 条"))

        return Report(
            items = items, granted = granted, connected = conn, mode = mode,
            modeOk = modeOk, modeText = st, apps = all.size, channels = chCount, types = types,
            hidden = hidden, snooze = snooze
        )
    }

    /** types 位掩码 → 中文（1=对话 2=提醒 4=静默 8=常驻） */
    fun describe(n: Int): String {
        val p = ArrayList<String>()
        if (n and 1 != 0) p.add("对话")
        if (n and 2 != 0) p.add("提醒")
        if (n and 4 != 0) p.add("静默")
        if (n and 8 != 0) p.add("常驻")
        return if (p.isEmpty()) "无" else p.joinToString(" + ")
    }
}
