package com.eta.notifmgr

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 有界行缓冲：满了丢最旧的行。纯内存、不依赖 Android，可在纯 JVM 单测里测。
 * 方法全部同步（通知回调线程写，log-sink 线程 drain）。
 */
class LogBuffer(private val cap: Int) {
    private val lines = ArrayDeque<String>()
    private val limit = cap.coerceAtLeast(1)

    @Synchronized
    fun add(line: String) {
        lines.addLast(line)
        while (lines.size > limit) lines.removeFirst()
    }

    /** 取走并清空（返回的列表按写入顺序） */
    @Synchronized
    fun drain(): List<String> {
        if (lines.isEmpty()) return emptyList()
        val out = ArrayList(lines)
        lines.clear()
        return out
    }

    @Synchronized
    fun size(): Int = lines.size
}

/**
 * 进程级日志落盘：内存缓冲 + 单个后台写线程（"log-sink"）。
 *
 * 为什么不在调用处直接 appendText：
 * - `ListenerService.dbg()` 在通知回调里跑，每条通知一行，密集推送时会拖慢回调线程；
 * - `Diag.d()` 有 UI 线程上的调用点（关闭通知回读后的回调）。
 * 现在调用方只往缓冲里放一行（不碰文件系统），后台线程按 [Channel.flushMs] 周期批量追加；
 * 队列满了丢最旧的行（诊断日志宁丢几行，也不能把内存撑大）。
 *
 * 落盘不依赖 onDestroy()（进程被杀时不会调）：靠周期写 + 导出前 [flushNow]。
 * 进程被杀最多丢最后 [Channel.flushMs] 毫秒的日志。
 */
object LogSink {

    /** 一个日志文件的规格 */
    class Channel(
        val file: String,
        /** 单文件超过这个字节数就先清空再写（和旧实现一致） */
        val maxBytes: Long,
        /** "epoch" = 秒级时间戳；其它按 SimpleDateFormat 格式串（如 "MM-dd HH:mm:ss"） */
        val timeFormat: String,
        cap: Int,
        val flushMs: Long
    ) {
        internal val buffer = LogBuffer(cap)
    }

    val LISTENER = Channel("listener.log", 400_000L, "epoch", cap = 500, flushMs = 1000L)
    val DIAG = Channel("diag.log", 300_000L, "MM-dd HH:mm:ss", cap = 500, flushMs = 1000L)

    @Volatile private var appCtx: Context? = null
    private val pending = HashSet<Channel>()
    private val pendingLock = Any()

    private val handler: Handler by lazy {
        Handler(HandlerThread("log-sink").apply { start() }.looper)
    }
    private val flushTask = Runnable { flushPending() }

    // SimpleDateFormat 不是线程安全的：每个线程各一份
    private val dateFmt = ThreadLocal.withInitial { SimpleDateFormat("MM-dd HH:mm:ss", Locale.US) }

    /** 追加一行（不含换行）。不阻塞，不碰文件系统；满了丢最旧。 */
    fun put(c: Context, ch: Channel, msg: String) {
        appCtx = c.applicationContext
        ch.buffer.add(stamp(ch, System.currentTimeMillis()) + msg + "\n")
        val needSchedule = synchronized(pendingLock) { pending.add(ch) }
        if (needSchedule) handler.postDelayed(flushTask, ch.flushMs)
    }

    /** 立刻落盘并等它写完，返回时缓冲里的行已经写到文件（或写失败）。最多等 [timeoutMs]。 */
    fun flushNow(c: Context, ch: Channel, timeoutMs: Long = 1500L) {
        appCtx = c.applicationContext
        val latch = CountDownLatch(1)
        synchronized(pendingLock) { pending.remove(ch) }
        handler.post {
            try { write(c.applicationContext, ch) } finally { latch.countDown() }
        }
        try { latch.await(timeoutMs, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { }
    }

    /** 导出日志前调用：把两个 channel 的缓冲都刷到文件里 */
    fun flushAll(c: Context) {
        flushNow(c, LISTENER)
        flushNow(c, DIAG)
    }

    private fun stamp(ch: Channel, now: Long): String =
        if (ch.timeFormat == "epoch") "${now / 1000} " else dateFmt.get()!!.format(Date(now)) + " "

    private fun flushPending() {
        val todo: List<Channel>
        synchronized(pendingLock) {
            if (pending.isEmpty()) return
            todo = ArrayList(pending)
            pending.clear()
        }
        val c = appCtx ?: return
        for (ch in todo) write(c, ch)
    }

    /** 只在 log-sink 线程里调用 */
    private fun write(c: Context, ch: Channel) {
        val lines = ch.buffer.drain()
        if (lines.isEmpty()) return
        try {
            val f = File(c.filesDir, ch.file)
            if (f.length() > ch.maxBytes) f.writeText("")
            f.appendText(lines.joinToString(""))
        } catch (_: Throwable) { }
    }
}
