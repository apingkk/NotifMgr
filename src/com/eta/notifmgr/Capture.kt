package com.eta.notifmgr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * 「接管通知」：把通知从通知栏收进本应用（历史通知），用一条常驻聚合通知代替。
 *
 * 原理：不是拦截（系统没有拦截 API），而是「收到 → 记历史 → cancelNotification → 更新聚合通知」。
 * 所以声音/振动/横幅已经发生了，只是通知栏里不留痕。
 *
 * 不做接管的：常驻通知（FLAG_ONGOING_EVENT，系统拒绝撤销）、本应用自己的通知、白名单包、
 * 以及短时间反复重发的包（防死循环，见 noteCancel）。
 */
object Capture {
    private const val FILE = "cfg"
    private const val KEY_ON = "capture_all"
    private const val KEY_ALLOW = "capture_allow"
    private const val KEY_COUNT = "capture_count"
    const val CHANNEL = "capture_agg"
    const val NID = 0x4350

    private val main = Handler(Looper.getMainLooper())
    private var lastPost = 0L
    private var pendingPost = false

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun enabled(c: Context): Boolean = sp(c).getBoolean(KEY_ON, false)

    fun setEnabled(c: Context, on: Boolean) {
        sp(c).edit().putBoolean(KEY_ON, on).putInt(KEY_COUNT, 0).apply()
        if (on) {
            ensureChannel(c)
            update(c)
            // 把通知栏里已经堆着的非持续通知也清一次
            try { ListenerService.instance?.sweepCapture() } catch (_: Throwable) { }
        } else {
            cancel(c)
        }
        KeepService.refresh(c)
    }

    // ---------------- 白名单 ----------------

    fun allow(c: Context): Set<String> =
        sp(c).getStringSet(KEY_ALLOW, emptySet())?.toSet() ?: emptySet()

    /**
     * 白名单键：`包名`（整个应用放行）或 `包名|渠道ID`（只放行这个渠道）。
     * 例：com.tencent.mm 全放行；com.tencent.mm|call 只放行通话渠道。
     */
    fun isAllowed(c: Context, pkg: String, channel: String?): Boolean {
        val a = allow(c)
        if (a.contains(pkg)) return true
        if (!channel.isNullOrEmpty() && a.contains("$pkg|$channel")) return true
        return false
    }

    fun addAllow(c: Context, pkg: String) {
        val s = allow(c).toMutableSet()
        if (s.add(pkg.trim())) sp(c).edit().putStringSet(KEY_ALLOW, s).apply()
    }

    fun removeAllow(c: Context, pkg: String) {
        val s = allow(c).toMutableSet()
        if (s.remove(pkg)) sp(c).edit().putStringSet(KEY_ALLOW, s).apply()
    }

    fun clearAllow(c: Context) {
        sp(c).edit().putStringSet(KEY_ALLOW, emptySet()).apply()
    }

    // ---------------- 死循环保护 ----------------

    /** 每个包最近被取消的时间戳（毫秒） */
    private val recent = HashMap<String, ArrayDeque<Long>>()
    /** 命中死循环保护的包 → 暂停接管的截止时间 */
    private val pausedUntil = HashMap<String, Long>()

    /** 接管成功一条：计数 +1 并刷新聚合通知 */
    fun noteCaptured(c: Context) {
        bumpCount(c)
        update(c)
    }

    /** 记一次取消；同一包 10 秒内 ≥4 次就暂停接管 60 秒（App 在反复重发） */
    fun noteCancel(pkg: String) {
        val now = System.currentTimeMillis()
        val q = recent.getOrPut(pkg) { ArrayDeque() }
        q.addLast(now)
        while (q.isNotEmpty() && now - q.first() > 10_000L) q.removeFirst()
        if (q.size >= 4) {
            pausedUntil[pkg] = now + 60_000L
            q.clear()
        }
    }

    fun isPaused(pkg: String): Boolean {
        val until = pausedUntil[pkg] ?: return false
        if (System.currentTimeMillis() > until) {
            pausedUntil.remove(pkg)
            return false
        }
        return true
    }

    /** 这条通知要不要接管 */
    fun shouldCapture(c: Context, pkg: String, channel: String?, ongoing: Boolean): Boolean {
        if (!enabled(c)) return false
        if (pkg == c.packageName) return false          // 自己的通知不接管
        if (ongoing) return false                        // 常驻通知系统拒绝撤销，跳过
        if (isAllowed(c, pkg, channel)) return false      // 白名单放行（整包或某渠道）
        if (isPaused(pkg)) return false                  // 死循环保护
        return true
    }

    // ---------------- 聚合通知 ----------------

    private fun nm(c: Context) = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun ensureChannel(c: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, "已接管的通知", NotificationManager.IMPORTANCE_LOW)
            ch.description = "把通知栏里的通知收进本应用后，用这条常驻通知汇总"
            ch.setShowBadge(false)
            ch.setSound(null, null)
            ch.enableVibration(false)
            nm(c).createNotificationChannel(ch)
        }
    }

    /** 本次开启接管以来收了多少条（标题里的数字） */
    fun capturedCount(c: Context): Int = sp(c).getInt(KEY_COUNT, 0)

    private fun bumpCount(c: Context) {
        try {
            val sp = sp(c)
            sp.edit().putInt(KEY_COUNT, sp.getInt(KEY_COUNT, 0) + 1).apply()
        } catch (_: Throwable) { }
    }

    /** 更新聚合通知（节流：1 秒内多次触发只发一次） */
    fun update(c: Context) {
        if (!enabled(c)) return
        val app = c.applicationContext
        val now = System.currentTimeMillis()
        if (now - lastPost < 1000L) {
            if (!pendingPost) {
                pendingPost = true
                main.postDelayed({
                    pendingPost = false
                    post(app)
                }, 1000L - (now - lastPost))
            }
            return
        }
        lastPost = now
        post(app)
    }

    /** 聚合通知的内容（前台服务 KeepService 也用它） */
    fun buildNotification(c: Context): Notification {
        ensureChannel(c)
        val list = History.all(c)
        val total = capturedCount(c)
        val recent = list.take(5)
        val title = if (total > 0) "已收 $total 条通知" else "接管中 · 暂无新通知"

        val b = Notification.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_notification_clear_all)
            .setContentTitle(title)
            .setContentText(recent.joinToString(" · ") { g ->
                "${AppMeta.label(c.packageManager, g.pkg)}"
            }.ifEmpty { "点开查看历史通知" })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(openHistory(c))

        if (recent.isNotEmpty()) {
            val st = Notification.InboxStyle().setBigContentTitle(title)
            recent.forEach { g ->
                val app = AppMeta.label(c.packageManager, g.pkg)
                val t = g.title.ifEmpty { g.latestText }.ifEmpty { "（无标题）" }
                st.addLine("$app：$t")
            }
            b.setStyle(st)
        }
        return b.build()
    }

    private fun post(c: Context) {
        if (!enabled(c)) return
        try {
            nm(c).notify(NID, buildNotification(c))
        } catch (_: Throwable) { }
    }

    fun openHistory(c: Context): PendingIntent? {
        val i = Intent(c, HistoryActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        return PendingIntent.getActivity(c, 0, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun cancel(c: Context) {
        try { nm(c).cancel(NID) } catch (_: Throwable) { }
    }
}
