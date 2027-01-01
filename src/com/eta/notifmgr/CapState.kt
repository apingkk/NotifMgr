package com.eta.notifmgr

import android.content.Context
import org.json.JSONObject

/**
 * 接管（Capture）的收纳状态：哪些通知被我们 snooze 收纳着（held），哪些被放回通知栏（released）。
 *
 * 纯数据 + 纯函数（[reduce]）：不碰 Context / 文件 / 时间源，方便在纯 JVM 单测里覆盖所有分支。
 * 真正的「要不要接管」判断仍在 Capture.shouldCapture()；这里只管状态怎么变。
 *
 * 状态本身只是**加速器**：进程重启后仍以系统 activeNotifications + History 对账为准
 * （见 [CapEvent.Reconcile] 与 Capture.reconcile）。
 */
data class CapState(
    /** key → 收纳（snooze）时间（ms）；超过 [SNOOZE_TTL_MS] 视为已到期（系统会自动放回） */
    val held: Map<String, Long> = emptyMap(),
    /** key → 放回时间（ms）；只用来「放回后不再自动收纳」，超过 [RELEASED_TTL_MS] 失效 */
    val released: Map<String, Long> = emptyMap()
) {
    fun isHeld(key: String): Boolean = held.containsKey(key)
    fun isReleased(key: String): Boolean = released.containsKey(key)

    /** 是不是刚刚放回的（[JUST_RELEASED_MS] 内）—— 用来识别 snooze 到期回调回来的同一条通知 */
    fun wasJustReleased(key: String, now: Long): Boolean {
        val t = released[key] ?: return false
        return now - t in 0..JUST_RELEASED_MS
    }

    companion object {
        /** 收纳 snooze 的时长（和 Capture.CAPTURE_SNOOZE_MS 一致） */
        const val SNOOZE_TTL_MS = 24 * 3600_000L
        /** 放回后不再自动收纳的有效期：过期后同 key 再来可以重新接管 */
        const val RELEASED_TTL_MS = 24 * 3600_000L
        /** 识别「放回触发的回调」的窗口 */
        const val JUST_RELEASED_MS = 10_000L
    }
}

/** 状态事件：所有改动 state 的入口都走 [CapState.reduce] */
sealed interface CapEvent {
    /** 收纳：snooze 已发出（常驻通知收纳 / sweep / 接管普通通知时不需要） */
    data class Hold(val key: String, val now: Long) : CapEvent
    /** 解除收纳标记（不再算 held，之后还能再被接管） */
    data class ClearHeld(val key: String) : CapEvent
    /** 放回通知栏（snooze(1) 让它立刻回来） */
    data class Release(val key: String, val now: Long) : CapEvent
    /** 撤销接管：两条标记都清掉，之后同 key 的新通知照常可以再被接管 */
    data class Untrack(val key: String) : CapEvent
    /** 系统回调「通知没了」：是我们收纳的就保留 held，其余清掉 */
    data class Removed(val key: String) : CapEvent
    /** 清理过期条目 */
    data class Prune(val now: Long) : CapEvent
    /**
     * 重启 / 重连后对账：以 History 里「还压着系统槽位」的记录（fkey 集合）为准，
     * 不在其中的 held 丢掉；released 只按 TTL 留。
     */
    data class Reconcile(val stillHeld: Set<String>, val now: Long) : CapEvent
}

/** 单一入口：state 的任何变化都从这里过一遍 */
fun CapState.reduce(ev: CapEvent): CapState = when (ev) {
    is CapEvent.Hold -> copy(held = held + (ev.key to ev.now), released = released - ev.key)
    is CapEvent.ClearHeld -> copy(held = held - ev.key)
    is CapEvent.Release -> copy(held = held - ev.key, released = released + (ev.key to ev.now))
    is CapEvent.Untrack -> copy(held = held - ev.key, released = released - ev.key)
    is CapEvent.Removed -> if (isHeld(ev.key)) this else copy(held = held - ev.key, released = released - ev.key)
    is CapEvent.Prune -> copy(
        held = held.filterValues { ev.now - it < CapState.SNOOZE_TTL_MS },
        released = released.filterValues { ev.now - it < CapState.RELEASED_TTL_MS }
    )
    is CapEvent.Reconcile -> copy(
        held = held.filter { (k, t) -> k in ev.stillHeld && ev.now - t < CapState.SNOOZE_TTL_MS },
        released = released.filter { (k, t) -> k !in ev.stillHeld && ev.now - t < CapState.RELEASED_TTL_MS }
    )
}

/**
 * 状态持久化：独立 prefs 文件（**不写 cfg**）。
 * cfg 会被 LogExport 全量导出（key=value），notification key 的第 4 段 tag 是 App 可任意填的内容，
 * 写进 cfg 就等于通过诊断日志把原始 key 泄出去（listener.log 专门用 briefKey 给它打码）。
 */
object CapStore {
    private const val PREFS = "capstate"
    private const val K_HELD = "held"
    private const val K_RELEASED = "released"
    /** 这份 prefs 的格式版本（schema）：字段结构一变就 +1，[load] 里按版本补默认值 / 迁移 */
    private const val K_SCHEMA = "schema"
    const val SCHEMA = 1

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(c: Context): CapState {
        val p = sp(c)
        // 版本号目前只读不判：老文件没有这个键（=0），字段结构 = v1，直接读就行；
        // 以后字段含义变了在这里按 p.getInt(K_SCHEMA, 0) 分流，别再加 migrate_xxx 一次性 bool。
        return CapState(
            held = decode(p.getStringSet(K_HELD, null)),
            released = decode(p.getStringSet(K_RELEASED, null))
        )
    }

    fun save(c: Context, s: CapState) {
        try {
            sp(c).edit()
                .putInt(K_SCHEMA, SCHEMA)
                .putStringSet(K_HELD, encode(s.held))
                .putStringSet(K_RELEASED, encode(s.released))
                .apply()
        } catch (_: Throwable) { }
    }

    /**
     * 每条一个 JSON 对象 {"k":key,"t":ts}，放进 StringSet。
     * 不用控制字符当分隔符：SharedPreferences 的 XML 里不能放 \u0001 这类字符（Parser 会读不了文件，整份状态偷偷变空）；
     * JSON 会把任意字符转义成 \uXXXX，key 里有什么都安全。
     */
    fun encode(m: Map<String, Long>): Set<String> =
        m.map { (k, t) -> JSONObject().put("k", k).put("t", t).toString() }.toSet()

    fun decode(set: Set<String>?): Map<String, Long> {
        if (set.isNullOrEmpty()) return emptyMap()
        val out = HashMap<String, Long>(set.size)
        for (e in set) {
            try {
                val o = JSONObject(e)
                val k = o.optString("k", "")
                if (k.isEmpty() || !o.has("t")) continue
                out[k] = o.optLong("t", 0L)
            } catch (_: Throwable) { }
        }
        return out
    }
}
