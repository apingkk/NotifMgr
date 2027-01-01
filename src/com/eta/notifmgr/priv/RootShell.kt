package com.eta.notifmgr.priv

import com.eta.notifmgr.Mode
import com.eta.notifmgr.R
import com.eta.notifmgr.Str
import java.io.ByteArrayOutputStream

/**
 * Root 通道：每条命令起一次 /system/bin/su -c，用完即走。
 * 刻意不留常驻 root 会话（常驻 uid=0 进程是长期暴露面，还要管心跳/重连/授权被撤销）。
 */
object RootShell : PrivShell {
    override val mode = Mode.ROOT
    private const val SU = "/system/bin/su"

    override fun exec(cmd: String, timeoutMs: Long): ExecResult {
        val out = ByteArrayOutputStream()
        var err = ""
        var code = -1
        val p = arrayOfNulls<Process>(1)
        val t = Thread {
            try {
                val pr = ProcessBuilder(SU, "-c", cmd).redirectErrorStream(true).start()
                p[0] = pr
                copy(pr.inputStream, out)
                val rc = pr.waitFor()
                code = rc
                if (rc != 0) err = "su exit=$rc ${String(out.toByteArray(), Charsets.UTF_8).take(160)}"
            } catch (e: Throwable) {
                err = "EXEC-ERR: $e"
            }
        }
        t.start()
        try { t.join(timeoutMs) } catch (_: InterruptedException) {}
        if (t.isAlive) {
            err = Str.s(R.string.shellroot_001, timeoutMs / 1000)
            code = -1
            try { p[0]?.inputStream?.close() } catch (_: Throwable) {}
            try { p[0]?.errorStream?.close() } catch (_: Throwable) {}
            try { p[0]?.destroy() } catch (_: Throwable) {}
            t.interrupt()
        }
        return ExecResult(code, String(out.toByteArray(), Charsets.UTF_8), err)
    }

    override fun probe(): Boolean {
        val r = exec("id -u", 3000)
        return r.ok && r.out.trim() == "0"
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
