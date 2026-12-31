package com.eta.notifmgr

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 开机 / 本应用更新后把常驻服务拉起来，并尽量把通知监听器重新绑上。
 *
 * 监听器重绑：Root / Shizuku 模式下跑 `cmd notification allow_listener`（和 App 里 tryRebind 一样）；
 * 普通模式只能等用户打开 App。开机后 root 可能还没拿到（DFroot 临时 root 要手动提权），这时就跳过。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context?, intent: Intent?) {
        val c = ctx?.applicationContext ?: return
        if (!Keep.alive(c)) return
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                KeepService.start(c)
                tryRebind(c)
            }
        }
    }

    private fun tryRebind(c: Context) {
        val m = Sh.mode(c)
        if (m != Mode.ROOT && m != Mode.SHIZUKU) return
        val comp = android.content.ComponentName(c, ListenerService::class.java).flattenToString()
        try {
            Thread {
                try { com.eta.notifmgr.priv.Privilege.of(c).exec("cmd notification allow_listener $comp", 8000L) } catch (_: Throwable) { }
            }.start()
        } catch (_: Throwable) { }
    }
}

/** 后台常驻的开关（cfg prefs） */
object Keep {
    private const val KEY = "keep_alive"

    fun alive(c: Context): Boolean =
        c.getSharedPreferences("cfg", Context.MODE_PRIVATE).getBoolean(KEY, true)

    fun setAlive(c: Context, on: Boolean) {
        c.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
        if (on) KeepService.start(c) else KeepService.stop(c)
    }
}
