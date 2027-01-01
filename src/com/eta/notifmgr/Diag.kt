package com.eta.notifmgr

import android.content.Context
import java.io.File

/**
 * 应用自己的操作日志（files/diag.log）。
 * 只记「做了什么、结果如何」这类诊断信息：包名 / 渠道 / 结果 / 错误文本。
 * 不记通知的标题和正文。导出日志时和 listener.log 一起打包。
 *
 * 写盘走 [LogSink]（内存缓冲 + 后台线程，不在调用线程做文件 IO）。
 */
object Diag {
    private const val FILE = "diag.log"

    /** 记一行；调用线程只入队，不碰文件系统 */
    fun d(c: Context, msg: String) = LogSink.put(c, LogSink.DIAG, msg)

    /** 读某个日志文件的最后 n 行（文件不存在返回空串） */
    fun tail(c: Context, name: String, n: Int): String {
        return try {
            val file = File(c.applicationContext.filesDir, name)
            if (!file.exists()) return ""
            val lines = file.readLines()
            lines.takeLast(n).joinToString("\n")
        } catch (t: Throwable) { "" }
    }
}
