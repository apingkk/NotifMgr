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
import android.view.View
import android.widget.RemoteViews
import java.util.concurrent.ConcurrentHashMap

/**
 * 「接管通知」：把通知从通知栏收进本应用（历史通知），用一条常驻聚合通知代替。
 *
 * 原理：不是拦截（系统没有拦截 API），而是「收到 → 记历史 → 从通知栏拿掉 → 更新聚合通知」。
 *
 * 拿掉的方式分两种（v1.11.0 起）：
 * - 普通通知：cancelNotification 直接撤销。**不能用 snooze**：snooze 会让系统把这个槽位（key）
 *   压住 24h，期间同一槽位的新通知被系统继续延后、监听器根本收不到（实测：清除全部后，
 *   分身微信和各种推送全部静默）。代价是撤销的普通通知不能原样放回（历史记录仍在）。
 * - 常驻 / 前台服务通知（FLAG_ONGOING_EVENT）：cancel 会被系统拒绝，只能 snoozeNotification(24h) 收纳，
 *   可以原样放回；想一直显示就把它加进白名单（放行）。
 * 不做接管的：本应用自己的通知、白名单包（整包或某渠道）、短时间反复重发的包（防死循环，见 noteCancel）。
 */
object Capture {
    private const val FILE = "cfg"
    private const val KEY_ON = "capture_all"
    private const val KEY_ALLOW = "capture_allow"
    private const val KEY_COUNT = "capture_count"
    const val ACTION_CLEAR_ALL = "com.eta.notifmgr.ACTION_CLEAR_ALL"
    const val CHANNEL = "capture_agg"
    const val NID = 0x4350
    /** 收纳 = snooze 这么久；到期系统自动放回（兜底，不放回也不会丢） */
    const val CAPTURE_SNOOZE_MS = 24 * 3600_000L

    // ---------------- 收纳 / 放回状态（CapState + 持久化） ----------------
    // 单一串行入口：所有改状态的事件都从 dispatch() 进，锁内 reduce 完立刻存盘（capstate prefs）。
    // 进程重启后 state 由 CapStore.load 恢复，再由 reconcile() 和 History 对账（状态只是加速器，不是真相）。
    private val stateLock = Any()
    @Volatile private var state: CapState = CapState()
    @Volatile private var appCtx: Context? = null
    private var stateLoaded = false

    /** 记住 application context（不持有 Activity）。任何带 Context 的入口都会调一次 */
    private fun bind(c: Context) {
        appCtx = c.applicationContext
    }

    /** 给没有 Context 参数的调用方补绑一次（如 releaseHeld 里） */
    fun attach(c: Context) = bind(c)

    /** 首次使用时从 capstate prefs 读回来，并清掉过期条目（只能在 stateLock 内调） */
    private fun ensureLoadedLocked() {
        if (stateLoaded) return
        val c = appCtx ?: return          // 还没绑定 Context：先按空状态跑，等有 Context 再读盘
        state = CapStore.load(c).reduce(CapEvent.Prune(System.currentTimeMillis()))
        stateLoaded = true
    }

    /** 唯一改状态的入口：reduce 之后立刻持久化（apply 异步写，量小） */
    private fun dispatch(ev: CapEvent) {
        val next: CapState
        val c: Context?
        synchronized(stateLock) {
            ensureLoadedLocked()
            next = state.reduce(ev)
            state = next
            c = appCtx
        }
        if (c != null) CapStore.save(c, next)
    }

    private val main = Handler(Looper.getMainLooper())
    private var lastPost = 0L
    private var pendingPost = false

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun enabled(c: Context): Boolean {
        bind(c)
        return sp(c).getBoolean(KEY_ON, false)
    }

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
     * 白名单键（按用户空间分开，主空间与分身互不影响）：
     *   `包名`               主空间应用整体放行      `包名|渠道ID`      主空间某渠道
     *   `包名|u128`          分身空间应用整体放行    `包名|渠道ID|u128` 分身空间某渠道
     * 例：com.tencent.mm 放行主空间微信；com.tencent.mm|u128 放行分身微信。
     */
    fun appKey(pkg: String, userId: Int): String = if (userId == 0) pkg else "$pkg|u$userId"

