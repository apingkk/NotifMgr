package com.eta.notifmgr

import android.content.Context
import android.content.pm.PackageManager
import com.eta.notifmgr.priv.RootShell
import com.eta.notifmgr.priv.ShizukuShell
import rikka.shizuku.Shizuku

/** 管理通知用到的特权来源：普通（通知使用权）/ Shizuku / Root */
enum class Mode(val key: String, val title: String, val short: String, val desc: String) {
    NORMAL("normal", "普通（通知使用权）", "普通", "只使用通知使用权：能查看并关闭通知、按渠道延时和屏蔽；读不到通知总开关和全部渠道"),
    SHIZUKU("shizuku", "Shizuku", "Shizuku", "通过 Shizuku（ADB / root 启动的服务）读取通知总开关、全部渠道；需装 Shizuku 并授权"),
    ROOT("root", "Root", "Root", "通过 su 读取通知总开关、全部渠道；需在 KernelSU / Magisk 里给本应用授权")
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
                if (!shizukuAlive()) return "没检测到 Shizuku（要先装 Shizuku 并用 ADB/root 启动服务）"
                if (!shizukuGranted()) { requestShizukuPermission(); return "已向 Shizuku 申请权限，允许后会自动生效" }
            }
            Mode.ROOT -> {
                val r = RootShell.exec("id -u", 3000)
                if (r.out.trim() != "0") {
                    rootProbeOk = false
                    rootProbeAt = System.currentTimeMillis()
                    return "su 不可用：${r.err.take(80).ifEmpty { "未授权或弹窗被拒绝" }}"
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

    /** 当前模式是否可用（给设置页显示状态用） */
    fun status(c: Context): String = when (mode(c)) {
        null -> "未选择"
        Mode.NORMAL -> "可用（只靠通知使用权）"
        Mode.ROOT -> if (rootUsable()) "可用（su 正常）" else "不可用：su 被拒绝或未授权"
        Mode.SHIZUKU -> when {
            !shizukuAlive() -> "不可用：Shizuku 未安装 / 服务未运行"
            !shizukuGranted() -> "未授权：点这里向 Shizuku 申请权限"
            else -> "可用（Shizuku 已授权）"
        }
    }
}
