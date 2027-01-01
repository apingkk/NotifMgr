package com.eta.notifmgr

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 同一条通知来的一次内容（文本会变：思考中 → 生成回答中 …） */
data class HistEntry(val text: String, val ts: Long, val imp: Int)

/**
 * 一条通知：按「应用 + 通知槽位（StatusBarNotification.key）+ 标题」归组。
 *
 * 用通知 key（而不是 渠道+标题）归组：同一个 App 用同一标题发多条通知（几个群都叫「新消息」）
 * 会各自成组，不会混成一条；同一个槽位持续更新（进度通知）则始终是同一组。
 * 旧数据没有 nkey，退回 包名+渠道+标题。
 */
data class HistGroup(
    val pkg: String,
    val channel: String?,
    val title: String,
    val entries: List<HistEntry>,   // 最新在前
    val nkey: String = "",          // 槽位标识「id|tag」（归组用）；空 = 旧记录
    /** >0 = 已删除（进回收站）的时间；0 = 正常 */
    val delTs: Long = 0L,
    /** 完整 StatusBarNotification.key（放回通知栏时要用；空 = 老记录，放回不了） */
    val fkey: String = "",
    /** >0 = 已放回通知栏（不再自动放回）；0 = 还收纳着 */
    val relTs: Long = 0L,
    /** 常驻 / 前台服务通知（FLAG_ONGOING_EVENT）：进「消息」页不会自动释放回来，只能手动或加白名单 */
    val ongoing: Boolean = false,
    /** 通知所属用户：0 = 主用户；非 0（如 128）= 分身应用空间 */
    val userId: Int = 0
) {
    val lastTs: Long get() = entries.firstOrNull()?.ts ?: 0L
    val latestText: String get() = entries.firstOrNull()?.text ?: ""
    val count: Int get() = entries.size

    /**
     * 组的唯一键。普通通知 = 包 + 槽位 + 标题；常驻通知 = 包 + 渠道 + 用户空间
     * （v2.1.0 起常驻通知按「包 + 渠道」合并：标题会变，比如播放器换歌，不能算进键里）。
     */
    fun key(): String {
        val u = if (userId != 0) "|u$userId" else ""
        return if (ongoing) "$pkg|#o|${channel ?: ""}$u"
        else (if (nkey.isNotEmpty()) "$pkg|$nkey|$title" else "$pkg|${channel ?: ""}|$title") + u
    }
}

/**
 * 历史通知：本机文件 files/history.json，最多 [MAX_GROUPS] 组、每组最多 [MAX_ENTRIES] 条内容。
 *
 * - 只存在本机、不上传，也不进「导出诊断日志」（Diag 只记包名 / 结果，不记标题正文）。
 * - 归组：同包 + 同渠道 + 同标题 → 同一组；组内按时间保留每次的文本（同文本只更新时间，不重复记）。
 * - 写盘：内存缓存 + 400ms 防抖，后台线程批量写，不在通知回调里直接做文件 IO。
 */
object History {
    private const val FILE = "history.json"
    const val MAX_GROUPS = 200
    const val MAX_ENTRIES = 30
    private const val SAVE_DELAY_MS = 400L
    /** 写盘失败后的重试间隔 */
    private const val RETRY_DELAY_MS = 3000L
    /** 超过这个时长的通知自动移入回收站 */
    const val AUTO_TRASH_MS = 48L * 3600_000L
    /** 回收站默认保留天数 */
    const val TRASH_DAYS_DEFAULT = 7
    /** 回收站保留天数（设置里可改 3 / 7 / 30 天） */
    fun trashDays(c: Context): Int =
        c.getSharedPreferences("cfg", Context.MODE_PRIVATE)
            .getInt("trash_days", TRASH_DAYS_DEFAULT).let { if (it in intArrayOf(3, 7, 30)) it else TRASH_DAYS_DEFAULT }

    /** 是否把常驻通知（FLAG_ONGOING_EVENT：播放器、VPN、前台服务等）也记进「消息」；默认不记 */
    fun recordOngoing(c: Context): Boolean =
        c.getSharedPreferences("cfg", Context.MODE_PRIVATE).getBoolean("ongoing_record", false)

    fun setRecordOngoing(c: Context, on: Boolean) {
        c.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putBoolean("ongoing_record", on).apply()
    }

