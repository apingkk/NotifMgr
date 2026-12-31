package com.eta.notifmgr

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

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
 *
 * 去重与合并：
 * - 完全重复（同包 + 同时间 + 同标题 + 同正文）→ 跳过（onNotificationPosted 会重复回调）；
 * - 同包 + 同标题且时间差 < [MERGE_WINDOW_MS] → 视为同一条的进度更新：改文本 / 时间并移到顶部，
 *   不新增条目（否则「思考中 / 生成回答中」这类进度通知会把列表刷爆）。
 *
 * 写盘：内存缓存 + 400ms 防抖，后台线程批量写，不在通知回调里直接做文件 IO。
 */
object History {
    private const val FILE = "history.json"
    const val MAX = 300
    const val MERGE_WINDOW_MS = 5 * 60_000L
    private const val SAVE_DELAY_MS = 400L

    private var cache: MutableList<HistItem>? = null
    private var appCtx: Context? = null
    private var dirty = false

    private val io = Handler(HandlerThread("history-io").apply { start() }.looper)
    private val saveTask = Runnable { flush() }

    private fun f(c: Context) = File(c.applicationContext.filesDir, FILE)

    /** 内存里的当前列表（没有就从文件读一次） */
    private fun load(c: Context): MutableList<HistItem> {
        cache?.let { return it }
        val out = ArrayList<HistItem>()
        try {
            val file = f(c)
            if (file.exists()) {
                val arr = JSONArray(file.readText())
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
            }
        } catch (_: Throwable) { }
        cache = out
        return out
    }

    /** 列表指纹：页面轮询先比它，变了才重建 UI（内存优先，写盘是异步的） */
    fun stamp(c: Context): String = synchronized(this) {
        val m = load(c)
        val h = m.firstOrNull()
        "${m.size}:${h?.ts ?: 0L}:${h?.text?.hashCode() ?: 0}"
    }

    @Synchronized
    fun all(c: Context): List<HistItem> = ArrayList(load(c))

    @Synchronized
    fun count(c: Context): Int = load(c).size

    /** 收到通知时记一条（合并 / 去重见类注释） */
    @Synchronized
    fun record(c: Context, it: ListenerService.Item) {
        appCtx = c.applicationContext
        val list = load(c)
        // 完全重复：同一次通知的重复回调，直接跳过
        if (list.any { h -> h.pkg == it.pkg && h.ts == it.ts && h.title == it.title && h.text == it.text }) return
        // 同包 + 同标题，且在上次记录的合并窗口内 → 视为同一条更新（进度通知）
        val i = list.indexOfFirst { h ->
            h.pkg == it.pkg && h.title == it.title && abs(it.ts - h.ts) < MERGE_WINDOW_MS
        }
        if (i >= 0) {
            val old = list.removeAt(i)
            list.add(0, old.copy(text = it.text, channel = it.channel ?: old.channel, imp = it.imp, ts = it.ts))
        } else {
            list.add(0, HistItem(it.pkg, it.title, it.text, it.channel, it.imp, it.ts))
        }
        while (list.size > MAX) list.removeAt(list.size - 1)
        dirty = true
        io.removeCallbacks(saveTask)
        io.postDelayed(saveTask, SAVE_DELAY_MS)
    }

    @Synchronized
    fun clear(c: Context) {
        cache = ArrayList()
        dirty = false
        io.removeCallbacks(saveTask)
        try { f(c).delete() } catch (_: Throwable) { }
    }

    private fun flush() {
        val c: Context
        val snapshot: List<HistItem>
        synchronized(this) {
            if (!dirty) return
            c = appCtx ?: return
            snapshot = ArrayList(cache ?: return)
            dirty = false
        }
        save(c, snapshot)
    }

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
