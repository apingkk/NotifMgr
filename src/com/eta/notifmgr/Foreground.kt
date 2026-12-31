package com.eta.notifmgr

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import com.eta.notifmgr.priv.Privilege

/**
 * 回到前台时要干的公共事（消息页 / 应用页都调它，别各写一份）：
 *  - 保活：后台常驻服务开着就把它拉起来
 *  - 监听器：连着就按系统通知栏对齐一次（syncActive）；掉线就请求重绑
 *  - 自动检查更新（24h 最多一次，失败静默）
 */
object Foreground {
    private var lastRebindAt = 0L
    private var rebindBusy = false

    /** 是否正在重绑（界面上显示「正在重新连接…」用） */
    fun isRebinding(): Boolean = rebindBusy

    fun granted(c: Context): Boolean {
        val s = Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: return false
        return s.contains(c.packageName)
    }

    fun onResume(a: Activity) {
        // 保活：后台常驻服务（开关在 设置 → 权限与后台 / 引导页里）
        if (Keep.alive(a)) KeepService.start(a)

        val g = granted(a)
        // 回到前台时用系统的 activeNotifications 重建一次列表（断连期间的增删都对齐）
        if (g && ListenerService.connected) {
            try { ListenerService.syncActive() } catch (_: Throwable) { }
        }
        // 系统（尤其 Honor 的夜间清理）杀掉进程后监听器不会自动重连：回到前台时主动请求重绑
        if (g && !ListenerService.connected) rebind(a, force = true)

        autoCheckUpdate(a)
    }

    /**
     * 监听器掉线后让它重新连上。
     *
     * 背景：AOSP 会记住绑定关系并在进程重启后自动重连，但 Honor 的夜间清理（PowerGenie 睡眠清理）
     * 会把进程连同绑定一起清掉；此时 `requestRebind()` 走的是 ManagedServices.setComponentState()，
     * 发现该监听器本来就不在「snoozed」表里就直接 return，等于没做事（AOSP 16 实测）。
     * 真正有效的是让系统重新走一遍 enable 流程：`cmd notification allow_listener <组件>`，
     * 这一步需要 shell(2000) 或 root(0)，所以只有 Root / Shizuku 模式能做；普通模式只能提示用户去系统设置里重开一次。
     *
     * 节流：非强制时 8 秒最多一次；root/shizuku 的 su 调用放到后台线程。
     */
    fun rebind(a: Activity, force: Boolean = false, onDone: (() -> Unit)? = null): Boolean {
        val now = System.currentTimeMillis()
        if (!force && now - lastRebindAt < 8000) return false
        if (rebindBusy) return false
        lastRebindAt = now
        // 1) 标准 API：系统把监听器 snooze 掉的情况下有效，先试一下（便宜）
        try {
            NotificationListenerService.requestRebind(ComponentName(a, ListenerService::class.java))
        } catch (_: Throwable) {}
        // 2) Root / Shizuku：用 shell 语义的 allow_listener 重新触发绑定（实测有效）
        val m = Sh.mode(a)
        if (m == Mode.ROOT || m == Mode.SHIZUKU) {
            rebindBusy = true
            val comp = ComponentName(a, ListenerService::class.java).flattenToString()
            Diag.d(a, "rebind requested force=$force mode=${m.key}")
            val app = a.applicationContext
            Thread {
                val r = Privilege.of(app).exec("cmd notification allow_listener $comp", 8000)
                Diag.d(app, "rebind result err=${r.errOrEmpty().ifEmpty { "ok" }} connected=${ListenerService.connected}")
                a.runOnUiThread {
                    rebindBusy = false
                    if (!a.isFinishing && !a.isDestroyed) onDone?.invoke()
                }
            }.start()
        }
        return true
    }

    /** 自动检查更新：后台线程，24h 最多一次；发现新版弹一次对话框（关掉开关 or 跳过此版本就不再提示） */
    fun autoCheckUpdate(a: Activity) {
        if (!Update.shouldAutoCheck(a)) return
        val app = a.applicationContext
        Thread {
            val r = Update.check(app)
            if (!r.ok) return@Thread        // 自动检查失败不打扰（离线/被墙都静默）
            Update.markChecked(app)
            if (r.hasNew && r.info != null) {
                a.runOnUiThread {
                    if (!a.isFinishing && !a.isDestroyed) a.showUpdateDialog(r.info!!, M3.of(a), auto = true)
                }
            }
        }.start()
    }
}
