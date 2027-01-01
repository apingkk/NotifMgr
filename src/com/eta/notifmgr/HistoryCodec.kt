package com.eta.notifmgr

import org.json.JSONArray
import org.json.JSONObject

/**
 * 历史记录（files/history.json）的纯函数编解码 + 数据修复，不碰 Context / 线程 / 文件，
 * 方便在纯 JVM 单测里测（org.json 在单测里用真实实现，见 build.gradle.kts）。
 *
 * 解码时顺手做**旧的兼容修复**（这些以前散在 History.load 里）：
 *  - 旧版扁平格式 {pkg,title,text,channel,imp,ts} → 归到同组
 *  - 旧记录没有 nkey：同包 + 同渠道 + 同标题的新记录把它并进来
 *  - 「释放回通知栏」被重复记的一条（ts ≈ relTs 且文本同上一条）削掉
 *  - 本应用自己的通知（老版本漏进来的）删掉
 *  - v2.1.0 前的常驻通知按槽位分组 → 同空间同渠道合并成一条（运行中 / 回收站分开）
 * 只要做了任何修复，[Decoded.repaired] 为 true，调用方负责安排一次落盘。
 */
object HistoryCodec {

    /**
     * 文件格式版本（history.json 顶层的 `"v"`）。
     * - v0：顶层就是一个数组（2026-01-01 之前写的文件）
     * - v1：`{"v":1,"data":[ …原来的数组… ]}` —— 以后改字段就 +1，在 [decode] 里按版本逐级升级
     * 读到旧版本一律把 repaired 置 true，让 History 顺手写回新格式（一次性迁移，不用 prefs flag）。
     */
    const val SCHEMA = 1

    data class Decoded(val groups: List<HistGroup>, val repaired: Boolean)

    /**
     * 组内清理：按时间倒序，只合并「同文本且 60 秒内」的相邻记录（那是同一次更新的重复回调），
     * 不同时间的同文本（如每小时一条「已完成」）保留 —— 否则时间线会被吃掉。
     */
    fun clean(entries: List<HistEntry>): List<HistEntry> {
        // sorted 是时间倒序：prev 是较新的那条，e 是较旧的那条。
        // 合并时 ts 取较新的；imp 取两者较大值 —— imp 里 0 是「还没拿到 RankingMap」的兜底值
        // （impOf() 在 rm == null 时返回 0），取 max 才能让后来 ranking 更新出的真实值盖过它，
        // 也和 History.record() 的 same 分支（取新 imp）保持一致。
        val sorted = entries.sortedByDescending { it.ts }
        val out = ArrayList<HistEntry>(sorted.size)
        for (e in sorted) {
            val prev = out.lastOrNull()
            if (prev != null && prev.text == e.text && kotlin.math.abs(prev.ts - e.ts) <= 60_000L) {
                out[out.size - 1] = prev.copy(ts = maxOf(prev.ts, e.ts), imp = maxOf(prev.imp, e.imp))
            } else {
                out.add(e)
            }
        }
        return out.take(History.MAX_ENTRIES)
    }

    /** 序列化成 history.json 的内容（数组里的字段名和旧版保持一致，外面套一层 `{v, data}`） */
    fun encode(list: List<HistGroup>): String {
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
        return JSONObject().put("v", SCHEMA).put("data", arr).toString()
    }

    /**
     * 从文件内容里取出数据数组：`{"v":N,"data":[…]}` 取 data；
     * 顶层是数组 = v0 旧文件，原样返回并回调 [onLegacy]（让调用方安排写回新格式）。
     * 解析失败照旧抛异常。
     */
    private fun readArray(text: String, onLegacy: () -> Unit): JSONArray {
        val t = text.trim()
        if (t.startsWith("[")) {
            onLegacy()
            return JSONArray(t)
        }
        val root = JSONObject(t)
        val v = root.optInt("v", 0)
        if (v < SCHEMA) onLegacy()
        // 以后有 v2 就在这之前加 when (v) { 1 -> migrateV1ToV2(root) }，逐级升上来
        return root.optJSONArray("data") ?: JSONArray()
    }

    /** 解析 + 就地修复。JSON 非法时抛异常，由调用方决定怎么兜（备份 .bad）。 */
    fun decode(text: String, ownPkg: String = ""): Decoded {
        val groups = ArrayList<HistGroup>()
        var repaired = false
        val arr = readArray(text) { repaired = true }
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
                repaired = true
            }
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
                repaired = true
            }
        }

        // 一次性修复（旧版本）：通知被「释放」回通知栏时会被再记一条——新条目的 ts ≈ relTs 且文本同上一条。
        // 现在 handle() 用 Capture.wasJustReleased() 挡掉了，这里把已经写进文件里的重复条目削掉。
        for (k in groups.indices) {
            val g = groups[k]
            if (g.relTs <= 0L || g.entries.size < 2) continue
            val e0 = g.entries[0]
            val e1 = g.entries[1]
            if (e0.text == e1.text && kotlin.math.abs(e0.ts - g.relTs) < 15_000L) {
                groups[k] = g.copy(entries = g.entries.drop(1))
                repaired = true
            }
        }

        // 本应用自己的通知不进历史（老版本有点漏网：聚合通知 / 保活通知被 syncActive 记进来过）
        if (ownPkg.isNotEmpty() && groups.removeAll { it.pkg == ownPkg }) repaired = true

        // 一次性合并（v2.1.0）：常驻通知改成按「包 + 渠道 + 用户空间」合并成一条（原来按槽位，
        // 播放器换歌标题一变就多一条，Salt Player 一条常驻能刷出上百组）。老数据在这里并起来：
        // 同一空间同一渠道只留最近的一条，entries 只留最新 1 条。运行中 / 回收站分开合并。
        run {
            val keep = HashMap<String, Int>()
            val out = ArrayList<HistGroup>(groups.size)
            var merged = false
            for (g in groups) {
                if (!g.ongoing) { out.add(g); continue }
                val k = "${g.pkg}|${g.channel ?: ""}|${g.userId}|${if (g.delTs > 0L) 1 else 0}"
                val i = keep[k]
                if (i == null) {
                    keep[k] = out.size
                    out.add(g)
                } else {
                    merged = true
                    val old = out[i]
                    val win = if (g.lastTs > old.lastTs) g else old
                    out[i] = win.copy(entries = win.entries.take(1))
                }
            }
            if (merged) {
                groups.clear()
                groups.addAll(out)
                repaired = true
            }
        }

        groups.sortByDescending { it.lastTs }
        while (groups.size > History.MAX_GROUPS) groups.removeAt(groups.size - 1)
        return Decoded(groups, repaired)
    }
}
