package com.eta.notifmgr

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 规则备份 / 恢复（JSON 文本）。
 *
 * 备份内容 = 隐藏规则（Hidden）+ 延时规则（Snoozed）。
 * - 导出：`export(c)` 返回 JSON 文本
 * - 导入：`import(c, text)` **合并**（已存在的规则跳过，不覆盖；不删现有规则）
 *
 * 字段：packageName / channelId / channelName / action(hide|snooze) /
 *      createdAt / lastHit / hitCount / imp；延时规则另有 until。
 */
object RuleBackup {
    const val KIND = "rules"
    const val VERSION = 1

    class Result(val hidden: Int, val snooze: Int, val skipped: Int)

    fun export(c: Context): String {
        val root = JSONObject()
        root.put("app", "com.eta.notifmgr")
        root.put("kind", KIND)
        root.put("version", VERSION)
        root.put("exportedAt", System.currentTimeMillis())

        val h = JSONArray()
        for (k in Hidden.all(c).sorted()) {
            val sp = Hidden.split(k) ?: continue
            val ri = Hidden.info(c, k)
            h.put(JSONObject().apply {
                put("packageName", sp.first)
                put("channelId", sp.second)
                put("userId", sp.third)
                put("channelName", ri?.chanName ?: "")
                put("action", "hide")
                put("createdAt", ri?.createdAt ?: 0L)
                put("lastHit", ri?.lastHit ?: 0L)
                put("hitCount", ri?.hits ?: 0)
                put("imp", ri?.imp ?: -1)
            })
        }
        root.put("hidden", h)

        val s = JSONArray()
        for ((k, r) in Snoozed.all(c).toSortedMap()) {
            val rk = RuleKey.split(k) ?: continue
            s.put(JSONObject().apply {
                put("packageName", rk.first)
                put("channelId", rk.second)
                put("userId", rk.third)
                put("channelName", r.chanName)
                put("action", "snooze")
                put("createdAt", r.createdAt)
                put("hitCount", r.hits)
                put("until", r.until)
            })
        }
        root.put("snooze", s)
        return root.toString(2)
    }

    /** 导入前的预检结果：各有多少条、哪些属于敏感规则（系统包 / 安全相关渠道） */
    class Scan(val hidden: Int, val snooze: Int, val risky: List<String>)

    fun isRisky(pkg: String, ch: String): Boolean =
        pkg in SYSTEM_PKGS || RISKY_CH.any { ch.contains(it, ignoreCase = true) }

    /**
     * 从备份对象里读 userId：缺字段 / null → 0（旧备份没有这个字段，按主空间兼容）；
     * 类型不对、负数或超出 Android 用户号上限（21474）→ null，调用方跳过这条。
     * 不静默把非法值改成 0 —— 那会把一条分身规则悄悄变成作用更宽的主空间规则。
     */
    internal fun userIdOf(o: JSONObject): Int? {
        if (!o.has("userId") || o.isNull("userId")) return 0
        val raw = o.opt("userId")
        val n: Int? = when (raw) {
            is Int -> raw
            is Long -> if (raw in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) raw.toInt() else null
            is Number -> {
                val d = raw.toDouble()
                if (d >= 0 && d <= RuleKey.MAX_USER_ID && d == Math.floor(d)) d.toInt() else null
            }
            is String -> raw.trim().toIntOrNull()
            else -> null
        }
        return if (n != null && n in 0..RuleKey.MAX_USER_ID) n else null
    }

    /** 只读解析，不改任何数据；用于导入前给用户看「含敏感规则清单」 */
    fun scan(text: String): Scan {
        val root = JSONObject(text)
        if (root.optString("kind") != KIND && !root.has("hidden") && !root.has("snooze")) {
            throw IllegalArgumentException(Str.s(R.string.rules_001))
        }
        val hArr = root.optJSONArray("hidden") ?: JSONArray()
        val sArr = root.optJSONArray("snooze") ?: JSONArray()
        val risky = ArrayList<String>()
        for (i in 0 until hArr.length()) {
            val o = hArr.optJSONObject(i) ?: continue
            val pkg = o.optString("packageName", ""); val ch = o.optString("channelId", "")
            if (isRisky(pkg, ch)) risky.add(Str.s(R.string.rules_002, pkg, ch))
        }
        for (i in 0 until sArr.length()) {
            val o = sArr.optJSONObject(i) ?: continue
            val pkg = o.optString("packageName", ""); val ch = o.optString("channelId", "")
            if (isRisky(pkg, ch)) risky.add(Str.s(R.string.rules_003, pkg, ch))
        }
        return Scan(hArr.length(), sArr.length(), risky)
    }

    /** 合并导入：已存在的不覆盖；不删除任何现有规则。抛异常表示文件不是本应用的规则备份。 */
    fun import(c: Context, text: String): Result {
        val root = JSONObject(text)
        if (root.optString("kind") != KIND && !root.has("hidden") && !root.has("snooze")) {
            throw IllegalArgumentException(Str.s(R.string.rules_004))
        }
        var hid = 0
        var sno = 0
        var skip = 0

        val hArr = root.optJSONArray("hidden") ?: JSONArray()
        for (i in 0 until hArr.length()) {
            val o = hArr.optJSONObject(i) ?: continue
            val pkg = o.optString("packageName", "")
            val ch = o.optString("channelId", "")
            val uid = userIdOf(o)
            if (pkg.isEmpty() || ch.isEmpty() || uid == null) { skip++; continue }
            if (Hidden.contains(c, pkg, ch, uid)) { skip++; continue }
            Hidden.restore(c, pkg, ch, o.optString("channelName", ""),
                o.optLong("createdAt", 0L), o.optLong("lastHit", 0L),
                o.optInt("hitCount", 0), o.optInt("imp", -1), uid)
            hid++
        }

        val sArr = root.optJSONArray("snooze") ?: JSONArray()
        for (i in 0 until sArr.length()) {
            val o = sArr.optJSONObject(i) ?: continue
            val pkg = o.optString("packageName", "")
            val ch = o.optString("channelId", "")
            val until = o.optLong("until", 0L)
            val uid = userIdOf(o)
            if (pkg.isEmpty() || ch.isEmpty() || uid == null || until <= System.currentTimeMillis()) { skip++; continue }
            if (Snoozed.get(c, pkg, ch, uid) != null) { skip++; continue }
            Snoozed.restore(c, pkg, ch, until, o.optLong("createdAt", 0L),
                o.optInt("hitCount", 0), o.optString("channelName", ""), uid)
            sno++
        }
        Diag.d(c, "rules import hidden=$hid snooze=$sno skipped=$skip")
        return Result(hid, sno, skip)
    }

    fun defaultFileName(): String {
        val ts = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
        return "notifmgr-rules-$ts.json"
    }
}
