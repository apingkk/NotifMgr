package com.eta.notifmgr

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 一条历史通知（收到过就记，之后被撤销 / 清除也还留着） */
data class HistItem(
    val pkg: String,
    val title: String,
    val text: String,
    val channel: String?,
    val imp: Int,
    val ts: Long
)

/**
 * 历史通知：本机文件 files/history.json，最多 [MAX] 条，新的在前。
 *
 * 只存在本机、不上传，也不进「导出诊断日志」（Diag 仍然只记包名 / 结果，不记标题正文）。
 * 去重：同包 + 同标题 + 同正文 + 同时间 视为同一条（onNotificationPosted 更新会重复回调）。
 */
object History {
    private const val FILE = "history.json"
    const val MAX = 300

    private fun f(c: Context) = File(c.applicationContext.filesDir, FILE)

    /** 文件指纹（长度 + 修改时间）：屏幕轮询时先比它，变了才读 JSON */
    fun stamp(c: Context): String {
        val file = f(c)
        return if (file.exists()) "${file.length()}:${file.lastModified()}" else "none"
    }

    @Synchronized
    fun all(c: Context): List<HistItem> {
        val file = f(c)
        if (!file.exists()) return emptyList()
        return try {
            val arr = JSONArray(file.readText())
            val out = ArrayList<HistItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    HistItem(
                        pkg = o.optString("pkg", ""),
                        title = o.optString("title", ""),
                        text = o.optString("text", ""),
                        channel = o.optString("channel", "").ifEmpty { null },
                        imp = o.optInt("imp", 0),
                        ts = o.optLong("ts", 0L)
                    )
                )
            }
            out
        } catch (_: Throwable) { emptyList() }
    }

    /** 收到通知时记一条；重复（同包同标题同正文同时间）跳过 */
    @Synchronized
    fun record(c: Context, it: ListenerService.Item) {
        val list = all(c).toMutableList()
        if (list.any { h ->
                h.pkg == it.pkg && h.ts == it.ts && h.title == it.title && h.text == it.text
            }) return
        list.add(0, HistItem(it.pkg, it.title, it.text, it.channel, it.imp, it.ts))
        while (list.size > MAX) list.removeAt(list.size - 1)
        save(c, list)
    }

    @Synchronized
    fun clear(c: Context) {
        try { f(c).delete() } catch (_: Throwable) { }
    }

    @Synchronized
    fun count(c: Context): Int = all(c).size

    private fun save(c: Context, list: List<HistItem>) {
        try {
            val arr = JSONArray()
            for (h in list) {
                arr.put(JSONObject().apply {
                    put("pkg", h.pkg)
                    put("title", h.title)
                    put("text", h.text)
                    put("channel", h.channel ?: "")
                    put("imp", h.imp)
                    put("ts", h.ts)
                })
            }
            f(c).writeText(arr.toString())
        } catch (_: Throwable) { }
    }
}