    fun chanKey(pkg: String, channel: String, userId: Int): String =
        if (userId == 0) "$pkg|$channel" else "$pkg|$channel|u$userId"

    fun isAllowed(c: Context, pkg: String, channel: String?, userId: Int = 0): Boolean {
        bind(c)
        val a = allow(c)
        if (a.contains(appKey(pkg, userId))) return true
        if (!channel.isNullOrEmpty() && a.contains(chanKey(pkg, channel, userId))) return true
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

    /**
     * 把该包（某用户空间，可选只看某个渠道）已被收纳、还 snooze 在系统里的通知立刻释放回通知栏，返回条数。
     * 放行（勾选白名单）后调用：白名单只对「之后到达」的通知生效，已收纳的要主动放回。
     */
    fun releaseHeldNow(c: Context, pkg: String, userId: Int = 0, channel: String? = null): Int {
        bind(c)
        val pend = History.pendingRelease(c, includeOngoing = true)
            .filter { it.pkg == pkg && it.userId == userId && (channel == null || it.channel == channel) }
        if (pend.isEmpty()) return 0
        var n = 0
        pend.forEach { g ->
            if (ListenerService.releaseHeld(g.fkey)) { History.markReleased(c, g.key()); n++ }
        }
        return n
    }

    /**
     * 某个应用在某个用户空间里所有「渠道级」放行键（`包名|渠道ID` / `包名|渠道ID|uN`），
     * 不含整包键（`包名`）与整包分身键（`包名|uN`）。
     */
    fun channelAllowKeys(c: Context, pkg: String, userId: Int = 0): List<String> {
        val out = ArrayList<String>()
        for (k in allow(c)) {
            val parts = k.split('|')
            if (parts.size < 2 || parts[0] != pkg) continue
            val last = parts.last()
            val hasUser = parts.size >= 3 && last.length > 1 && last[0] == 'u' && last.substring(1).all { it.isDigit() }
            val end = if (hasUser) parts.size - 1 else parts.size
            if (end < 2) continue                       // pkg|uN = 整包分身键，不是渠道键
            val uid = if (hasUser) last.substring(1).toIntOrNull() ?: 0 else 0
            if (uid != userId) continue
            out.add(k)
        }
        return out.sorted()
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

    // ---------------- 收纳 / 释放 状态 ----------------

    /** 记下「这条被我们收纳了」（等放回） */
    fun hold(key: String) = dispatch(CapEvent.Hold(key, System.currentTimeMillis()))

    /** 解除「收纳中」标记（不再算 held，但也不进 released —— 之后还能再被接管） */
    fun clearHeld(key: String) = dispatch(CapEvent.ClearHeld(key))

    /** 是否仍被收纳着（snooze 掉的、还没放回） */
    fun isHeld(key: String): Boolean {
        synchronized(stateLock) { ensureLoadedLocked() }
        return state.isHeld(key)
    }

    /** 放回后标记：不再被收纳；并记下时间戳，用来识别「释放回来的同一条通知」避免重复记历史 */
    fun markReleased(key: String) = dispatch(CapEvent.Release(key, System.currentTimeMillis()))

    /** 这条 key 是不是用户手动释放回通知栏的（不再自动收纳；重新被收纳后 hold() 会清掉） */
    fun isReleased(key: String): Boolean {
        synchronized(stateLock) { ensureLoadedLocked() }
        return state.isReleased(key)
    }

    /** 普通通知撤销接管后清掉两条状态：之后同 key 的新通知照常可以再被接管 */
    fun untrack(key: String) = dispatch(CapEvent.Untrack(key))

    /** 这条 key 是不是刚刚被我们释放回来的（10 秒内） */
    fun wasJustReleased(key: String?): Boolean {
        if (key == null) return false
        synchronized(stateLock) { ensureLoadedLocked() }
        return state.wasJustReleased(key, System.currentTimeMillis())
    }

    /** 通知真的没了（被用户清掉/被 App 撤掉）：清掉两边的记录 */
    fun forgetKey(key: String) = dispatch(CapEvent.Removed(key))

    /**
     * 重连 / 重启后对账：History 里「还压着系统槽位」的记录（relTs=0 且有完整 fkey）才算 held；
     * 不在其中的 held 丢掉，released 只按 TTL（24h）留。幂等，可反复调。
     */
    fun reconcile(c: Context) {
        bind(c)
        val pending = try {
            History.heldSnoozedAnywhere(c).map { it.fkey }.filter { it.isNotEmpty() }.toSet()
        } catch (_: Throwable) { emptySet<String>() }
        dispatch(CapEvent.Reconcile(pending, System.currentTimeMillis()))
        try { Diag.d(c, "capture reconcile held=${state.held.size} released=${state.released.size} pending=${pending.size}") } catch (_: Throwable) { }
    }

    fun shouldCapture(c: Context, pkg: String, channel: String?, ongoing: Boolean, key: String? = null,
                      userId: Int = 0): Boolean {
        if (!enabled(c)) return false
        if (pkg == c.packageName) return false          // 自己的通知不接管
        // 常驻 / 前台服务通知现在也能接管：cancel 会被系统拒绝，但 snooze 可以（实测 Android 16 生效），
        // 所以收纳统一走 snooze，常驻不再单独排除；想留在状态栏的应用加白名单即可。
        if (isAllowed(c, pkg, channel, userId)) return false   // 白名单放行（整包或某渠道，按用户空间分开）
        if (isPaused(pkg)) return false                  // 死循环保护
        if (key != null && isReleased(key)) return false   // 刚放回的不再收
        return true
    }

    /**
     * 一次性迁移（v1.11.0）：旧版把普通通知也 snooze 收纳，槽位被系统压住 24h，同槽新消息收不到。
     * 把还压着的普通通知（History 里 relTs=0、非 ongoing、有完整 key）全部放回通知栏，解除槽位压制；
     * 延时规则（Snoozed）里的 key 不动。
     */
    fun migrateSnoozeCaptures(c: Context): Int {
        val sp = sp(c)
        if (sp.getBoolean("migrate_unsnooze_v4", false)) return 0
        // 包括已经进回收站的记录：清除全部时它们被移进回收站，但系统里那条 snooze 还在，槽位照样被压着
        val pend = History.heldSnoozedAnywhere(c)
            .filter { !it.ongoing }
            .filter { Snoozed.get(c, it.pkg, it.channel ?: "", it.userId) == null }
        var n = 0
        pend.forEach { g ->
            if (ListenerService.releaseHeld(g.fkey)) {
                History.markReleased(c, g.key())
                n++
            }
        }
        sp.edit().putBoolean("migrate_unsnooze_v4", true).apply()
        if (n > 0) try { Diag.d(c, "migrate unsnooze $n held normal notifications") } catch (_: Throwable) { }
        return n
    }

    // ---------------- 聚合通知 ----------------

    private fun nm(c: Context) = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun ensureChannel(c: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, Str.s(R.string.capture_001), NotificationManager.IMPORTANCE_LOW)
            ch.description = Str.s(R.string.capture_002)
            ch.setShowBadge(false)
            ch.setSound(null, null)
            ch.enableVibration(false)
            nm(c).createNotificationChannel(ch)
        }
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
        // 计数被「清除全部」归零后，列表里还有记录时按列表条数显示，免得标题写「暂无新通知」却列着 App
        val total = capturedCount(c).let { if (it > 0) it else list.sumOf { g -> g.count } }
        val title = if (total > 0) Str.q(R.plurals.capture_003, total, total) else Str.s(R.string.capture_004)
        val labels = list.take(5).map { AppMeta.label(c.packageManager, it.pkg) }

        val b = Notification.Builder(c, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_notification_clear_all)
            .setContentTitle(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setContentIntent(openSheet(c))

        // 通知上的「清除全部」动作按钮（广播给自己的 receiver，不打开界面）
        b.addAction(Notification.Action.Builder(
            Icon.createWithResource(c, android.R.drawable.ic_menu_delete),
            Str.s(R.string.capture_005), clearAllIntent(c)).build())

        // 自定义视图：每行「应用图标 + 应用名 + 文本」，最多 3 条（MessagingStyle 会画成会话头像，
        // 和本应用的小图标叠在一起，所以改成 RemoteViews 自己画）
        if (list.isNotEmpty()) {
            b.setStyle(Notification.DecoratedCustomViewStyle())
            b.setCustomContentView(smallView(c, title, labels))
            b.setCustomBigContentView(bigView(c, title, list))
            b.setContentText(labels.joinToString(" · "))
        } else {
            b.setContentText(Str.s(R.string.capture_006))
            b.setStyle(Notification.InboxStyle().setBigContentTitle(title).addLine(Str.s(R.string.capture_007)))
        }
        return b.build()
    }

    /** 折叠态自定义视图：标题 + 一行应用名摘要 */
    private fun smallView(c: Context, title: String, labels: List<String>): RemoteViews {
        val v = RemoteViews(c.packageName, R.layout.noti_agg_small)
        v.setTextViewText(R.id.na_title, title)
        v.setTextViewText(R.id.na_sub, labels.joinToString(" · ").ifEmpty { Str.s(R.string.capture_008) })
        return v
    }

    /** 展开态自定义视图：最多 3 条，每条 = 应用图标 + 应用名 + 标题/摘要 */
    private fun bigView(c: Context, title: String, list: List<HistGroup>): RemoteViews {
        val v = RemoteViews(c.packageName, R.layout.noti_agg_big)
        v.setTextViewText(R.id.nb_title, title)
        val rowIds = intArrayOf(R.id.nb_row0, R.id.nb_row1, R.id.nb_row2)
        val iconIds = intArrayOf(R.id.nb_icon0, R.id.nb_icon1, R.id.nb_icon2)
        val nameIds = intArrayOf(R.id.nb_name0, R.id.nb_name1, R.id.nb_name2)
        val textIds = intArrayOf(R.id.nb_text0, R.id.nb_text1, R.id.nb_text2)
        val show = list.take(3)
        for (i in 0..2) {
            if (i < show.size) {
                val g = show[i]
                v.setViewVisibility(rowIds[i], View.VISIBLE)
                v.setTextViewText(nameIds[i], AppMeta.labelFor(c.packageManager, g.pkg, g.userId))
                appIconBitmap(c, g.pkg)?.let { v.setImageViewBitmap(iconIds[i], it) }
                val t = listOf(g.title, g.latestText).filter { it.isNotEmpty() }.joinToString(" ")
                    .ifEmpty { Str.s(R.string.capture_009) }
                v.setTextViewText(textIds[i], t)
            } else {
                v.setViewVisibility(rowIds[i], View.GONE)
            }
        }
        return v
    }

        private fun post(c: Context) {
        if (!enabled(c)) return
        try {
            nm(c).notify(NID, buildNotification(c))
        } catch (_: Throwable) { }
    }

    /** 通知上「清除全部」按钮的 PendingIntent（广播给自己，不打开界面） */
    private fun clearAllIntent(c: Context): PendingIntent {
        val i = Intent(ACTION_CLEAR_ALL).setClass(c, NotiActionReceiver::class.java)
        return PendingIntent.getBroadcast(c, 3, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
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
