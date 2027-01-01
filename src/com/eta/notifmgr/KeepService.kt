package com.eta.notifmgr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder

/**
 * 后台常驻（前台服务）：让进程不被系统当成普通后台清掉。
 *
 * 通知栏里那条就是它（接管模式下 = 聚合通知；没开接管 = 一条低优先级的「运行中」）。
 * 被划掉任务卡后 onTaskRemoved 里再把自己拉起来；开机由 BootReceiver 拉起。
 *
 * 注意：厂商的后台清理（Honor 的「应用启动管理」/ 电池优化）还是会掐死前台服务，
 * 所以引导页里会一并提示去加白名单。
 */
class KeepService : Service() {
    companion object {
        const val CHANNEL_IDLE = "keep_alive"

        @Volatile var running = false
            private set

        fun start(ctx: Context) {
            try {
                ctx.startForegroundService(Intent(ctx, KeepService::class.java))
            } catch (_: Throwable) { }
        }

        fun stop(ctx: Context) {
            try { ctx.stopService(Intent(ctx, KeepService::class.java)) } catch (_: Throwable) { }
        }

        /** 通知内容变了（开了/关了接管、聚合刷新）时，让前台服务换一条 */
        fun refresh(ctx: Context) {
            if (!running) return
            try { ctx.startService(Intent(ctx, KeepService::class.java)) } catch (_: Throwable) { }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        running = true
        try {
            startForeground(Capture.NID, build())
        } catch (_: Throwable) { }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 从最近任务划掉后自己回来（能不能成功取决于厂商后台策略）
        try { start(this) } catch (_: Throwable) { }
        super.onTaskRemoved(rootIntent)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun build(): Notification =
        if (Capture.enabled(this)) Capture.buildNotification(this) else idle()

    private fun idle(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL_IDLE, Str.s(R.string.keep_001), NotificationManager.IMPORTANCE_MIN)
            ch.description = Str.s(R.string.keep_002)
            ch.setShowBadge(false)
            ch.setSound(null, null)
            ch.enableVibration(false)
            nm.createNotificationChannel(ch)
        }
        return Notification.Builder(this, CHANNEL_IDLE)
            .setSmallIcon(android.R.drawable.ic_notification_clear_all)
            .setContentTitle(Str.s(R.string.keep_003))
            .setContentText(Str.s(R.string.keep_004))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(Capture.openHistory(this))
            .build()
    }
}
