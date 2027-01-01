package com.eta.notifmgr

import android.content.Context
import android.content.pm.PackageManager
import com.eta.notifmgr.priv.Privilege

/** 通知渠道元数据 */
class Chan(var id: String = "", var name: String? = null, var imp: Int = -1, var deleted: Boolean = false)

/**
 * 读取「每个包 → 允许通知开关 + 全部 NotificationChannel」。
 * 数据源：Root / Shizuku 模式下跑 `dumpsys notification --noredact`；普通模式拿不到，返回空。
 * 缓存 60 秒。
 */
object ChanStore {
    private val P_APP = Regex("""^AppSettings: (\S+) \((\d+)\)(.*)$""")
    private val P_ID = Regex("""mId='([^']*)'""")
    private val P_NAME = Regex("""mName=([^,]+)""")
    private val P_IMP = Regex("""mImportance=(\d+)""")
    private val P_DEL = Regex("""mDeleted=(true|false)""")
    private val P_ALLOW = Regex("""importance=(\w+)""")

    @Volatile var suError: String = ""

    /** 缓存键：主用户 = 包名；分身 = `包名|u128` */
    fun key(pkg: String, userId: Int = 0): String = if (userId == 0) pkg else "$pkg|u$userId"

    /** key -> (允许通知开关 / null=未知, 渠道列表) */
    @Volatile private var cache: Map<String, Pair<Boolean?, List<Chan>>> = emptyMap()
    @Volatile private var cacheAt = 0L

    fun invalidate() { cache = emptyMap(); cacheAt = 0L }

    @Synchronized
    fun all(c: Context, force: Boolean = false): Map<String, Pair<Boolean?, List<Chan>>> {
        val now = System.currentTimeMillis()
        if (!force && cache.isNotEmpty() && now - cacheAt < 60_000) return cache
        val r = Privilege.of(c).exec("dumpsys notification --noredact")
        suError = r.errOrEmpty()
        val out = r.out
        if (out.isEmpty()) return cache

        val chs = HashMap<String, ArrayList<Chan>>()
        val allow = HashMap<String, Boolean>()
        var curKey: String? = null
        var cur: Chan? = null

        fun flush() {
            val cc = cur ?: return
            val p = curKey ?: return
            chs.getOrPut(p) { ArrayList() }.add(cc)
            cur = null
        }

        for (raw in out.split('\n')) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val indent = raw.length - raw.trimStart().length
            val ma = P_APP.find(line)
            if (ma != null) {
                flush()
                val pack = ma.groupValues[1]
                // uid = userId * 100000 + appId：主用户 0（如 10264），分身 128（如 12810264）
                val uid = ma.groupValues[2].toIntOrNull() ?: -1
                val userId = if (uid >= 0) uid / 100000 else 0
                val k = key(pack, userId)
                curKey = k
                val m = P_ALLOW.find(ma.groupValues[3])
                if (m != null) allow[k] = m.groupValues[1] != "NONE"
                continue
            }
            if (curKey == null) continue
            if (indent <= 6) { flush(); curKey = null; continue }
            if (line.startsWith("NotificationChannelGroup{")) {
                flush()
            } else if (line.startsWith("NotificationChannel{")) {
                flush()
                val ch = Chan()
                P_ID.find(line)?.let { ch.id = it.groupValues[1] }
                P_NAME.find(line)?.let { ch.name = it.groupValues[1].trim() }
                P_IMP.find(line)?.let { ch.imp = it.groupValues[1].toInt() }
                P_DEL.find(line)?.let { ch.deleted = it.groupValues[1] == "true" }
                if (ch.id.isNotEmpty()) cur = ch
            }
        }
        flush()

        val res = HashMap<String, Pair<Boolean?, List<Chan>>>()
        for ((p, list) in chs) {
            val uniq = LinkedHashMap<String, Chan>()
            for (cc in list) {
                val old = uniq[cc.id]
                if (old == null || (old.deleted && !cc.deleted)) uniq[cc.id] = cc
            }
            res[p] = Pair(allow[p], ArrayList(uniq.values))
        }
        for (p in allow.keys) if (!res.containsKey(p)) res[p] = Pair(allow[p], emptyList())
        cache = res
        cacheAt = now
        return res
    }

    /** 取某包某渠道名（没缓存到就返回 id）；分身查不到时退到主用户的渠道名 */
    fun chanName(c: Context, pkg: String, ch: String, userId: Int = 0): String {
        val k = key(pkg, userId)
        val m = cache[k]?.second ?: (if (userId != 0) cache[pkg]?.second else null)
        return m?.firstOrNull { it.id == ch }?.name?.takeIf { it.isNotEmpty() } ?: ch
    }
}

/** 应用名 / 版本号（需要 QUERY_ALL_PACKAGES，见 AndroidManifest） */
object AppMeta {
    fun label(pm: PackageManager, pkg: String): String =
        try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (t: Throwable) { pkg }

    /** 带「分身」后缀的应用名（userId != 0 时）；分身应用的包名与主应用相同，只能靠 userId 区分 */
    fun labelFor(pm: PackageManager, pkg: String, userId: Int): String =
        label(pm, pkg) + if (userId != 0) Str.s(R.string.chan_001) else ""

    fun version(pm: PackageManager, pkg: String): String =
        try { pm.getPackageInfo(pkg, 0).versionName ?: "" } catch (t: Throwable) { "" }
}
