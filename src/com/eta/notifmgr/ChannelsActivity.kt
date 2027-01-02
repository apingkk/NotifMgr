package com.eta.notifmgr

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

/**
 * 应用通知详情页（照着系统「通知管理」那页的样式）：
 * 头部应用图标 + 名称 + 版本，允许通知开关，下面「渠道」列表：
 * 渠道名 + 副标题（横幅, 锁屏, 铃声 / 静默通知）。
 * 点渠道展开该渠道下正在显示的通知；长按渠道弹菜单（系统渠道设置 / 放行此渠道）。
 * 渠道级放行（不接管 = 白名单 `包名|渠道ID`）也在这里：卡片顶部列出已放行的渠道，可取消。
 */
class ChannelsActivity : Activity() {
    private lateinit var c: M3
    private lateinit var pkg: String
    /** 用户空间：0 = 主用户，128 = 分身；本页的规则 / 放行 / 渠道列表都按这个空间走 */
    private var userId = 0
    private lateinit var content: LinearLayout
    private val expanded = HashSet<String>()
    private var lastSig = "?"
    /** 当前主题指纹，用来发现配色被改了 */
    private var themeKey0 = ""
    private var snoozeNow: Map<String, SnoozeRule> = emptyMap()
    /** 本包「渠道级放行」键（`包名|渠道ID`，不含整包与分身键） */
    private var chanAllow: Set<String> = emptySet()
    /** 本包所有放行键（含整包 pkg 与分身 pkg|uN），长按菜单里标「取消放行此渠道」用 */
    private var allowAll: Set<String> = emptySet()
    /** 本包渠道（后台线程读，主线程只读这份缓存） */
    private var infoCh: Pair<Boolean?, List<Chan>>? = null
    private var infoAt = 0L
    private var infoLoading = false
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { refresh(); handler.postDelayed(this, 2000) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        pkg = intent.getStringExtra("pkg") ?: ""
        userId = intent.getIntExtra("userId", 0)
        c = M3.of(this)
        themeKey0 = Theme.key(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c.surface)
        }
        root.setOnApplyWindowInsetsListener { v, ins ->
            v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom)
            ins
        }
        val label = AppMeta.labelFor(packageManager, pkg, userId)
        root.addView(topBar(c, label, onBack = { finish() },
            actions = listOf(
                // 该应用的进程 / 服务（RunningActivity 是二级页，入口在这里和设置 → 常用操作）
                Str.s(R.string.channels_001) to {
                    startActivity(Intent(this, RunningActivity::class.java)
                        .putExtra(RunningActivity.EXTRA_PKG, pkg))
                },
                "⟳" to { loadInfo(force = true) }
            )), lp())

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(28))
        }
        root.addView(ScrollView(this).apply { addView(content) },
            lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        m3Window(c)
        refresh()
        loadInfo(force = false)
    }

    /** 后台读本包渠道（ChanStore 会跑 shell，不能放主线程）；读完回主线程刷新 */
    private fun loadInfo(force: Boolean) {
        if (infoLoading) return
        if (!force && infoCh != null && System.currentTimeMillis() - infoAt < 60_000) return
        infoLoading = true
        val app = applicationContext
        val k = ChanStore.key(pkg, userId)
        Thread {
            val i = try { ChanStore.all(app, force)[k] } catch (_: Throwable) { null }
            runOnUiThread {
                infoLoading = false
                infoCh = i
                infoAt = System.currentTimeMillis()
                forceRefresh()
            }
        }.start()
    }

    override fun onResume() {
        super.onResume()
        if (themeKey0 != Theme.key(this)) { recreate(); return }
        forceRefresh()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }

    private fun forceRefresh() { lastSig = "?"; refresh() }

    private fun refresh() {
        val items = ListenerService.items().filter { it.pkg == pkg && it.userId == userId }
        // 缓存过期就在后台补读（主线程不跑 shell）
        if (!infoLoading && System.currentTimeMillis() - infoAt > 60_000) loadInfo(force = false)
        val info = infoCh
        val allow = info?.first

        // root 读到全部渠道；没 root 就退化为「监听器见过的渠道」
        val merged = LinkedHashMap<String, Chan>()
        info?.second?.forEach { if (!it.deleted) merged[it.id] = it }
        items.forEach { i ->
            val id = i.channel
            if (!id.isNullOrEmpty() && !merged.containsKey(id)) merged[id] = Chan(id = id, imp = i.imp)
        }
        Hidden.seen(this, pkg, userId).forEach { id -> if (!merged.containsKey(id)) merged[id] = Chan(id = id) }

        val hiddenAll = Hidden.all(this)
        snoozeNow = Snoozed.all(this)
        allowAll = Capture.allow(this)
        chanAllow = Capture.channelAllowKeys(this, pkg, userId).toSet()
        val sig = buildString {
            append(pkg).append('|').append(allow)
            append('|').append(allowAll.hashCode())
            merged.values.forEach { append(it.id).append(':').append(it.imp).append(':').append(it.deleted).append(',') }
            items.forEach { append(it.key).append(':').append(it.imp).append(';') }
            expanded.sorted().forEach { append("e:").append(it).append(',') }
            append(hiddenAll.size)
            snoozeNow.forEach { (k, r) -> append(k).append('@').append(r.until).append(',') }
        }
        if (sig == lastSig) return
        lastSig = sig
        build(allow, merged.values.toList(), items, hiddenAll)
    }

    private fun build(allow: Boolean?, chs: List<Chan>, items: List<ListenerService.Item>, hiddenSet: Set<String>) {
        content.removeAllViews()
        val pm = packageManager
        val label = AppMeta.labelFor(pm, pkg, userId)
        val ver = AppMeta.version(pm, pkg)

        // 头部：图标 + 名称 + 版本 + ⓘ
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(2))
        }
        head.addView(appIcon(pm, pkg, 44))
        val hcol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        hcol.addView(text(label, c.onSurface, 19f, true))
        hcol.addView(text(if (ver.isEmpty()) pkg else Str.s(R.string.channels_002, ver), c.onSurfaceVariant, Typo.caption)
            .apply { setPadding(0, dp(1), 0, 0) })
        head.addView(hcol, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        head.addView(text("ⓘ", c.onSurfaceVariant, 21f).apply {
            setPadding(dp(12), dp(6), dp(6), dp(6))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { openAppNotificationSettings() }
        })
        content.addView(head, lp())

        // 允许通知 卡片（点整块去系统设置）
        val allowCard = card(c, c.surfaceContainerHigh, 20, 16, onClick = { openAppNotificationSettings() })
        val ar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        ar.addView(text(Str.s(R.string.channels_003), if (allow == false) c.onSurfaceVariant else c.onSurface, Typo.bodyLarge, true),
            lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        ar.addView(m3Switch(allow != false, c))
        allowCard.addView(ar)
        content.addView(allowCard, lp().apply { topMargin = dp(14) })

        val hint = when (allow) {
            null -> Str.s(R.string.channels_004)
            false -> Str.s(R.string.channels_005)
            else -> Str.s(R.string.channels_006)
        }
        content.addView(text(hint, c.onSurfaceVariant, Typo.caption).apply { setPadding(dp(4), dp(8), dp(4), 0) })

        // 渠道级放行（不接管 = 白名单 包名|渠道ID）：已放行的渠道列出来，可取消
        if (chanAllow.isNotEmpty()) {
            val ac = card(c, c.surfaceContainerLow, 20, 0)
            ac.addView(text(Str.q(R.plurals.channels_007, chanAllow.size, chanAllow.size), c.onSurfaceVariant, Typo.label, true)
                .apply { setPadding(dp(18), dp(12), dp(18), dp(4)) })
            chanAllow.forEachIndexed { i, key ->
                val chId = RuleKey.split(key)?.second ?: return@forEachIndexed
                val chName = chs.firstOrNull { it.id == chId }?.name?.takeIf { it.isNotEmpty() }
                    ?: ChanStore.chanName(this, pkg, chId, userId).takeIf { it.isNotEmpty() } ?: chId
                if (i > 0) ac.addView(View(this).apply {
                    setBackgroundColor(tint(c.outlineVariant, 0.55f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { marginStart = dp(18) }
                })
                val r = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(18), dp(11), dp(12), dp(11))
                }
                val c1 = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                c1.addView(text(chName, c.onSurface, Typo.bodySmall, true))
                c1.addView(text(chId, c.onSurfaceVariant, Typo.micro).apply { setPadding(0, dp(2), 0, 0) })
                r.addView(c1, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                r.addView(text(Str.s(R.string.channels_008), c.error, Typo.label, true).apply {
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    isClickable = true
                    background = RippleDrawable(ColorStateList.valueOf(tint(c.error, 0.12f)),
                        rounded(this@ChannelsActivity, tint(c.error, 0.12f), 12), null)
                    setOnClickListener {
                        Capture.removeAllow(this@ChannelsActivity, key)
                        Diag.d(this@ChannelsActivity, "allow - $key")
                        toast(Str.s(R.string.channels_009, chName))
                        forceRefresh()
                    }
                })
                ac.addView(r)
            }
            content.addView(ac, lp().apply { topMargin = dp(12) })
        }

        content.addView(text(Str.s(R.string.channels_010), c.onSurfaceVariant, Typo.bodySmall, true).apply { setPadding(dp(4), dp(22), 0, dp(8)) })

        val noCh = items.filter { it.channel.isNullOrEmpty() }
        if (chs.isEmpty() && noCh.isEmpty()) {
            content.addView(text(Str.s(R.string.channels_011), c.onSurfaceVariant, Typo.bodySmall))
            return
        }

        chs.forEach { ch ->
            val notifs = items.filter { it.channel == ch.id }
            content.addView(channelCard(ch, notifs, hiddenSet, isChannel = true), lp().apply { bottomMargin = dp(10) })
        }
        if (noCh.isNotEmpty()) {
            val ch = Chan(id = "", name = Str.s(R.string.channels_012), imp = noCh[0].imp)
            content.addView(channelCard(ch, noCh, hiddenSet, isChannel = false), lp().apply { bottomMargin = dp(10) })
        }

        content.addView(text(Str.s(R.string.channels_013),
            c.onSurfaceVariant, Typo.label).apply { setPadding(dp(4), dp(6), dp(4), 0) })
    }

    private fun channelCard(ch: Chan, notifs: List<ListenerService.Item>, hiddenSet: Set<String>, isChannel: Boolean): LinearLayout {
        val key = if (isChannel) ch.id else " none"
        val isOpen = expanded.contains(key)
        val hidden = isChannel && hiddenSet.contains(Hidden.keyOf(pkg, ch.id, userId))
        val cd = card(c, c.surfaceContainerLow, 20, 0)

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(14), dp(12), dp(14))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { toggle(key, notifs) }
        }
        if (isChannel) {
            head.setOnLongClickListener { showChannelMenu(ch); true }
            head.isLongClickable = true
        }
        val dim = ch.deleted || ch.imp == 0
        val name = ch.name?.takeIf { it.isNotEmpty() } ?: ch.id.ifEmpty { Str.s(R.string.channels_014) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(name, if (dim) c.onSurfaceVariant else c.onSurface, 17f, true))
        col.addView(text(descOf(ch.imp, ch.deleted), c.onSurfaceVariant, Typo.caption).apply { setPadding(0, dp(3), dp(0), 0) })
        head.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        if (notifs.isNotEmpty()) {
            head.addView(tag(Str.q(R.plurals.channels_015, notifs.size, notifs.size), c.primary, c.isDark),
                lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        }
        if (isChannel && snoozeNow.containsKey(RuleKey.of(pkg, ch.id, userId))) {
            head.addView(tag(Str.s(R.string.channels_016), Tags.BLUE, c.isDark),
                lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        }
        if (hidden) head.addView(tag(Str.s(R.string.channels_017), Tags.GRAY, c.isDark),
            lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(2) })
        head.addView(text(if (isOpen) "⌄" else "›", c.onSurfaceVariant, 18f).apply { setPadding(dp(8), 0, dp(4), 0) })
        cd.addView(head)

        if (isOpen && notifs.isNotEmpty()) {
            val div = View(this).apply {
                setBackgroundColor(tint(c.outlineVariant, 0.55f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    marginStart = dp(18)
                    marginEnd = dp(18)
                }
            }
            cd.addView(div)
            notifs.forEach { n ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(18), dp(12), dp(16), dp(12))
                    isClickable = true
                    background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
                    setOnClickListener { notifActions(n, c) { forceRefresh() } }
                }
                val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                r.addView(text(if (n.title.isEmpty()) Str.s(R.string.channels_018) else n.title, c.onSurface, Typo.body, true),
                    lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (n.ongoing) {
                    r.addView(tag(Str.s(R.string.channels_019), Tags.GRAY, c.isDark),
                        lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                            .apply { marginEnd = dp(6) })
                }
                r.addView(text(n.time, c.onSurfaceVariant, Typo.label))
                row.addView(r)
                if (n.text.isNotEmpty()) {
                    row.addView(text(n.text, c.onSurfaceVariant, Typo.caption).apply { setPadding(0, dp(3), 0, 0) })
                }
                cd.addView(row)
            }
        }
        return cd
    }

    private fun toggle(key: String, notifs: List<ListenerService.Item>) {
        if (expanded.contains(key)) {
            expanded.remove(key)
            forceRefresh()
            return
        }
        if (notifs.isEmpty()) {
            toast(Str.s(R.string.channels_020))
            return
        }
        expanded.add(key)
        forceRefresh()
    }

    /** 和系统「渠道」副标题一致：横幅, 锁屏, 铃声 / 锁屏, 铃声 / 静默通知 */
    private fun descOf(imp: Int, deleted: Boolean): String = when {
        deleted || imp == 0 -> Str.s(R.string.channels_021)
        imp >= 4 -> Str.s(R.string.channels_022)
        imp == 3 -> Str.s(R.string.channels_023)
        else -> Str.s(R.string.channels_024)
    }

    private fun openAppNotificationSettings() {
        if (userId != 0) { toast(Str.s(R.string.channels_025)); return }
        try {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, pkg))
        } catch (t: Throwable) { toast(Str.s(R.string.channels_026, t)) }
    }

    /**
     * 长按渠道弹菜单：系统渠道设置 / 放行此渠道 / 屏蔽此类型 / 延时（1 小时 · 1 天 · 30 天 · 永久） / 取消延时。
     * 屏蔽与延时和消息页左滑的那两个动作同一套实现（Actions.kt 的 hideTypeNow / snoozeTypeNow）。
     */
    private fun showChannelMenu(ch: Chan) {
        val key = Capture.chanKey(pkg, ch.id, userId)
        val allowed = allowAll.contains(key)
        val hiddenNow = Hidden.contains(this, pkg, ch.id, userId)
        val snooze = Snoozed.get(this, pkg, ch.id, userId)
        val pkgAllowed = allowAll.contains(Capture.appKey(pkg, userId))
        val name = ch.name?.takeIf { it.isNotEmpty() } ?: ch.id

        val opts = ArrayList<String>()
        opts += Str.s(R.string.channels_027)
        opts += if (allowed) Str.s(R.string.channels_028) else Str.s(R.string.channels_029)
        opts += if (hiddenNow) Str.s(R.string.channels_030) else Str.s(R.string.channels_031)
        opts += Str.s(R.string.channels_032)
        opts += Str.s(R.string.channels_033)
        opts += Str.s(R.string.channels_034)
        opts += Str.s(R.string.channels_035)
        opts += Str.s(R.string.channels_072)
        if (snooze != null) opts += Str.s(R.string.channels_036)
        val snIdx = if (snooze != null) opts.size - 1 else -1

        val state = ArrayList<String>()
        if (allowed) state += Str.s(R.string.channels_037) else if (pkgAllowed) state += Str.s(R.string.channels_038)
        if (hiddenNow) state += Str.s(R.string.channels_039)
        if (snooze != null) state += Str.s(R.string.channels_040, Hidden.fmtTime(snooze.until))
        val desc = if (state.isEmpty())
            Str.s(R.string.channels_041)
        else Str.s(R.string.channels_042) + state.joinToString(" · ")

        optionsDialog(name, opts, c, desc) { which ->
            when (which) {
                0 -> if (userId == 0) openChannelSetting(ch.id)
                     else toast(Str.s(R.string.channels_043))
                1 -> toggleChannelAllow(ch)
                2 -> {
                    if (hiddenNow) {
                        Hidden.remove(this, pkg, ch.id, userId)
                        Diag.d(this, "act unhide ${Hidden.keyOf(pkg, ch.id, userId)}")
                        toast(Str.s(R.string.channels_044))
                        forceRefresh()
                    } else askHideChannel(ch)
                }
                3 -> doSnoozeChannel(ch, MS_1H, Str.s(R.string.channels_045))
                4 -> doSnoozeChannel(ch, MS_1D, Str.s(R.string.channels_046))
                5 -> doSnoozeChannel(ch, MS_30D, Str.s(R.string.channels_047))
                6 -> doSnoozeChannel(ch, PERMANENT_MS, Str.s(R.string.channels_048))
                7 -> pickUntilThen { until -> doSnoozeChannelUntil(ch, until) }
                snIdx -> {
                    val back = cancelSnoozeTypeNow(this, pkg, ch.id, userId)
                    toast(Str.s(R.string.channels_049) + if (back > 0) Str.q(R.plurals.channels_050, back, back) else Str.s(R.string.channels_051))
                    forceRefresh()
                }
            }
        }
    }

    /** 屏蔽此类型：写规则 + 撤掉通知栏同类 + 历史同类记录移入回收站；系统包/安全相关类型多确认一次 */
    private fun askHideChannel(ch: Chan) {
        val chName = ch.name?.takeIf { it.isNotEmpty() } ?: ch.id
        val risky = pkg in SYSTEM_PKGS || RISKY_CH.any { ch.id.contains(it, ignoreCase = true) }
        val cnt = History.all(this).count { it.pkg == pkg && it.channel == ch.id && it.userId == userId }
        val doHide = {
            val moved = hideTypeNow(this, pkg, ch.id, userId, chName, ch.imp)
            toast(Str.s(R.string.channels_052, chName) + if (moved > 0) Str.q(R.plurals.channels_053, moved, moved) else "")
            forceRefresh()
        }
        if (risky) {
            confirmDialog(Str.s(R.string.channels_054),
                Str.s(R.string.channels_055, pkg, ch.id) +
                    Str.s(R.string.channels_056) +
                    Str.s(R.string.channels_057) +
                    Str.s(R.string.channels_058),
                Str.s(R.string.channels_059), c) { doHide() }
        } else if (cnt > 0) {
            confirmDialog(Str.s(R.string.channels_060),
                Str.s(R.string.channels_061, chName, ch.id) +
                    Str.s(R.string.channels_062) +
                    Str.q(R.plurals.channels_063, cnt, cnt) +
                    Str.s(R.string.channels_064),
                Str.s(R.string.channels_065), c) { doHide() }
        } else doHide()
    }

    private fun doSnoozeChannel(ch: Chan, ms: Long, label: String) {
        val chName = ch.name?.takeIf { it.isNotEmpty() } ?: ch.id
        val n = snoozeTypeNow(this, pkg, ch.id, chName, ms, userId)
        toast(Str.s(R.string.channels_066, chName, label) + if (n > 0) Str.q(R.plurals.channels_067, n, n) else "")
        forceRefresh()
    }

    private fun doSnoozeChannelUntil(ch: Chan, until: Long) {
        val chName = ch.name?.takeIf { it.isNotEmpty() } ?: ch.id
        val n = snoozeTypeUntil(this, pkg, ch.id, chName, until, userId)
        toast(Str.s(R.string.channels_066, chName, Hidden.fmtTime(until)) + if (n > 0) Str.q(R.plurals.channels_067, n, n) else "")
        forceRefresh()
    }

    private fun toggleChannelAllow(ch: Chan) {
        val key = Capture.chanKey(pkg, ch.id, userId)
        val name = ch.name?.takeIf { it.isNotEmpty() } ?: ch.id
        if (allowAll.contains(key)) {
            Capture.removeAllow(this, key)
            Diag.d(this, "allow - $key")
            toast(Str.s(R.string.channels_068, name))
        } else {
            Capture.addAllow(this, key)
            val n = Capture.releaseHeldNow(this, pkg, userId, ch.id)
            Diag.d(this, "allow + $key released=$n")
            toast(if (n > 0) Str.q(R.plurals.channels_069, n, name, n) else Str.s(R.string.channels_070, name))
        }
        forceRefresh()
    }

    private fun openChannelSetting(id: String) {
        if (id.isEmpty()) return
        try {
            startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                .putExtra(Settings.EXTRA_CHANNEL_ID, id))
        } catch (t: Throwable) { toast(Str.s(R.string.channels_071, t)) }
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }
}
