package com.eta.notifmgr

import android.content.Context
import android.content.pm.PackageManager
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import java.io.ByteArrayOutputStream
import java.io.FileInputStream

/** 管理通知用到的特权来源：普通（通知使用权）/ Shizuku / Root */
enum class Mode(val key: String, val title: String, val short: String, val desc: String) {
    NORMAL("normal", "普通（通知使用权）", "普通", "只用通知使用权：能查看、关闭、延时、隐藏通知；读不到通知总开关和全部类别"),
    SHIZUKU("shizuku", "Shizuku", "Shizuku", "通过 Shizuku（ADB / root 启动的服务）读取通知总开关、全部类别；需装 Shizuku 并授权"),
    ROOT("root", "Root", "Root", "通过 su 读取通知总开关、全部类别；需在 KernelSU / Magisk 里给本应用授权")
}

object Sh {
    private const val FILE = "cfg"
    private const val K_MODE = "mode"
    const val REQ_SHIZUKU = 1001

    /**
     * 最近一次 shell 调用的错误（空串表示成功）。
     * 按线程隔离：多个后台线程同时跑 shell 时不会互相覆盖（读到的永远是本线程刚设的值）。
     */
    private val lastErrTl = ThreadLocal<String>()
    var lastErr: String
        get() = lastErrTl.get() ?: ""
        set(v) { lastErrTl.set(v) }

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun mode(c: Context): Mode? =
        sp(c).getString(K_MODE, null)?.let { s -> Mode.values().firstOrNull { it.key == s } }

    fun setMode(c: Context, m: Mode) {
        sp(c).edit().putString(K_MODE, m.key).apply()
        ChanStore.invalidate()
    }

    // ---------------- Shizuku ----------------

    fun shizukuAlive(): Boolean = try { Shizuku.pingBinder() } catch (t: Throwable) { false }

    fun shizukuGranted(): Boolean = try {
        shizukuAlive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) { false }

    fun requestShizukuPermission() {
        try {
            if (shizukuAlive() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(REQ_SHIZUKU)
            }
        } catch (_: Throwable) { }
    }

    // ---------------- 统一入口 ----------------

    /** 按当前模式执行一条 shell 命令；普通模式直接返回空串。错误写 lastErr */
    fun run(c: Context, cmd: String, timeoutMs: Long = 8000): String = runWith(mode(c), cmd, timeoutMs)

    fun runWith(m: Mode?, cmd: String, timeoutMs: Long = 8000): String {
        lastErr = ""
        return when (m) {
            Mode.ROOT -> runRoot(cmd, timeoutMs)
            Mode.SHIZUKU -> runShizuku(cmd, timeoutMs)
            else -> ""
        }
    }

    /**
     * 切换前先试一下能不能用：能用的才写入 mode。
     * 返回 null = 切换成功；否则返回原因（此时 mode 不变）
     */
    fun trySetMode(c: Context, m: Mode): String? {
        when (m) {
            Mode.NORMAL -> {}
            Mode.SHIZUKU -> {
                if (!shizukuAlive()) return "没检测到 Shizuku（要先装 Shizuku 并用 ADB/root 启动服务）"
                if (!shizukuGranted()) { requestShizukuPermission(); return "已向 Shizuku 申请权限，允许后会自动生效" }
            }
            Mode.ROOT -> {
                val uid = runWith(Mode.ROOT, "id -u").trim()
                if (uid != "0") return "su 不可用：${lastErr.take(80).ifEmpty { "未授权或弹窗被拒绝" }}"
            }
        }
        setMode(c, m)
        return null
    }

    /** 当前模式是否可用（给设置页显示状态用） */
    fun status(c: Context): String = when (mode(c)) {
        null -> "未选择"
        Mode.NORMAL -> "可用（只靠通知使用权）"
        Mode.ROOT -> if (runWith(Mode.ROOT, "id -u").trim() == "0") "可用（su 正常）" else "不可用：su 被拒绝或未授权"
        Mode.SHIZUKU -> when {
            !shizukuAlive() -> "不可用：Shizuku 未安装 / 服务未运行"
            !shizukuGranted() -> "未授权：点这里向 Shizuku 申请权限"
            else -> "可用（Shizuku 已授权）"
        }
    }

    private fun runRoot(cmd: String, timeoutMs: Long): String {
        val out = ByteArrayOutputStream()
        var err = ""
        val p = arrayOfNulls<Process>(1)
        val t = Thread {
            try {
                val pr = ProcessBuilder("/system/bin/su", "-c", cmd).redirectErrorStream(true).start()
                p[0] = pr
                copy(pr.inputStream, out)
                val rc = pr.waitFor()
                if (rc != 0) err = "su exit=$rc ${String(out.toByteArray(), Charsets.UTF_8).take(160)}"
            } catch (e: Throwable) {
                err = "EXEC-ERR: $e"
            }
        }
        t.start()
        try { t.join(timeoutMs) } catch (_: InterruptedException) {}
        if (t.isAlive) {
            err = "su ${timeoutMs / 1000} 秒无响应（可能弹窗等待授权 / 被拒绝）"
            try { p[0]?.inputStream?.close() } catch (_: Throwable) {}
            try { p[0]?.errorStream?.close() } catch (_: Throwable) {}
            try { p[0]?.destroy() } catch (_: Throwable) {}
            t.interrupt()
        }
        lastErr = err
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private fun runShizuku(cmd: String, timeoutMs: Long): String {
        if (!shizukuAlive()) { lastErr = "Shizuku 服务未运行（先装 Shizuku 并用 ADB/root 启动）"; return "" }
        if (!shizukuGranted()) { lastErr = "尚未授予 Shizuku 权限"; return "" }
        val out = ByteArrayOutputStream()
        var err = ""
        // 超时要能拿到远端进程并真正销毁它（只 interrupt 线程的话远端 sh 会一直挂着）
        val procRef = java.util.concurrent.atomic.AtomicReference<Any?>(null)
        val t = Thread {
            try {
                val binder = Shizuku.getBinder()
                if (binder == null) { err = "Shizuku binder 不可用"; return@Thread }
                val svc = IShizukuService.Stub.asInterface(ShizukuBinderWrapper(binder))
                val rp = svc.newProcess(arrayOf("sh", "-c", cmd), null, null)
                procRef.set(rp)
                val pfd = rp.inputStream
                FileInputStream(pfd.fileDescriptor).use { ins -> copy(ins, out) }
                try { pfd.close() } catch (_: Throwable) {}
                val rc = rp.waitFor()
                try { rp.destroy() } catch (_: Throwable) {}
                if (rc != 0) err = "shizuku exit=$rc ${String(out.toByteArray(), Charsets.UTF_8).take(160)}"
            } catch (e: Throwable) {
                err = "SHIZUKU-ERR: $e"
            }
        }
        t.start()
        try { t.join(timeoutMs) } catch (_: InterruptedException) {}
        if (t.isAlive) {
            err = "shizuku ${timeoutMs / 1000} 秒无响应"
            // 远端进程销毁（会顶掉读流阻塞的线程）；线程本身再 interrupt 一下
            try {
                val rp: Any? = procRef.get()
                if (rp != null) rp.javaClass.getMethod("destroy").invoke(rp)
            } catch (_: Throwable) { }
            t.interrupt()
        }
        lastErr = err
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private fun copy(ins: java.io.InputStream, out: ByteArrayOutputStream) {
        val buf = ByteArray(16384)
        while (true) {
            val n = ins.read(buf)
            if (n <= 0) break
            synchronized(out) { out.write(buf, 0, n) }
        }
    }
}
