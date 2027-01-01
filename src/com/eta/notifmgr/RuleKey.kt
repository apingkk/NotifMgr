package com.eta.notifmgr

/**
 * 规则键的通用格式（隐藏规则 Hidden、延时规则 Snoozed、渠道放行 Capture 共用）：
 *   主用户（userId = 0）：`包名|渠道ID`
 *   分身空间（userId = 128）：`包名|渠道ID|u128`
 *
 * 渠道 ID 本身可能含 '|'，所以只从**最后一段**判断是不是用户空间后缀：
 * 该段必须是 `u` + 纯数字，且数值在 1..MAX_USER_ID 之间；否则整段都算渠道 ID 的一部分。
 */
object RuleKey {
    /**
     * Android 的 uid 分段规则：uid = userId * 100000 + appId（AOSP 的 PER_USER_RANGE），
     * 所以 Int 能表示的最大用户号 = Int.MAX_VALUE / 100000 = 21474。与厂商定制无关。
     */
    const val MAX_USER_ID = 21474

    /** 非法用户号一律归主空间（不生成 `u0` 这种键） */
    private fun norm(userId: Int): Int = if (userId in 1..MAX_USER_ID) userId else 0

    fun of(pkg: String, ch: String, userId: Int = 0): String {
        val u = norm(userId)
        return if (u == 0) "$pkg|$ch" else "$pkg|$ch|u$u"
    }

    /** 拆 (包名, 渠道ID, 用户号)；缺字段 / 空包名 / 空渠道 返回 null */
    fun split(key: String): Triple<String, String, Int>? {
        val parts = key.split('|')
        if (parts.size < 2 || parts[0].isEmpty()) return null
        var end = parts.size
        var userId = 0
        if (parts.size >= 3) {
            val last = parts.last()
            if (last.length > 1 && last[0] == 'u' && last.substring(1).all { it.isDigit() }) {
                val n = last.substring(1).toIntOrNull()
                if (n != null && n in 1..MAX_USER_ID) {
                    userId = n
                    end = parts.size - 1
                }
            }
        }
        val ch = parts.subList(1, end).joinToString("|")
        if (ch.isEmpty()) return null
        return Triple(parts[0], ch, userId)
    }

    /**
     * 按 `包名|用户号` 分组计数（应用卡片的「屏蔽 N / 延时 N」）。
     * 应用列表、渠道页、延时规则页都用这一套分组，避免哪一处又退回「只按包名」。
     */
    fun countByUser(keys: Collection<String>): Map<String, Int> {
        val out = HashMap<String, Int>()
        keys.forEach { k ->
            val rk = split(k) ?: return@forEach
            val u = rk.first + "|" + rk.third
            out[u] = (out[u] ?: 0) + 1
        }
        return out
    }
}