    /** 惰性清理：>48h 的正常组移入回收站；回收站里超期的彻底删掉。返回是否有变化 */
    @Synchronized
    fun sweep(c: Context, days: Int = trashDays(c)): Boolean {
        val g = load(c)
        val now = System.currentTimeMillis()
        var changed = false
        // 回收站到期：按进回收站的时间算
        val cut = now - days * 86_400_000L
        if (g.removeAll { it.delTs > 0L && it.delTs < cut }) changed = true
        // 超过 48 小时没动静的正常组 → 移入回收站（delTs = 现在，保留期从进回收站开始算）
        for (i in g.indices) {
            val it = g[i]
            if (it.delTs == 0L && it.lastTs > 0L && now - it.lastTs > AUTO_TRASH_MS) {
                g[i] = it.copy(delTs = now)
                changed = true
            }
        }
        if (changed) {
            appCtx = c.applicationContext
            rev++
            dirty = true
            io.removeCallbacks(saveTask)
            io.postDelayed(saveTask, SAVE_DELAY_MS)
        }
        return changed
    }

    private var cache: MutableList<HistGroup>? = null
    private var appCtx: Context? = null
    private var dirty = false
    private var rev = 0L

    private val io = Handler(HandlerThread("history-io").apply { start() }.looper)
    private val saveTask = Runnable { flush() }

    private fun f(c: Context) = File(c.applicationContext.filesDir, FILE)

    /**
     * 组内清理：按时间倒序，只合并「同文本且 60 秒内」的相邻记录（那是同一次更新的重复回调），
     * 不同时间的同文本（如每小时一条「已完成」）保留 —— 否则时间线会被吃掉。
     */
    private fun clean(entries: List<HistEntry>): List<HistEntry> {
        val sorted = entries.sortedByDescending { it.ts }
        val out = ArrayList<HistEntry>(sorted.size)
        for (e in sorted) {
            val prev = out.lastOrNull()
            if (prev != null && prev.text == e.text && kotlin.math.abs(prev.ts - e.ts) <= 60_000L) {
                out[out.size - 1] = prev.copy(ts = maxOf(prev.ts, e.ts), imp = e.imp)
            } else {
                out.add(e)
            }
        }
        return out.take(MAX_ENTRIES)
    }

    private fun load(c: Context): MutableList<HistGroup> {
        cache?.let { return it }
        val groups = ArrayList<HistGroup>()
        try {
            val file = f(c)
            if (file.exists()) {
                val arr = JSONArray(file.readText())
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val pkg = o.optString("pkg", "")
                    val ch = o.optString("channel", "").ifEmpty { null }
                    val title = o.optString("title", "")
                    val nkey = o.optString("nkey", "")
                    val delTs = o.optLong("delTs", 0L)
                    val fkey = o.optString("fkey", "")
                    val relTs = o.optLong("relTs", 0L)
                    val ongoing = o.optBoolean("ongoing", false)
                    val userId = o.optInt("userId", 0)
                    val en = o.optJSONArray("entries")
                    if (en != null) {
                        val list = ArrayList<HistEntry>(en.length())
                        for (j in 0 until en.length()) {
                            val e = en.optJSONObject(j) ?: continue
                            list.add(HistEntry(e.optString("text", ""), e.optLong("ts", 0L), e.optInt("imp", 0)))
                        }
                        if (list.isNotEmpty()) groups.add(HistGroup(pkg, ch, title, clean(list), nkey, delTs, fkey, relTs, ongoing, userId))
                    } else {
                        // 旧版扁平格式 {pkg,title,text,channel,imp,ts} → 归到同组里去
                        val e = HistEntry(o.optString("text", ""), o.optLong("ts", 0L), o.optInt("imp", 0))
                        val k = "$pkg|${ch ?: ""}|$title"
                        val idx = groups.indexOfFirst { it.key() == k }
                        if (idx >= 0) {
                            val g = groups[idx]
                            groups[idx] = g.copy(entries = clean(g.entries + e))
                        } else {
                            groups.add(HistGroup(pkg, ch, title, listOf(e), nkey))
                        }
                    }
                }
            }
        } catch (_: Throwable) {
            // 文件读坏了（半截 JSON / 编码异常）：留一份 history.bad 供事后找回，
            // 别让下一次写盘直接把原文件覆盖成空历史
            try {
                val file = f(c)
                if (file.exists() && file.length() > 0) file.copyTo(File(c.applicationContext.filesDir, "$FILE.bad"), overwrite = true)
            } catch (_: Throwable) { }
            groups.clear()
        }
        // 过渡期清理：旧记录（没有 nkey）如果有同包+同渠道+同标题的新记录，并进去
        // （只并「有一边没 nkey」的；两边都有 nkey 说明是两条不同的通知，保持分开）
        val legacyIdx = groups.indices.filter { groups[it].nkey.isEmpty() }
        for (i in legacyIdx.reversed()) {
            val g = groups[i]
            val j = groups.indexOfFirst { o ->
                o.nkey.isNotEmpty() && o.pkg == g.pkg && o.channel == g.channel && o.title == g.title
            }
            if (j >= 0) {
                val o = groups[j]
                groups[j] = o.copy(entries = clean(o.entries + g.entries))
                groups.removeAt(i)
            }
        }
        // 一次性修复（旧版本）：通知被「释放」回通知栏时会被再记一条——新条目的 ts ≈ relTs 且文本同上一条。
        // 现在 handle() 用 Capture.wasJustReleased() 挡掉了，这里把已经写进文件里的重复条目削掉。
        var fixedDup = false
        for (k in groups.indices) {
            val g = groups[k]
            if (g.relTs <= 0L || g.entries.size < 2) continue
            val e0 = g.entries[0]
            val e1 = g.entries[1]
            if (e0.text == e1.text && kotlin.math.abs(e0.ts - g.relTs) < 15_000L) {
                groups[k] = g.copy(entries = g.entries.drop(1))
                fixedDup = true
            }
        }
        if (fixedDup) {
            appCtx = c.applicationContext
            dirty = true
            io.removeCallbacks(saveTask)
            io.postDelayed(saveTask, 500L)
        }

