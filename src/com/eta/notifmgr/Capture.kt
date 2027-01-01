package com.eta.notifmgr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.concurrent.ConcurrentHashMap

/**
 * 「接管通知」：把通知从通知栏收进本应用（历史通知），用一条常驻聚合通知代替。
 *
 * 原理：不是拦截（系统没有拦截 API），而是「收到 → 记历史 → snoozeNotification(24h) → 更新聚合通知」。
 * 用 snooze 而不是 cancel：通知还在系统里（只是被延后隐藏），进 App 时
 * snoozeNotification(key, 1) 能让**原通知原样回到通知栏**（原 App 的图标/内容/点击都在）。
 * 如果一直不放回，24h 后系统也会自动让它回来，不会丢。
 *
 * 常驻 / 前台服务通知（FLAG_ONGOING_EVENT）同样接管：cancel 会被系统拒绝，但 snooze 可以，
 * 所以统一走 snooze；想留在状态栏的应用加进白名单即可。
 * 不做接管的：本应用自己的通知、白名单包（整包或某渠道）、短时间反复重发的包（防死循环，见 noteCancel）。
 */
object Capture {
    private const val FILE = "cfg"
    private const val KEY_ON = "capture_all"
    private const val KEY_ALLOW = "capture_allow"
    private const val KEY_COUNT = "capture_count"
    private const val KEY_EXPANDED = "noti_expanded"
    const val ACTION_TOGGLE = "com.eta.notifmgr.ACTION_TOGGLE_EXPANDED"
    const val CHANNEL = "capture_agg"
    const val NID = 0x4350
    /** 收纳 = snooze 这么久；到期系统自动放回（兜底，不放回也不会丢） */
    const val CAPTURE_SNOOZE_MS = 24 * 3600_000L

    /** 被收纳（已 snooze、还没放回）的通知 key */
    private val heldKeys = java.util.Collections.synchronizedSet(HashSet<String>())
    /** 已放回、正在通知栏里正常显示的 key（避免又被收纳） */
    private val releasedKeys = java.util.Collections.synchronizedSet(HashSet<String>())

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
    // ---------------- 收纳 / 释放 状态 ----------------

    /** 记下「这条被我们收纳了」（等放回） */
    fun hold(key: String) {
        releasedKeys.remove(key)
        heldKeys.add(key)
    }

    /** 解除「收纳中」标记（不再算 held，但也不进 releasedKeys —— 之后还能再被接管） */
    fun clearHeld(key: String) {
        heldKeys.remove(key)
    }

    /** 是否仍被收纳着（snooze 掉的、还没放回） */
    fun isHeld(key: String): Boolean = heldKeys.contains(key) && !releasedKeys.contains(key)

    /** 放回后标记：不再被收纳；并记下时间戳，用来识别「释放回来的同一条通知」避免重复记历史 */
    fun markReleased(key: String) {
        heldKeys.remove(key)
        releasedKeys.add(key)
        val now = System.currentTimeMillis()
        justReleased[key] = now
        // 顺手清掉 10 秒前的老记录，避免长期运行后 map 只增不减
        if (justReleased.size > 64) {
            justReleased.entries.removeAll { now - it.value > 10_000L }
        }
    }

    /** key → 释放（snooze(1) 让它回来）的时间戳；只用于 10 秒窗口内识别回调 */
    private val justReleased = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** 这条 key 是不是用户手动释放回通知栏的（不再自动收纳；重新被收纳后 hold() 会清掉） */
    fun isReleased(key: String): Boolean = releasedKeys.contains(key)

    /** 这条 key 是不是刚刚被我们释放回来的（10 秒内） */
    fun wasJustReleased(key: String?): Boolean {
        if (key == null) return false
        val t = justReleased[key] ?: return false
        val ok = System.currentTimeMillis() - t < 10_000L
        if (!ok) justReleased.remove(key)
        return ok
    }

    /** 通知真的没了（被用户清掉/被 App 撤掉）：清掉两边的记录 */
    fun forgetKey(key: String) {
        if (isHeld(key)) return          // 是我们 snooze 的（系统也会回调 removed），保留 held 记着
        heldKeys.remove(key)
        releasedKeys.remove(key)
    }

