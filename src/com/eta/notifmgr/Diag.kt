package com.eta.notifmgr

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 应用自己的操作日志（files/diag.log）。
 * 只记「做了什么、结果如何」这类诊断信息：包名 / 渠道 / 结果 / 错误文本。
 * 不记通知的标题和正文。导出日志时和 listener.log 一起打包。
 */
object Diag {
    private const val FILE = "diag.log"
    private const val MAX = 300_000

    private fun f(c: Context) = File(c.applicationContext.filesDir, FILE)

    @Synchronized
    fun d(c: Context, msg: String) {
        try {
            val file = f(c)
            if (file.length() > MAX) file.writeText("")
            val t = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
            file.appendText("$t $msg\n")
        } catch (_: Throwable) { }
    }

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