        // 本应用自己的通知不进历史（老版本有点漏网：聚合通知 / 保活通知被 syncActive 记进来过）
        val me = c.packageName
        if (groups.removeAll { it.pkg == me }) {
            // 删掉的是脏数据，落盘一次，免得下次启动又从文件里读回来
            appCtx = c.applicationContext
            dirty = true
            io.removeCallbacks(saveTask)
            io.postDelayed(saveTask, 500L)
        }

        // 一次性合并（v2.1.0）：常驻通知改成按「包 + 渠道 + 用户空间」合并成一条（原来按槽位，
        // 播放器换歌标题一变就多一条，Salt Player 一条常驻能刷出上百组）。老数据在这里并起来：
        // 同一空间同一渠道只留最近的一条，entries 只留最新 1 条。运行中 / 回收站分开合并。
        var mergedOngoing = false
        run {
            val keep = HashMap<String, Int>()
            val out = ArrayList<HistGroup>(groups.size)
            for (g in groups) {
                if (!g.ongoing) { out.add(g); continue }
                val k = "${g.pkg}|${g.channel ?: ""}|${g.userId}|${if (g.delTs > 0L) 1 else 0}"
                val i = keep[k]
                if (i == null) {
                    keep[k] = out.size
                    out.add(g)
                } else {
                    mergedOngoing = true
                    val old = out[i]
                    val win = if (g.lastTs > old.lastTs) g else old
                    out[i] = win.copy(entries = win.entries.take(1))
                }
            }
            if (mergedOngoing) {
                groups.clear()
                groups.addAll(out)
            }
        }
        if (mergedOngoing) {
            appCtx = c.applicationContext
            dirty = true
            io.removeCallbacks(saveTask)
            io.postDelayed(saveTask, 500L)
        }
        groups.sortByDescending { it.lastTs }
        while (groups.size > MAX_GROUPS) groups.removeAt(groups.size - 1)
        cache = groups
        return groups
    }

    /** 列表版本号：页面轮询先比它，变了才重建 UI（内存优先，写盘是异步的） */
    fun stamp(): String = synchronized(this) { rev.toString() }

    /** 正常的历史（不含回收站）；读取前先做惰性清理（>48h 移回收站、回收站到期清除） */
    @Synchronized
    fun all(c: Context): List<HistGroup> { sweep(c); return load(c).filter { it.delTs == 0L } }

    /** 回收站：删掉的组，按删除时间倒序 */
    @Synchronized
    fun trash(c: Context): List<HistGroup> { sweep(c); return load(c).filter { it.delTs > 0L }.sortedByDescending { it.delTs } }

    /** 总条数（正常组的条目数之和） */
    @Synchronized
    fun count(c: Context): Int = all(c).sumOf { it.count }

    /** 删除一组 → 进回收站（可恢复） */
    @Synchronized
    fun remove(c: Context, key: String): Boolean {
        appCtx = c.applicationContext
        val g = load(c)
        val i = g.indexOfFirst { it.key() == key && it.delTs == 0L }
        if (i < 0) return false
        g[i] = g[i].copy(delTs = System.currentTimeMillis())
        // 回收站上限 100 组，超了把最老的删掉
        while (g.count { it.delTs > 0L } > 100) {
            val oldest = g.filter { it.delTs > 0L }.minByOrNull { it.delTs } ?: break
            g.remove(oldest)
        }
        rev++
        dirty = true
        io.removeCallbacks(saveTask)
        io.postDelayed(saveTask, SAVE_DELAY_MS)
        return true
    }

    /** 把「消息」列表里全部正常记录移入回收站（可恢复），返回移走的条目数 */
    @Synchronized
    fun moveAllToTrash(c: Context): Int {
        val g = load(c)
        val now = System.currentTimeMillis()
        var moved = 0
        var n = 0
        for (i in g.indices) {
            val it = g[i]
            if (it.delTs == 0L) {
                g[i] = it.copy(delTs = now)
                n += it.count
                moved++
            }
        }
        if (moved == 0) return 0
        appCtx = c.applicationContext
        rev++
        dirty = true
        io.removeCallbacks(saveTask)
        io.postDelayed(saveTask, SAVE_DELAY_MS)
        return n
    }

    /** 把某个「包名+渠道+用户空间」的所有正常组移入回收站（屏蔽该类型时用），返回移走的组数 */
    @Synchronized
    fun moveChannelToTrash(c: Context, pkg: String, ch: String, userId: Int = 0): Int {
        val g = load(c)
        val now = System.currentTimeMillis()
        var moved = 0
        for (i in g.indices) {
            val it = g[i]
            if (it.delTs == 0L && it.pkg == pkg && it.channel == ch && it.userId == userId) {
                g[i] = it.copy(delTs = now)
                moved++
            }
        }
        if (moved == 0) return 0
        while (g.count { it.delTs > 0L } > 100) {
            val oldest = g.filter { it.delTs > 0L }.minByOrNull { it.delTs } ?: break
            g.remove(oldest)
        }
        appCtx = c.applicationContext
        rev++
        dirty = true
        io.removeCallbacks(saveTask)
        io.postDelayed(saveTask, SAVE_DELAY_MS)
        return moved
    }

    /**
     * 还收纳着、能放回（有完整 key）的组。
     * 常驻通知默认不自动放回（否则每次进「消息」页又回来）——要放回就传 includeOngoing = true
     * （加白名单时的 releaseHeld 会传）。
     */
    @Synchronized
    fun pendingRelease(c: Context, includeOngoing: Boolean = false): List<HistGroup> =
        load(c).filter {
            it.delTs == 0L && it.relTs == 0L && it.fkey.isNotEmpty() && (includeOngoing || !it.ongoing)
        }

    /**
     * 一次性迁移用：所有「还压着系统槽位」的记录（delTs 也算——它们可能已进回收站但系统里仍 snooze 着）。
     * 只挑非 ongoing、有完整 key、还没放回的。
     */
    @Synchronized
    fun heldSnoozedAnywhere(c: Context): List<HistGroup> =
        load(c).filter { it.relTs == 0L && it.fkey.isNotEmpty() }

    /** 标记已放回 */
    @Synchronized
    fun markReleased(c: Context, key: String) {
        appCtx = c.applicationContext
        val g = load(c)
        val i = g.indexOfFirst { it.key() == key }
        if (i < 0) return
        g[i] = g[i].copy(relTs = System.currentTimeMillis())
        rev++
        dirty = true
        io.removeCallbacks(saveTask)
        io.postDelayed(saveTask, SAVE_DELAY_MS)
    }

    /** 又被收纳了一次（新的通知到来）：回到「未放回」状态，下次进 App 再放回 */
    @Synchronized
    fun resetReleased(c: Context, key: String) {
        val g = load(c)
        val i = g.indexOfFirst { it.key() == key }
        if (i < 0 || g[i].relTs == 0L) return
        g[i] = g[i].copy(relTs = 0L)
        rev++
        dirty = true
        io.removeCallbacks(saveTask)
        io.postDelayed(saveTask, SAVE_DELAY_MS)
    }

    /** 从回收站恢复 */
    @Synchronized
    fun restore(c: Context, key: String): Boolean {
        appCtx = c.applicationContext
        val g = load(c)
        val i = g.indexOfFirst { it.key() == key && it.delTs > 0L }
        if (i < 0) return false
        g[i] = g[i].copy(delTs = 0L)
        g.sortByDescending { it.lastTs }
        rev++
        dirty = true
        io.removeCallbacks(saveTask)
        io.postDelayed(saveTask, SAVE_DELAY_MS)
        return true
    }

    /** 从回收站彻底删掉一组 */
    @Synchronized
    fun purge(c: Context, key: String): Boolean {
        appCtx = c.applicationContext
        val g = load(c)
        val removed = g.removeAll { it.key() == key && it.delTs > 0L }
        if (!removed) return false
        rev++
        dirty = true
        io.removeCallbacks(saveTask)
        io.postDelayed(saveTask, SAVE_DELAY_MS)
        return true
    }

    /** 清空回收站 */
    @Synchronized
    fun clearTrash(c: Context) {
        val g = load(c)
        if (g.removeAll { it.delTs > 0L }) {
            rev++
            dirty = true
            io.removeCallbacks(saveTask)
            io.postDelayed(saveTask, SAVE_DELAY_MS)
        }
    }

    /** 通知槽位标识：StatusBarNotification.key 去掉 rank 与 uid，只保留 「id|tag」 */
    fun slotKey(sbnKey: String): String {
        val p = sbnKey.split('|')
        return if (p.size >= 5) "${p[2]}|${p[3]}" else sbnKey
    }

    /** 由一条通知算出它会落在哪个组（和 HistGroup.key() / record() 同一套规则） */
    fun keyOf(it: ListenerService.Item): String {
        val u = if (it.userId != 0) "|u${it.userId}" else ""
        return if (it.ongoing) "${it.pkg}|#o|${it.channel ?: ""}$u"
        else "${it.pkg}|${slotKey(it.key)}|${it.title}$u"
    }

    /** 收到通知时记一笔（归组见类注释；同文本只更新时间，不重复记） */
    @Synchronized
    fun record(c: Context, it: ListenerService.Item) { record(c, it, false) }

    /**
     * @param force 常驻通知默认不记（设置里可开）；但被接管（要 snooze 收纳）的常驻必须留一条记录，
     *              否则「释放已收纳通知 / 放行时释放」找不到它 —— 这种调用传 force = true。
     */
    @Synchronized
    fun record(c: Context, it: ListenerService.Item, force: Boolean) {
        if (it.pkg == c.packageName) return   // 本应用自己的通知永远不进历史（兜底，防别的路径漏进来）
        if (it.ongoing && !force && !recordOngoing(c)) return
        appCtx = c.applicationContext
        val groups = load(c)
        val nk = slotKey(it.key)
        val entry = HistEntry(it.text, it.ts, it.imp)
        if (it.ongoing) {
            // 常驻通知：按「包 + 渠道 + 用户空间」合并成一条，组内只留最新 1 条
            // （标题会变——播放器换歌、进度文案——不能当分组依据，否则又刷屏）
            val idx = groups.indexOfFirst { g ->
                g.ongoing && g.pkg == it.pkg && g.channel == it.channel && g.userId == it.userId
            }
            if (idx >= 0) {
                val g = groups.removeAt(idx)
                groups.add(HistGroup(g.pkg, g.channel, it.title, listOf(entry),
                    if (g.nkey.isEmpty()) nk else g.nkey, 0L, it.key, g.relTs, true, it.userId))
            } else {
                groups.add(HistGroup(it.pkg, it.channel, it.title, listOf(entry), nk, 0L, it.key, 0L, true, it.userId))
            }
            finishRecord(groups)
            return
        }
        val k = "${it.pkg}|${nk}|${it.title}" + if (it.userId != 0) "|u${it.userId}" else ""
        var idx = groups.indexOfFirst { it.key() == k }
        // 旧数据（没有 nkey）：同包+同渠道+同标题的老组认领这个槽位，避免新旧两条并存
        if (idx < 0) {
            idx = groups.indexOfFirst { g ->
                g.nkey.isEmpty() && g.pkg == it.pkg && g.channel == it.channel && g.title == it.title
            }
        }
        if (idx >= 0) {
            val g = groups.removeAt(idx)
            // 同文本（1 分钟内）视为同一次更新：只更新时间并移到最前，不新增条目
            // （Eta 的进度通知会在「思考中 / 终端」之间来回切，不加这条会刷屏）
            val same = g.entries.indexOfFirst { e -> e.text == it.text && kotlin.math.abs(it.ts - e.ts) <= 60_000L }
            val entries = clean(
                if (same >= 0) {
                    val updated = g.entries[same].copy(ts = it.ts, imp = it.imp)
                    listOf(updated) + g.entries.filterIndexed { i, _ -> i != same }
                } else {
                    listOf(entry) + g.entries
                }
            )
            // 同一条又来了：保留 relTs（已放回的不要变回未放回，否则每次进 App 都重放），
            // 但清掉 delTs（删过之后 App 又发了新通知 → 让它回到列表里，历史里已有先例）
            groups.add(HistGroup(g.pkg, g.channel, g.title, entries,
                if (g.nkey.isEmpty()) nk else g.nkey, 0L, it.key, g.relTs, g.ongoing, it.userId))
        } else {
            groups.add(HistGroup(it.pkg, it.channel, it.title, listOf(entry), nk, 0L, it.key, 0L, it.ongoing, it.userId))
        }
        finishRecord(groups)
    }

    /** record() 收尾：按最近时间倒序、截断、标脏 */
    private fun finishRecord(groups: MutableList<HistGroup>) {
        // 始终按「最近一次时间」倒序维护数组顺序（不用 add(0) 无条件顶到最前）：
        // syncActive() 会把通知栏里仍活跃的旧通知重新 record 一遍（ts = 原 postTime 很旧），
        // 无条件 add(0) 会把这些旧记录顶到最前，列表看起来就不是按时间排的了。
        groups.sortByDescending { it.lastTs }
        while (groups.size > MAX_GROUPS) groups.removeAt(groups.size - 1)
        rev++
        dirty = true
        io.removeCallbacks(saveTask)
        io.postDelayed(saveTask, SAVE_DELAY_MS)
    }

    @Synchronized
    fun clear(c: Context) {
        cache = ArrayList()
        rev++
        dirty = false
        io.removeCallbacks(saveTask)
        try { f(c).delete() } catch (_: Throwable) { }
        try { File(c.applicationContext.filesDir, "$FILE.tmp").delete() } catch (_: Throwable) { }
    }

    private fun flush() {
        val c: Context
        val snapshot: List<HistGroup>
        synchronized(this) {
            if (!dirty) return
            c = appCtx ?: return
            snapshot = ArrayList(cache ?: return)
            dirty = false
        }
        if (!save(c, snapshot)) {
            // 写盘失败（空间不足、目录不可写…）：标脏并稍后重试，不静默吞掉这次更新
            synchronized(this) { dirty = true }
            io.removeCallbacks(saveTask)
            io.postDelayed(saveTask, RETRY_DELAY_MS)
        }
    }

    /**
     * 写盘：先写 history.json.tmp 再原子替换，避免写一半崩溃 \/ 断电留下半截 JSON。
     * 返回是否写成功；失败由 flush() 负责重试。
     */
    private fun save(c: Context, list: List<HistGroup>): Boolean {
        val tmp = File(c.applicationContext.filesDir, "$FILE.tmp")
        return try {
            val arr = JSONArray()
            for (g in list) {
                val en = JSONArray()
                for (e in g.entries) {
                    en.put(JSONObject().apply {
                        put("text", e.text)
                        put("ts", e.ts)
                        put("imp", e.imp)
                    })
                }
                arr.put(JSONObject().apply {
                    put("pkg", g.pkg)
                    put("channel", g.channel ?: "")
                    put("title", g.title)
                    put("nkey", g.nkey)
                    put("delTs", g.delTs)
                    put("fkey", g.fkey)
                    put("relTs", g.relTs)
                    put("ongoing", g.ongoing)
                    put("userId", g.userId)
                    put("entries", en)
                })
            }
            val target = f(c)
            tmp.writeText(arr.toString())
            replaceAtomically(tmp, target)
            true
        } catch (_: Throwable) {
            try { tmp.delete() } catch (_: Throwable) { }
            false
        }
    }

    /** 同目录 tmp → 目标文件的原子替换（API 26+ 用 NIO；失败退回 renameTo） */
    private fun replaceAtomically(tmp: File, target: File) {
        try {
            java.nio.file.Files.move(
                tmp.toPath(), target.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE
            )
            return
        } catch (_: Throwable) { }
        // 个别文件系统不支持 ATOMIC_MOVE：退成「先删再改名」（窗口极小，且 tmp 已完整写好）
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) throw java.io.IOException("rename failed: ${target.path}")
        }
    }
}
