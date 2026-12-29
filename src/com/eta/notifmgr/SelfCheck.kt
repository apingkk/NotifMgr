package com.eta.notifmgr

import android.content.Context
import android.provider.Settings

data class CheckItem(val name: String, val ok: Boolean, val detail: String)

/**
 * 状态自检：确认「现在这些状态是不是真的」。
 * 监听器是否连着、权限方式是否还能用、类别能不能读到、系统给监听器的类型过滤（types）实际是多少。
 * 都是只读操作；Root / Shizuku 模式下会跑两条 shell（dumpsys + abx2xml），放后台线程调用。
 */
object SelfCheck {
    fun run(c: Context): List<CheckItem> {
        val out = ArrayList<CheckItem>()

        val granted = (Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: "")
            .contains(c.packageName)
        out.add(CheckItem("通知使用权", granted, if (granted) "已开启" else "未开启（去系统「通知使用权」打开）"))

        val conn = ListenerService.connected
        out.add(CheckItem("通知监听器", conn, if (conn) "已连接" else "未连接（回主页点状态行重连）"))

        val mode = Sh.mode(c)
        val st = Sh.status(c)
        out.add(CheckItem("权限方式（${mode?.title ?: "未选择"}）", st.startsWith("可用"), st))

        val all = ChanStore.all(c, true)
        val chCount = all.values.sumOf { p -> p.second.count { !it.deleted } }
        val err = ChanStore.suError
        val okRead = err.isEmpty() && all.isNotEmpty()
        out.add(CheckItem("读取通知类别与开关", okRead,
            if (okRead) "${all.size} 个应用 / $chCount 个类别"
            else "没读到：" + err.take(90).ifEmpty { "普通模式读不到（需要 Root / Shizuku）" }))

        if (mode == Mode.ROOT || mode == Mode.SHIZUKU) {
            val comp = c.packageName + "/" + ListenerService::class.java.name
            val cmd = "abx2xml /data/system/notification_policy.xml /dev/stdout 2>/dev/null | " +
                "grep -A2 'listener component=\"$comp\"' | grep -o 'types=\"[0-9]*\"' | head -1"
            val s = Sh.run(c, cmd, 8000)
            val n = Regex("types=\"(\\d+)\"").find(s)?.groupValues?.get(1)?.toIntOrNull()
            if (n == null) {
                out.add(CheckItem("监听器接收类型", false,
                    "没读到 notification_policy.xml 里本应用的记录（" + Sh.lastErr.take(60).ifEmpty { "系统可能还没写入" } + "）"))
            } else {
                val full = (n and 15) == 15
                out.add(CheckItem("监听器接收类型", full,
                    "types=\"$n\" = ${describe(n)}" + if (full) "" else "（静默 / 常驻通知可能收不到）"))
            }
        } else {
            out.add(CheckItem("监听器接收类型", true, "需 Root / Shizuku 才能读 notification_policy.xml"))
        }

        out.add(CheckItem("隐藏规则", true,
            "${Hidden.all(c).size} 条（存在本机 SharedPreferences，重启后仍在；但 Root 失效后读不到类别）"))
        return out
    }

    private fun describe(n: Int): String {
        val p = ArrayList<String>()
        if (n and 1 != 0) p.add("对话")
        if (n and 2 != 0) p.add("提醒")
        if (n and 4 != 0) p.add("静默")
        if (n and 8 != 0) p.add("常驻")
        return if (p.isEmpty()) "空" else p.joinToString("+")
    }
}
