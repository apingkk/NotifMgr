package com.eta.notifmgr

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 一条隐藏规则的附加信息（存在同一份 SharedPreferences 里，键 "m:包名|渠道ID"） */
data class RuleInfo(
    val createdAt: Long = 0L,
    val lastHit: Long = 0L,
    val hits: Int = 0,
    val imp: Int = -1,
    val chanName: String = ""
)

/**
 * 隐藏规则 & 已见渠道：按 包名|渠道ID 存在 SharedPreferences。
 *
 * - set  ：规则集合（"包名|渠道ID"）
 * - seen ：监听器见过的（包名|渠道ID），没 root 时用来补渠道列表
 * - m:…  ：规则附加信息 "createdAt|lastHit|hits|imp|chanName"（chanName 放最后，可含 '|'）
 *
 * 注意：本应用不修改任何渠道设置，规则只做「本地记一笔 + 后续同渠道通知到达时自动撤销」。
 * 删规则不会让已撤销的旧通知回来。
 */
object Hidden {
    private const val FILE = "hidden"
    private const val KEY = "set"
    private const val SEEN = "seen"
    private const val META = "m:"

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun all(c: Context): Set<String> = sp(c).getStringSet(KEY, emptySet<String>())?.toSet() ?: emptySet()

    /**
     * 规则键：user 0 = `包名|渠道ID`（兼容旧格式）；分身空间 = `包名|渠道ID|u128`。
     * 主空间和分身空间的规则互不影响。
     */
    fun keyOf(pkg: String, ch: String, userId: Int = 0): String =
        if (userId == 0) "$pkg|$ch" else "$pkg|$ch|u$userId"

    /** 从键里拆出 (包名, 渠道ID, 用户号)；渠道 ID 本身可能含 '|'，按最后一段 uN 判断 */
    fun split(key: String): Triple<String, String, Int>? {
        val parts = key.split('|')
        if (parts.size < 2) return null
        var end = parts.size
        var userId = 0
        if (parts.size >= 3) {
            val last = parts.last()
            if (last.length > 1 && last[0] == 'u' && last.substring(1).all { it.isDigit() }) {
                userId = last.substring(1).toIntOrNull() ?: 0
                end = parts.size - 1
            }
        }
        return Triple(parts[0], parts.subList(1, end).joinToString("|"), userId)
    }

    fun contains(c: Context, pkg: String?, ch: String?, userId: Int = 0): Boolean {
        if (pkg == null || ch == null) return false
        return all(c).contains(keyOf(pkg, ch, userId))
    }

    fun info(c: Context, key: String): RuleInfo? {
        val raw = sp(c).getString(META + key, null) ?: return null
        val p = raw.split('|', limit = 5)
        if (p.size < 4) return null
        return RuleInfo(
            createdAt = p[0].toLongOrNull() ?: 0L,
            lastHit = p[1].toLongOrNull() ?: 0L,
            hits = p[2].toIntOrNull() ?: 0,
            imp = p[3].toIntOrNull() ?: -1,
            chanName = if (p.size > 4) p[4] else ""
        )
    }

    private fun putInfo(c: Context, key: String, i: RuleInfo) {
        sp(c).edit().putString(META + key, "${i.createdAt}|${i.lastHit}|${i.hits}|${i.imp}|${i.chanName}").apply()
    }

    @Synchronized
    fun toggle(c: Context, pkg: String, ch: String, userId: Int = 0) {
        val s = all(c).toMutableSet()
        val k = keyOf(pkg, ch, userId)
        if (!s.remove(k)) {
            s.add(k)
            putInfo(c, k, RuleInfo(createdAt = System.currentTimeMillis(), chanName = ChanStore.chanName(c, pkg, ch)))
            Diag.d(c, "hidden + $k")
        } else {
            sp(c).edit().remove(META + k).apply()
            Diag.d(c, "hidden - $k")
        }
        sp(c).edit().putStringSet(KEY, s).apply()
    }