    fun shouldCapture(c: Context, pkg: String, channel: String?, ongoing: Boolean, key: String? = null): Boolean {
        if (!enabled(c)) return false
        if (pkg == c.packageName) return false          // 自己的通知不接管
        // 常驻 / 前台服务通知现在也能接管：cancel 会被系统拒绝，但 snooze 可以（实测 Android 16 生效），
        // 所以收纳统一走 snooze，常驻不再单独排除；想留在状态栏的应用加白名单即可。
        if (isAllowed(c, pkg, channel)) return false      // 白名单放行（整包或某渠道）
        if (isPaused(pkg)) return false                  // 死循环保护
        if (key != null && releasedKeys.contains(key)) return false   // 刚放回的不再收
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

    // ---------------- 展开 / 折叠 ----------------

    /** 通知展开区是否显示「一条条」列表（默认展开） */
    fun expanded(c: Context): Boolean = sp(c).getBoolean(KEY_EXPANDED, true)

    /** 切换展开 / 折叠：立即重发聚合通知（不等 1 秒节流） */
    fun toggleExpanded(c: Context) {
        val app = c.applicationContext
        sp(app).edit().putBoolean(KEY_EXPANDED, !expanded(app)).apply()
        lastPost = 0L
        post(app)
        KeepService.refresh(app)
    }

    /** 切换按钮的 PendingIntent（广播给自己） */
    private fun toggleIntent(c: Context): PendingIntent {
        val i = Intent(ACTION_TOGGLE).setClass(c, NotiActionReceiver::class.java)
        return PendingIntent.getBroadcast(c, 1, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    /** 应用图标 → 小 Bitmap（MessagingStyle 的 Person 头像用），按包名缓存 */
    private val iconCache = ConcurrentHashMap<String, Bitmap>()

    private fun appIconBitmap(c: Context, pkg: String): Bitmap? {
        iconCache[pkg]?.let { return it }
        val d = try { c.packageManager.getApplicationIcon(pkg) } catch (_: Throwable) { null } ?: return null
        val size = (c.resources.displayMetrics.density * 36f).toInt().coerceAtLeast(48)
        return try {
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            d.setBounds(0, 0, size, size)
            d.draw(cv)
            if (iconCache.size > 100) iconCache.clear()
            iconCache[pkg] = bmp
            bmp
        } catch (_: Throwable) { null }
    }

    /** 本次开启接管以来收了多少条（标题里的数字） */
    fun capturedCount(c: Context): Int = sp(c).getInt(KEY_COUNT, 0)

    /** 把「已收 N 条」计数清零并刷新聚合通知（清除当前通知时用，否则状态栏还挂着旧数字） */
    fun resetCount(c: Context) {
        val app = c.applicationContext
        sp(app).edit().putInt(KEY_COUNT, 0).apply()
        update(app)
        KeepService.refresh(app)
    }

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
        val exp = expanded(c)
        val title = if (total > 0) "已收 $total 条通知" else "接管中 · 暂无新通知"
        val labels = list.take(5).map { AppMeta.label(c.packageManager, it.pkg) }

        val b = Notification.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_notification_clear_all)
            .setContentTitle(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(openSheet(c))

        // 展开态：MessagingStyle → 系统画成「一条条带圆形应用图标的行」（API 28+）
        if (exp && list.isNotEmpty() && Build.VERSION.SDK_INT >= 28) {
            val me = android.app.Person.Builder().setName("通知管理器").build()
            val st = Notification.MessagingStyle(me).setConversationTitle(title)
            list.take(6).reversed().forEach { g ->
                val app = AppMeta.label(c.packageManager, g.pkg)
                val pb = android.app.Person.Builder().setName(app)
                appIconBitmap(c, g.pkg)?.let { pb.setIcon(Icon.createWithBitmap(it)) }
                val text = listOf(g.title, g.latestText).filter { it.isNotEmpty() }.joinToString(" ")
                    .ifEmpty { "（无内容）" }
                st.addMessage(text, g.lastTs, pb.build())
            }
            b.setStyle(st)
            b.setContentText(labels.joinToString(" · "))
        } else if (list.isNotEmpty()) {
            // 折叠态（或低版本）：一行摘要
            b.setContentText(labels.joinToString(" · ").ifEmpty { "点开查看通知" })
            val st = Notification.InboxStyle().setBigContentTitle(title)
            list.take(5).forEach { g ->
                val app = AppMeta.label(c.packageManager, g.pkg)
                val t = g.title.ifEmpty { g.latestText }.ifEmpty { "（无标题）" }
                st.addLine("$app：$t")
            }
            b.setStyle(st)
        } else {
            b.setContentText("点开查看通知")
        }

        // 展开 / 折叠 按钮（展开区的操作按钮行）
        val label = if (exp) "折叠" else "展开"
        val iconRes = if (exp) android.R.drawable.arrow_down_float else android.R.drawable.arrow_up_float
        b.addAction(Notification.Action.Builder(
            Icon.createWithResource(c, iconRes), label, toggleIntent(c)).build())
        return b.build()
    }

    private fun post(c: Context) {
        if (!enabled(c)) return
        try {
            nm(c).notify(NID, buildNotification(c))
        } catch (_: Throwable) { }
    }

    /** 点通知 → 弹出底部卡片面板（NotiSheetActivity） */
    fun openSheet(c: Context): PendingIntent? {
        val i = Intent(c, NotiSheetActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        return PendingIntent.getActivity(c, 2, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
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
