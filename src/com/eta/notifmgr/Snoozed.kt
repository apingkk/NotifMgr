package com.eta.notifmgr

import android.content.Context

/** 一条「按通知类型延时」的规则：到 until 之前，这个渠道的通知到达就会被自动延时 */
data class SnoozeRule(
    val until: Long = 0L,
    val createdAt: Long = 0L,
    val hits: Int = 0,
    val chanName: String = "",
    val keys: List<String> = emptyList()
)

/**
 * 按通知类型（包名 + 渠道 ID + 用户空间）的延时规则。
 * 存在 SharedPreferences（snooze），每条规则一个键 "r:" + RuleKey 格式：
 *   主用户 `包名|渠道ID`（兼容旧格式），分身 `包名|渠道ID|u128`。
 * 值用 \u0001 分隔：until、createdAt、hits、chanName、snoozedKeys（\u0002 分隔）。
 *
 * 语义：选「延时」时不仅延时当前同类型的通知，以后同类型的通知到达也会自动延时，直到到期；
 * 到期后规则自动失效（不用手动清理）。已延时的通知可用「取消延时」拉回来。
 * 主空间和分身空间的规则互不影响（和 Hidden 一致）。
 */
object Snoozed {
    private const val FILE = "snooze"
    private const val SEP = '\u0001'
    private const val KSEP = '\u0002'
    private const val MAX_KEYS = 60

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun prefKey(pkg: String, ch: String, userId: Int = 0) = "r:" + RuleKey.of(pkg, ch, userId)

    private fun parse(raw: String?): SnoozeRule? {
        if (raw == null) return null
        val p = raw.split(SEP)
        if (p.size < 4) return null
        val keys = if (p.size > 4 && p[4].isNotEmpty()) p[4].split(KSEP) else emptyList()
        return SnoozeRule(
            until = p[0].toLongOrNull() ?: 0L,
            createdAt = p[1].toLongOrNull() ?: 0L,
            hits = p[2].toIntOrNull() ?: 0,
            chanName = p[3],
            keys = keys
        )
    }

    private fun encode(r: SnoozeRule): String =
        listOf(r.until.toString(), r.createdAt.toString(), r.hits.toString(), r.chanName, r.keys.joinToString(KSEP.toString()))
            .joinToString(SEP.toString())

    /** 所有未过期的规则：key = RuleKey 格式（`包名|渠道ID` 或 `包名|渠道ID|uN`） */
    fun all(c: Context): Map<String, SnoozeRule> {
        val now = System.currentTimeMillis()
        val out = LinkedHashMap<String, SnoozeRule>()
        for ((k, v) in sp(c).all) {
            if (!k.startsWith("r:") || v !is String) continue
            val r = parse(v) ?: continue
            if (r.until > now) out[k.substring(2)] = r
        }
        return out
    }

    fun get(c: Context, pkg: String?, ch: String?, userId: Int = 0): SnoozeRule? {
        if (pkg == null || ch == null) return null
        val r = parse(sp(c).getString(prefKey(pkg, ch, userId), null)) ?: return null
        return if (r.until > System.currentTimeMillis()) r else null
    }

    @Synchronized
    fun put(c: Context, pkg: String, ch: String, until: Long, chanName: String, keys: List<String>, userId: Int = 0) {
        val r = SnoozeRule(until, System.currentTimeMillis(), 0, chanName, keys.takeLast(MAX_KEYS))
        sp(c).edit().putString(prefKey(pkg, ch, userId), encode(r)).apply()
        Diag.d(c, "snooze + ${RuleKey.of(pkg, ch, userId)} until=${Hidden.fmtTime(until)} keys=${keys.size}")
    }

    @Synchronized
    fun hit(c: Context, pkg: String?, ch: String?, key: String?, userId: Int = 0) {
        if (pkg == null || ch == null) return
        val k = prefKey(pkg, ch, userId)
        val r = parse(sp(c).getString(k, null)) ?: return
        val keys = (r.keys + listOfNotNull(key)).takeLast(MAX_KEYS)
        sp(c).edit().putString(k, encode(r.copy(hits = r.hits + 1, keys = keys))).apply()
    }

    /** 从备份恢复一条延时规则（已存在 / 已过期都不写） */
    @Synchronized
    fun restore(c: Context, pkg: String, ch: String, until: Long, createdAt: Long,
                hits: Int, chanName: String, userId: Int = 0) {
        if (pkg.isEmpty() || ch.isEmpty() || until <= System.currentTimeMillis()) return
        val k = prefKey(pkg, ch, userId)
        if (sp(c).contains(k)) return
        sp(c).edit().putString(k, encode(SnoozeRule(until, createdAt, hits, chanName, emptyList()))).apply()
    }

    /** 删除规则，返回被删掉的那条（里面记着当时被延时的 key，用来把它们拉回来） */
    @Synchronized
    fun remove(c: Context, pkg: String?, ch: String?, userId: Int = 0): SnoozeRule? {
        if (pkg == null || ch == null) return null
        val k = prefKey(pkg, ch, userId)
        val r = parse(sp(c).getString(k, null))
        sp(c).edit().remove(k).apply()
        Diag.d(c, "snooze - $k")
        return r
    }

    /** 清空所有延时规则，返回被删掉的规则（用来把当时延时的通知拉回来） */
    @Synchronized
    fun clearAll(c: Context): List<SnoozeRule> {
        val out = ArrayList<SnoozeRule>()
        val ed = sp(c).edit()
        for ((k, v) in sp(c).all) {
            if (!k.startsWith("r:") || v !is String) continue
            parse(v)?.let { out.add(it) }
            ed.remove(k)
        }
        ed.apply()
        if (out.isNotEmpty()) Diag.d(c, "snooze - ALL (${out.size})")
        return out
    }

    /** 清掉过期的规则（顺手删，省得越积越多） */
    @Synchronized
    fun purge(c: Context) {
        val now = System.currentTimeMillis()
        val ed = sp(c).edit()
        for ((k, v) in sp(c).all) {
            if (!k.startsWith("r:") || v !is String) continue
            val r = parse(v) ?: continue
            if (r.until <= now) ed.remove(k)
        }
        ed.apply()
    }

    fun fmtUntil(until: Long): String = Hidden.fmtTime(until)
}