    /** 新增规则；已存在则保留原来的创建时间与命中次数 */
    @Synchronized
    fun add(c: Context, pkg: String?, ch: String?, chanName: String? = null, imp: Int = -1, userId: Int = 0) {
        if (pkg == null || ch == null) return
        val k = keyOf(pkg, ch, userId)
        val s = all(c).toMutableSet()
        if (s.add(k)) {
            val old = info(c, k)
            putInfo(c, k, RuleInfo(
                createdAt = old?.createdAt?.takeIf { it > 0 } ?: System.currentTimeMillis(),
                lastHit = old?.lastHit ?: 0L, hits = old?.hits ?: 0, imp = imp,
                chanName = chanName?.takeIf { it.isNotEmpty() } ?: old?.chanName ?: ""
            ))
            sp(c).edit().putStringSet(KEY, s).apply()
            Diag.d(c, "hidden + $k")
        } else {
            val old = info(c, k)
            if (old == null || (old.chanName.isEmpty() && !chanName.isNullOrEmpty())) {
                putInfo(c, k, (old ?: RuleInfo(createdAt = System.currentTimeMillis())).copy(
                    imp = if (imp >= 0) imp else (old?.imp ?: -1),
                    chanName = chanName?.takeIf { it.isNotEmpty() } ?: old?.chanName ?: "")
                )
            }
        }
    }

    /** 从备份恢复一条规则（已存在则不覆盖） */
    @Synchronized
    fun restore(c: Context, pkg: String, ch: String, chanName: String, createdAt: Long,
                lastHit: Long, hits: Int, imp: Int, userId: Int = 0) {
        if (pkg.isEmpty() || ch.isEmpty()) return
        val k = keyOf(pkg, ch, userId)
        val s = all(c).toMutableSet()
        if (!s.add(k)) return
        putInfo(c, k, RuleInfo(
            createdAt = createdAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
            lastHit = lastHit, hits = hits, imp = imp, chanName = chanName
        ))
        sp(c).edit().putStringSet(KEY, s).apply()
    }

    /** 规则命中一次（后续同渠道通知到达被自动撤销） */
    @Synchronized
    fun hit(c: Context, pkg: String?, ch: String?, userId: Int = 0) {
        if (pkg == null || ch == null) return
        val k = keyOf(pkg, ch, userId)
        val old = info(c, k) ?: RuleInfo(createdAt = System.currentTimeMillis())
        putInfo(c, k, old.copy(lastHit = System.currentTimeMillis(), hits = old.hits + 1))
    }

    @Synchronized
    fun remove(c: Context, pkg: String?, ch: String?, userId: Int = 0) {
        if (pkg == null || ch == null) return
        val k = keyOf(pkg, ch, userId)
        val s = all(c).toMutableSet()
        if (s.remove(k)) {
            sp(c).edit().putStringSet(KEY, s).apply()
            Diag.d(c, "hidden - $k")
        }
        sp(c).edit().remove(META + k).apply()
    }

    /** 恢复全部隐藏规则（连附加信息一起清掉） */
    @Synchronized
    fun removeAll(c: Context) {
        Diag.d(c, "hidden - ALL (${all(c).size})")
        sp(c).edit().remove(KEY).apply()
        val e = sp(c).edit()
        sp(c).all.keys.filter { it.startsWith(META) }.forEach { e.remove(it) }
        e.apply()
    }

    @Synchronized
    fun remember(c: Context, pkg: String?, ch: String?) {
        if (pkg == null || ch == null) return
        val s = sp(c).getStringSet(SEEN, emptySet<String>())?.toMutableSet() ?: mutableSetOf()
        if (s.add("$pkg|$ch")) sp(c).edit().putStringSet(SEEN, s).apply()
    }

    fun seen(c: Context, pkg: String): Set<String> {
        val out = LinkedHashSet<String>()
        sp(c).getStringSet(SEEN, emptySet<String>())?.forEach { k ->
            val i = k.indexOf('|')
            if (i > 0 && k.substring(0, i) == pkg) out.add(k.substring(i + 1))
        }
        return out
    }

    fun fmtTime(t: Long): String =
        if (t <= 0) "未知" else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(t))
}
