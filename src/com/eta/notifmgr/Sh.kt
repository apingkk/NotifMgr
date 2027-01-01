package com.eta.notifmgr

import android.content.Context
import android.content.pm.PackageManager
import com.eta.notifmgr.priv.RootShell
import com.eta.notifmgr.priv.ShizukuShell
import rikka.shizuku.Shizuku

/** 管理通知用到的特权来源：普通（通知使用权）/ Shizuku / Root */
enum class Mode(val key: String) {
    NORMAL("normal"), SHIZUKU("shizuku"), ROOT("root");

    /** 下面三个都是按需取（不在枚举初始化时定死）：进程存活期间换语言也能跟着变 */
    val title: String get() = when (this) {
        NORMAL -> Str.s(R.string.sh_001); SHIZUKU -> "Shizuku"; ROOT -> "Root"
    }
    val short: String get() = when (this) {
        NORMAL -> Str.s(R.string.sh_002); SHIZUKU -> "Shizuku"; ROOT -> "Root"
    }
    val desc: String get() = when (this) {
        NORMAL -> Str.s(R.string.sh_003); SHIZUKU -> Str.s(R.string.sh_004); ROOT -> Str.s(R.string.sh_005)
    }
}

/**
 * 权限模式的配置与状态。
 * 真正跑命令在 priv/ 下三个 PrivShell 实现里（Privilege.of(ctx).exec(cmd)），这里不再做分发。
 */
object Sh {
    private const val FILE = "cfg"
    private const val K_MODE = "mode"
    const val REQ_SHIZUKU = 1001

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun mode(c: Context): Mode? =
        sp(c).getString(K_MODE, null)?.let { s -> Mode.values().firstOrNull { it.key == s } }

    fun setMode(c: Context, m: Mode) {
        sp(c).edit().putString(K_MODE, m.key).apply()
        ChanStore.invalidate()
    }

    // ---------------- Shizuku（薄封装，实现在 priv/ShizukuShell） ----------------

    fun shizukuAlive(): Boolean = ShizukuShell.alive()

    fun shizukuGranted(): Boolean = ShizukuShell.granted()

    fun requestShizukuPermission() {
        try {
            if (shizukuAlive() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(REQ_SHIZUKU)
            }
        } catch (_: Throwable) { }
    }

    // ---------------- 切换前先实测 ----------------

    /**
     * 切换前先试一下能不能用：能用的才写入 mode。
     * 返回 null = 切换成功；否则返回原因（此时 mode 不变）
     */
    fun trySetMode(c: Context, m: Mode): String? {
        when (m) {
            Mode.NORMAL -> {}
            Mode.SHIZUKU -> {
                if (!shizukuAlive()) return Str.s(R.string.sh_006)
                if (!shizukuGranted()) { requestShizukuPermission(); return Str.s(R.string.sh_007) }
            }
            Mode.ROOT -> {
                val r = RootShell.exec("id -u", 3000)
                if (r.out.trim() != "0") {
                    rootProbeOk = false
                    rootProbeAt = System.currentTimeMillis()
                    return Str.s(R.string.sh_008, r.err.take(80).ifEmpty { Str.s(R.string.misc_004) })
                }
                rootProbeOk = true
                rootProbeAt = System.currentTimeMillis()
            }
        }
        setMode(c, m)
        return null
    }

    // ---------------- 状态 ----------------

    /** Root 探测结果缓存 5 秒：设置页反复刷新时不再每次都起一次 su */
    @Volatile private var rootProbeAt = 0L
    @Volatile private var rootProbeOk = false

    private fun rootUsable(): Boolean {
        val now = System.currentTimeMillis()
        if (now >= rootProbeAt && now - rootProbeAt < 5_000) return rootProbeOk
        val ok = RootShell.probe()
        rootProbeOk = ok
        rootProbeAt = now
        return ok
    }

    /** 当前模式是否真的可用（结构化判断；界面/自检用它，不要去对 status(c) 的文案做 startsWith） */
    fun usable(c: Context): Boolean = when (mode(c)) {
        null -> false
        Mode.NORMAL -> true
        Mode.ROOT -> rootUsable()
        Mode.SHIZUKU -> shizukuAlive() && shizukuGranted()
    }

    /** 当前模式是否可用（给设置页显示状态用） */
    fun status(c: Context): String = when (mode(c)) {
        null -> Str.s(R.string.sh_009)
        Mode.NORMAL -> Str.s(R.string.sh_010)
        Mode.ROOT -> if (rootUsable()) Str.s(R.string.sh_011) else Str.s(R.string.sh_012)
        Mode.SHIZUKU -> when {
            !shizukuAlive() -> Str.s(R.string.sh_013)
            !shizukuGranted() -> Str.s(R.string.sh_014)
            else -> Str.s(R.string.sh_015)
        }
    }
}
