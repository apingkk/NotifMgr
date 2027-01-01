package com.eta.notifmgr

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.eta.notifmgr.priv.Privilege
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ListenerService : NotificationListenerService() {

    data class Item(
        val pkg: String, val title: String, val text: String,
        val time: String, val key: String, val channel: String?,
        val imp: Int = 0, val ts: Long = 0L,
        /** FLAG_ONGOING_EVENT：常驻 / 前台服务通知，cancelNotification 常被系统拒绝 */
        val ongoing: Boolean = false,
        /** 通知所属用户：0 = 主用户；128 等 = 分身应用空间（key 的第一段） */
        val userId: Int = 0
    )

    companion object {
        private const val TAG = "NotifMgr"
        const val MAX = 200
        private val ITEMS = ArrayList<Item>()

        @JvmField @Volatile var connected = false
        @JvmField @Volatile var instance: ListenerService? = null
        private var lastRetryAt = 0L

        /**
         * 通知所属的用户空间：优先用公开 API `StatusBarNotification.getUserId()`（API 21+）；
         * 万一取不到才退回通知 key 的第一段（key = "user|pkg|id|tag|uid"）。
         */
        fun userOf(sbn: StatusBarNotification): Int {
            val u = try { sbn.userId } catch (_: Throwable) { -1 }
            if (u >= 0) return u
            return sbn.key.split('|').firstOrNull()?.toIntOrNull() ?: 0
        }

        /** 当前还在通知栏里的通知（posted 进、removed 出） */
        @Synchronized
        fun items(): List<Item> = ArrayList(ITEMS)

        // ---- 调试日志（files/listener.log）----
        // 通知回调线程只往内存缓冲里加一行，落盘交给单独的 HandlerThread，
        // 每条通知都同步 appendText 会在回调里做文件 IO（主线程/绑定线程都可能被卡）。
        private const val LOG_NAME = "listener.log"
        private const val LOG_MAX = 400_000
        private const val LOG_FLUSH_MS = 1000L
        private const val LOG_BUF_MAX = 500
        private val logLock = Any()
        private val logBuf = ArrayList<String>()
        @Volatile private var logCtx: Context? = null
        private var logPending = false
        private val logHandler: Handler by lazy {
            Handler(HandlerThread("listener-log").apply { start() }.looper)
        }
        private val logTask = Runnable { flushLog() }

        /** 缓冲一行日志（不阻塞，不碰文件系统） */
        fun dbgLine(c: Context, line: String) {
            val t = System.currentTimeMillis() / 1000
            synchronized(logLock) {
                logCtx = c.applicationContext
                logBuf.add("$t $line\n")
                if (logBuf.size > LOG_BUF_MAX) logBuf.subList(0, logBuf.size - LOG_BUF_MAX).clear()
                if (!logPending) {
                    logPending = true
                    logHandler.postDelayed(logTask, LOG_FLUSH_MS)
                }
            }
        }

        /** 把缓冲一次性追加到 listener.log（只在这个后台线程里调用） */
        private fun flushLog() {
            val lines: List<String>
            val c: Context?
            synchronized(logLock) {
                logPending = false
                if (logBuf.isEmpty()) return
                lines = ArrayList(logBuf)
                logBuf.clear()
                c = logCtx
            }
            if (c == null) return
            try {
                val f = File(c.applicationContext.filesDir, LOG_NAME)
                if (f.length() > LOG_MAX) f.writeText("")
                f.appendText(lines.joinToString(""))
            } catch (_: Throwable) { }
        }

        /** 立即落盘（服务销毁 / 断开连接时调用） */
        fun flushLogNow() {
            logHandler.removeCallbacks(logTask)
            logHandler.post(logTask)
        }

        @Synchronized
        fun clear() { ITEMS.clear() }

        @Synchronized
        fun removeByKey(key: String) { ITEMS.removeAll { it.key == key } }

        /** 渠道重要度 → 类型名（对应系统「通知渠道」里的副标题） */
        fun typeName(imp: Int): String = when {
            imp >= 4 -> "横幅"
            imp == 3 -> "响铃"
            imp == 2 || imp == 1 -> "静默"
            else -> "其他"
        }

        private fun str(n: Notification, k: String): String = n.extras.getCharSequence(k)?.toString() ?: ""

        private fun makeItem(sbn: StatusBarNotification, imp: Int): Item? {
            val n = sbn.notification ?: return null
            val ts = sbn.postTime
            val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts))
            val ongoing = (n.flags and Notification.FLAG_ONGOING_EVENT) != 0
            val userId = userOf(sbn)
            return Item(sbn.packageName, str(n, Notification.EXTRA_TITLE), str(n, Notification.EXTRA_TEXT),
                time, sbn.key, n.channelId, imp, ts, ongoing, userId)
        }

        @Synchronized
        private fun put(sbn: StatusBarNotification, imp: Int): Item? {
            val it = makeItem(sbn, imp) ?: return null
            ITEMS.removeAll { it.key == sbn.key }
            ITEMS.add(0, it)
            while (ITEMS.size > MAX) ITEMS.removeAt(ITEMS.size - 1)
            return it
        }

        /**
         * 用系统的 activeNotifications 重建列表（与通知栏对齐）。
         * 在「监听器连上 / 下拉刷新 / 回到前台」时调用：断连期间被清掉的通知不会残留，
         * 仍在通知栏里的也会补回来；顺带对仍然命中的隐藏 / 延时规则再套一次。
         * 返回重建后的条数；监听器没连上返回 -1。
         */
        @Synchronized
        fun syncActive(): Int {
            val s = instance ?: return -1
            val cur = try { s.activeNotifications } catch (_: Throwable) { null } ?: return -1
            val rm = try { s.currentRanking } catch (_: Throwable) { null }
            val now = System.currentTimeMillis()
            val fresh = ArrayList<Item>()
            for (sbn in cur) {
                if (sbn == null || sbn.notification == null) continue
                val n = sbn.notification
                val ch = n.channelId
                val pkg = sbn.packageName
                // 本应用自己的聚合 / 保活通知不算「正在显示的通告」，也不进历史
                if (pkg == s.packageName && (ch == Capture.CHANNEL || ch == KeepService.CHANNEL_IDLE)) continue
                // 被收纳（snooze）的还在 activeNotifications 里，但它不在通知栏，别算进列表
                if (Capture.isHeld(sbn.key)) continue
                val uid0 = userOf(sbn)
                if (ch != null) Hidden.remember(s, pkg, ch, uid0)
                // 隐藏规则（按用户空间分开）：常驻通知系统会拒绝撤销 → 跳过（不记命中、不反复尝试）
                if (ch != null && Hidden.contains(s, pkg, ch, uid0)) {
                    if ((n.flags and Notification.FLAG_ONGOING_EVENT) == 0) {
                        try { s.cancelNotification(sbn.key) } catch (_: Throwable) { }
                    }
                    continue
                }
                // 延时规则：继续按剩余时间延时（按用户空间分开）
                if (ch != null) {
                    val sr = Snoozed.get(s, pkg, ch, uid0)
                    if (sr != null) {
                        val remain = (sr.until - now).coerceAtLeast(1L)
                        try { s.snoozeNotification(sbn.key, remain) } catch (_: Throwable) { }
                        continue
                    }
                }
                makeItem(sbn, impOf(sbn, rm))?.let { fresh.add(it) }
            }
            ITEMS.clear()
            fresh.sortedByDescending { it.ts }.take(MAX).forEach { ITEMS.add(it) }
            // 监听器刚连上 / 手动刷新时把当前通知栏里的也补记进历史（连接期间漏掉的会补回来）
            // 常驻通知默认不记（History.record 里自己判断 ongoing），这里不用再筛
            fresh.forEach { History.record(s, it) }
            return ITEMS.size
        }

        @Synchronized
        private fun updateImp(key: String, imp: Int) {
            for (k in ITEMS.indices) {
                if (ITEMS[k].key == key && ITEMS[k].imp != imp) ITEMS[k] = ITEMS[k].copy(imp = imp)
            }
        }

        fun impOf(sbn: StatusBarNotification, rm: RankingMap?): Int {
            if (rm == null) return 0
            return try {
                val r = Ranking()
                if (rm.getRanking(sbn.key, r)) r.importance else 0
            } catch (t: Throwable) { 0 }
        }

        /**
         * 放回一条被收纳的通知：snooze(key, 1) 让它立刻到期、原样回到通知栏
         * （原 App 的图标/内容/点击都在）。返回是否成功（监听器没连上就 false）。
         */
        fun releaseHeld(key: String?): Boolean {
            val s = instance ?: return false
            if (key == null) return false
            return try {
                s.snoozeNotification(key, 1L)
                Capture.markReleased(key)
                removeByKey(key)
                Log.i(TAG, "release OK ${briefKey2(key)}")
                true
            } catch (t: Throwable) { Log.w(TAG, "release failed", t); false }
        }

        private fun briefKey2(k: String): String {
            val p = k.split('|')
            return if (p.size >= 5) "${p[0]}|${p[1]}|${p[2]}|…|${p.last()}" else k
        }

        fun cancelKey(key: String?): Boolean {
            val s = instance ?: return false
            if (key == null) return false
            return try {
                s.cancelNotification(key); removeByKey(key); true
            } catch (t: Throwable) { Log.w(TAG, "cancel failed", t); false }
        }

        /**
         * 撤销当前通知并回读结果：cancelNotification 本身没有回执，
         * 等 350ms 再看 activeNotifications 里这条 key 是否还在。
         * 回调参数 (调用是否成功, 通知是否仍在) —— 在主线程回调（调用方 runOnUiThread 已是无害的空操作）。
         * 常驻 / 前台服务通知系统会直接拒绝撤销，这条路径就是用来如实告诉用户的。
         */
        private val verifyHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

        fun cancelVerified(key: String?, cb: ((Boolean, Boolean) -> Unit)? = null) {
            val s = instance
            if (s == null || key == null) { cb?.invoke(false, false); return }
            try {
                s.cancelNotification(key)
            } catch (t: Throwable) {
                Log.w(TAG, "cancel failed", t)
                cb?.invoke(false, false)
                return
            }
            verifyHandler.postDelayed({
                var stillThere = false
                try {
                    stillThere = s.activeNotifications?.any { it?.key == key } ?: false
                } catch (_: Throwable) { }
                if (!stillThere) removeByKey(key)
                cb?.invoke(true, stillThere)
            }, 350L)
        }

        /**
         * 清空通知栏里此刻显示的通知（手动「清除当前通知 / 清除所有通知」用）：
         * - 普通通知 → cancelNotification 直接撤掉
         * - 常驻 / 前台服务通知 → 系统拒绝 cancel，改用 snooze 收纳（24h 后自动回来；
         *   常驻的不会在进「消息」页时自动释放回来）
         * 本应用自己的聚合 / 保活通知不动，已经收纳着的（held）跳过。
         * 返回 (撤销数, 收纳数, 失败数)。
         */
        @Synchronized
        fun clearShade(): Triple<Int, Int, Int> {
            val s = instance ?: return Triple(0, 0, 0)
            val cur = try { s.activeNotifications } catch (_: Throwable) { null } ?: return Triple(0, 0, 0)
            var cancelled = 0
            var held = 0
            var failed = 0
            for (sbn in cur) {
                if (sbn == null || sbn.notification == null) continue
                if (sbn.packageName == s.packageName) continue          // 本应用的聚合 / 保活不动
                val uid0 = userOf(sbn)
                if (Capture.isAllowed(s, sbn.packageName, sbn.notification.channelId, uid0)) continue  // 白名单 = 留在状态栏
                if (Capture.isHeld(sbn.key)) continue                   // 已收纳的跳过
                val ongoing = (sbn.notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
                try {
                    if (ongoing) {
                        s.snoozeNotification(sbn.key, Capture.CAPTURE_SNOOZE_MS)
                        Capture.hold(sbn.key)
                        held++
                    } else {
                        s.cancelNotification(sbn.key)
                        cancelled++
                    }
                    removeByKey(sbn.key)
                } catch (_: Throwable) { failed++ }
            }
            try {
                Diag.d(s, "clearShade cancelled=$cancelled held=$held failed=$failed")
            } catch (_: Throwable) { }
            return Triple(cancelled, held, failed)
        }

        /**
         * 取消对某条通知的延时：用极短（1ms）的 snooze 让它立刻到期回来。
         * 监听器没有 unsnooze API，这是不依赖 root 的做法。
         */
        fun unsnoozeKey(key: String?): Boolean {
            val s = instance ?: return false
            if (key == null) return false
            return try {
                s.snoozeNotification(key, 1L); true
            } catch (t: Throwable) { Log.w(TAG, "unsnooze failed", t); false }
        }

        fun snoozeKey(key: String?, durationMs: Long): Boolean {
            val s = instance ?: return false
            if (key == null) return false
            return try {
                s.snoozeNotification(key, durationMs); removeByKey(key); true
            } catch (t: Throwable) { Log.w(TAG, "snooze failed", t); false }
        }
    }

    /** key 里的 tag 段可能是应用自己塞的任意内容，写日志前打成「…」 */
    private fun briefKey(k: String): String {
        val p = k.split('|')
        return if (p.size >= 5) "${p[0]}|${p[1]}|${p[2]}|…|${p.last()}" else k
    }

    /** 调试日志：files/listener.log（排查「某条通知为什么没显示」用；只进缓冲，后台线程落盘） */
    private fun dbg(s: String) = dbgLine(applicationContext, s)

    override fun onDestroy() {
        flushLogNow()
        super.onDestroy()
    }

    private fun handle(sbn: StatusBarNotification?, rm: RankingMap?) {
        if (sbn == null) return
        dbg("HANDLE ${sbn.packageName} u=${userOf(sbn)} ${briefKey(sbn.key)} nnull=${sbn.notification == null}")
        if (sbn.notification == null) return
        val ch = sbn.notification.channelId
        // 本应用自己的聚合常驻 / 保活通知：不记历史、不上列表（否则接管模式下会被自己刷屏）
        if (sbn.packageName == packageName && (ch == Capture.CHANNEL || ch == KeepService.CHANNEL_IDLE)) return
        val uid = userOf(sbn)
        if (ch != null) Hidden.remember(this, sbn.packageName, ch, uid)
        // 规则：该包该渠道被标了【隐藏】→ 立刻撤销（按用户空间分开：分身 128 与主空间互不影响）
        if (ch != null && Hidden.contains(this, sbn.packageName, ch, uid)) {
            val ongoing = (sbn.notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
            if (ongoing) {
                // 常驻 / 前台服务通知：系统会拒绝撤销。别记命中、别反复尝试，正常放进列表
                dbg("HIDDEN-RULE skipped ${sbn.packageName} / $ch (ongoing)")
            } else {
                try {
                    cancelNotification(sbn.key)
                    Hidden.hit(this, sbn.packageName, ch, uid)
                    dbg("HIDDEN-RULE ${sbn.packageName} / $ch → cancel")
                    Log.i(TAG, "hidden-cancel ${sbn.packageName} / $ch")
                } catch (t: Throwable) { Log.w(TAG, "cancel failed", t) }
                removeByKey(sbn.key)
                return
            }
        }
        // 规则：这个通知类型在延时中 → 继续按剩余时间延时（到期后规则自动失效）
        if (ch != null) {
            val sr = Snoozed.get(this, sbn.packageName, ch, uid)
            if (sr != null) {
                val remain = (sr.until - System.currentTimeMillis()).coerceAtLeast(1L)
                try {
                    snoozeNotification(sbn.key, remain)
                    Snoozed.hit(this, sbn.packageName, ch, sbn.key, uid)
                    dbg("SNOOZE-RULE ${sbn.packageName} / $ch → snooze ${remain / 60_000}m")
                    Log.i(TAG, "snooze-rule ${sbn.packageName} / $ch remain=${remain / 60_000}m")
                } catch (t: Throwable) { Log.w(TAG, "snooze rule failed", t) }
                removeByKey(sbn.key)
                return
            }
        }
        val item = put(sbn, impOf(sbn, rm))
        // 刚被我们释放回通知栏的同一条通知（snooze 到期回调）→ 不再重复记一条历史，也不再立刻收回去
        val justBack = item != null && Capture.wasJustReleased(sbn.key)
        // 记历史：常驻通知默认不记（设置里可开）；但被接管（snooze 收纳）的常驻要留一条记录，
        // 否则「释放已收纳通知 / 放行时释放」找不到它 —— 所以 force = capture（下一行先算出来）
        val capture = item != null && !justBack && Capture.shouldCapture(this, sbn.packageName, ch, item.ongoing, sbn.key, item.userId)
        if (item != null && !justBack) History.record(this, item, capture)
        // 普通通知的「放回豁免」只对刚放回那一条有效：之后同槽位（同 key）的新消息视为新通知，
        // 清掉 released 标记照常接管（否则迁移／放回一次后，该槽位以后永远不进接管）。
        // 常驻通知（常驻/前台服务）保留豁免——放回后一直留在通知栏，直到用户自己取消放行或重启进程。
        if (item != null && !justBack && !item.ongoing && Capture.isReleased(sbn.key)) Capture.untrack(sbn.key)

        // 接管：记完历史后把通知从通知栏收起（snooze 24h，不是 cancel），用聚合常驻通知代替
        // 之前被收着、现在不收了（白名单放行 / 已手动释放 / 接管关了）→ 解除 held，让它回到当前列表
        if (item != null && !capture && Capture.isHeld(sbn.key)) Capture.clearHeld(sbn.key)
        if (capture) {
            try {
                if (item.ongoing) {
                    // 常驻 / 前台服务通知：cancel 会被系统拒绝，只能 snooze 收纳（24h 后自动回来，可放回）
                    snoozeNotification(sbn.key, Capture.CAPTURE_SNOOZE_MS)
                    Capture.hold(sbn.key)
                    try {
                        History.resetReleased(this, History.keyOf(item))
                    } catch (_: Throwable) { }
                    dbg("CAPTURE ${sbn.packageName} ${briefKey(sbn.key)} snoozed")
                } else {
                    // 普通通知：直接撤销。**不能 snooze**——snooze 会把槽位压住 24h，同槽新消息监听器收不到
                    cancelNotification(sbn.key)
                    Capture.untrack(sbn.key)
                    dbg("CAPTURE ${sbn.packageName} ${briefKey(sbn.key)} cancelled")
                }
                Capture.noteCancel(sbn.packageName)
                removeByKey(sbn.key)
                Capture.noteCaptured(this)
            } catch (t: Throwable) { Log.w(TAG, "capture failed", t) }
        }
    }

    /**
     * 开启接管 / 监听器连上时，把通知栏里已经堆着的通知也收一次（否则旧通知会一直留着）。
     * 白名单（整包或渠道）放行；本应用的聚合 / 保活不动。
     * 普通通知走 snooze（和实时接管一样，24h 后自动回来），常驻也一样（snooze 对常驻有效）。
     */
    fun sweepCapture() {
        val s = instance ?: return
        val cur = try { s.activeNotifications } catch (_: Throwable) { null } ?: return
        // 一次最多清 20 条，清完隔 200ms 再清下一批 —— 一次性清上百条容易被系统限流丢掉
        val targets = ArrayList<StatusBarNotification>()
        for (sbn in cur) {
            if (sbn == null || sbn.notification == null) continue
            val ch = sbn.notification.channelId
            if (sbn.packageName == packageName) continue
            val uid2 = userOf(sbn)
            if (Capture.isAllowed(s, sbn.packageName, ch, uid2)) continue
            if (Capture.isHeld(sbn.key)) continue
            if (Capture.isReleased(sbn.key)) continue     // 手动释放回通知栏的，别又收回去
            targets.add(sbn)
        }
        if (targets.isEmpty()) { Capture.update(s); return }
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        var idx = 0
        var total = 0
        val step = object : Runnable {
            override fun run() {
                val end = minOf(idx + 20, targets.size)
                while (idx < end) {
                    val sbn = targets[idx++]
                    try {
                        val ongoing = (sbn.notification?.flags ?: 0) and Notification.FLAG_ONGOING_EVENT != 0
                        if (ongoing) {
                            s.snoozeNotification(sbn.key, Capture.CAPTURE_SNOOZE_MS)
                            Capture.hold(sbn.key)
                        } else {
                            // 普通通知直接撤销，不压槽位（见 Capture 文件头注释）
                            s.cancelNotification(sbn.key)
                            Capture.untrack(sbn.key)
                        }
                        removeByKey(sbn.key)
                        total++
                    } catch (_: Throwable) { }
                }
                if (idx < targets.size) {
                    h.postDelayed(this, 200L)
                } else {
                    dbg("SWEEP captured=$total")
                    Capture.update(s)
                }
            }
        }
        step.run()
    }

    override fun onListenerConnected() {
        connected = true
        instance = this
        Log.i(TAG, "listener connected")
        Diag.d(this, "listener connected")
        try {
            val cur = activeNotifications
            val rm = currentRanking
            dbg("CONNECTED active=${cur?.size} rm=${rm != null} " + cur?.joinToString(" ") { "${it.packageName}:${it.id}" })
            // 连上时以系统通知栏为准重建列表：断连期间被移除的不会残留、新的会补回来
            val n = syncActive()
            dbg("SYNC active n=$n")
            if (Capture.enabled(this)) {
                // 旧版 snooze 收纳压住槽位的普通通知先放回（一次性），再接管
                try { Capture.migrateSnoozeCaptures(this) } catch (_: Throwable) { }
                Capture.update(this)
                // 接管开着：连上就把通知栏里还挂着的也收一遍（白名单除外），常驻同样收
                try { sweepCapture() } catch (_: Throwable) { }
            }
        } catch (t: Throwable) { Log.w(TAG, "getActiveNotifications failed", t) }
    }

    override fun onListenerDisconnected() {
        connected = false
        if (instance === this) instance = null
        Log.i(TAG, "listener disconnected")
        Diag.d(this, "listener disconnected（mode=${Sh.mode(this)?.key ?: "-"}）")
        // 掉线后（进程还活着的情况）在后台尝试让系统重新绑一下：
        // AOSP 的 requestRebind() 在「本来就没被 snooze」时是空操作，
        // 真正有效的是走 shell 语义的 `cmd notification allow_listener`（需要 Root / Shizuku）。
        try {
            val m = Sh.mode(this)
            val now = System.currentTimeMillis()
            if ((m == Mode.ROOT || m == Mode.SHIZUKU) && now - lastRetryAt > 15000) {
                lastRetryAt = now
                val comp = ComponentName(this, ListenerService::class.java).flattenToString()
                val app = applicationContext
                Thread { Privilege.of(app).exec("cmd notification allow_listener $comp", 8000) }.start()
            }
        } catch (_: Throwable) { }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?, rankingMap: RankingMap?) {
        handle(sbn, rankingMap)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        handle(sbn, null)
    }

    override fun onNotificationRankingUpdate(rankingMap: RankingMap?) {
        if (rankingMap == null) return
        try {
            for (i in items()) {
                val r = Ranking()
                if (rankingMap.getRanking(i.key, r)) updateImp(i.key, r.importance)
            }
        } catch (t: Throwable) { Log.w(TAG, "ranking update failed", t) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        dbg("REM ${sbn.packageName} ${briefKey(sbn.key)}")
        Capture.forgetKey(sbn.key)
        removeByKey(sbn.key)
    }
}
