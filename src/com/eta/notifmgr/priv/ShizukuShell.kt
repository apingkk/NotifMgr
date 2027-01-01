package com.eta.notifmgr.priv

import android.content.pm.PackageManager
import com.eta.notifmgr.Mode
import com.eta.notifmgr.R
import com.eta.notifmgr.Str
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.util.concurrent.atomic.AtomicReference

/**
 * Shizuku 通道：走远程 newProcess（ADB / root 启动的服务），进程在远端。
 * 超时要能拿到远端进程并真正销毁它（只 interrupt 线程的话远端 sh 会一直挂着）。
 */
object ShizukuShell : PrivShell {
    override val mode = Mode.SHIZUKU

    fun alive(): Boolean = try { Shizuku.pingBinder() } catch (t: Throwable) { false }

    fun granted(): Boolean = try {
        alive() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) { false }

    override fun exec(cmd: String, timeoutMs: Long): ExecResult {
        if (!alive()) return ExecResult(-1, "", Str.s(R.string.shellshizuku_001))
        if (!granted()) return ExecResult(-1, "", Str.s(R.string.shellshizuku_002))
        val out = ByteArrayOutputStream()
        var err = ""
        var code = -1
        val procRef = AtomicReference<Any?>(null)
        val t = Thread {
            try {
                val binder = Shizuku.getBinder()
                if (binder == null) { err = Str.s(R.string.shellshizuku_003); return@Thread }
                val svc = IShizukuService.Stub.asInterface(ShizukuBinderWrapper(binder))
                val rp = svc.newProcess(arrayOf("sh", "-c", cmd), null, null)
                procRef.set(rp)
                val pfd = rp.inputStream
                FileInputStream(pfd.fileDescriptor).use { ins -> copy(ins, out) }
                try { pfd.close() } catch (_: Throwable) {}
                val rc = rp.waitFor()
                code = rc
                try { rp.destroy() } catch (_: Throwable) {}
                if (rc != 0) err = "shizuku exit=$rc ${String(out.toByteArray(), Charsets.UTF_8).take(160)}"
            } catch (e: Throwable) {
                err = "SHIZUKU-ERR: $e"
            }
        }
        t.start()
        try { t.join(timeoutMs) } catch (_: InterruptedException) {}
        if (t.isAlive) {
            err = Str.s(R.string.shellshizuku_004, timeoutMs / 1000)
            code = -1
            // 远端进程销毁（会顶掉读流阻塞的线程）；线程本身再 interrupt 一下
            try {
                val rp: Any? = procRef.get()
                if (rp != null) rp.javaClass.getMethod("destroy").invoke(rp)
            } catch (_: Throwable) { }
            t.interrupt()
        }
        return ExecResult(code, String(out.toByteArray(), Charsets.UTF_8), err)
    }

    override fun probe(): Boolean = alive() && granted()

    private fun copy(ins: java.io.InputStream, out: ByteArrayOutputStream) {
        val buf = ByteArray(16384)
        while (true) {
            val n = ins.read(buf)
            if (n <= 0) break
            synchronized(out) { out.write(buf, 0, n) }
        }
    }
}
