package com.eta.notifmgr

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.Typeface
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import com.eta.notifmgr.priv.Privilege
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.ScrollView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import android.widget.TextView
import android.widget.Toast

/**
 * 「正在运行的应用」：照 Running Services Monitor 的思路——
 * 应用列表（图标 / 名称 / 状态标签 / 进程数 · 服务数 · 内存），
 * 搜索 + 全部/用户/系统/有服务/仅缓存 过滤，点开看进程与服务详情，可强行停止 / 杀进程。
 * 数据来自 Running.load（Root 或 Shizuku），每 3 秒自动刷新。
 */
class RunningActivity : Activity() {
    private lateinit var c: M3
    private var snap: Running.Snap? = null
    private var loading = false
    private var query = ""
    private var filter = 0
    private var lastSig = ""
    private lateinit var tvMem: TextView
    private lateinit var tvSub: TextView
    private lateinit var bar: LinearLayout
    private lateinit var statChips: LinearLayout
    private lateinit var listBox: LinearLayout
    private lateinit var chipBox: LinearLayout
    private lateinit var tvHint: TextView
    private val cardSubs = HashMap<String, TextView>()
    // 内存口径：RSS（ps）/ PSS（/proc/*/smaps_rollup）
    private var memPss = false
    private lateinit var chipRss: TextView
    private lateinit var chipPss: TextView
    // 列表懒加载（一次只建一屏多一点，滚动到底再追加）
    private var curList: List<Running.A> = emptyList()
    private var rendered = 0
    private lateinit var footer: TextView
    private lateinit var sv: ScrollView
    private val CHUNK = 12
    /** 当前主题指纹，用来发现配色被改了 */
    private var themeKey0 = ""
    private var swRefresh: SwipeRefreshLayout? = null
    private var navHider: NavHider? = null
    /** 内存详情展开状态与缓存（dumpsys meminfo 要 5 秒左右，只在展开时按需读） */
    private val MEM_DETAIL_TTL = 60_000L
    private var memExpanded = false
    /** 内存/刷新说明是否展开 */
    private var tipsOpen = false
    private lateinit var tvTips: TextView
    private lateinit var tvTipsBody: TextView
    private var memDetail: Running.MemDetail? = null
    private var memDetailAt = 0L
    private var memDetailLoading = false
    companion object {
        /** 内存详情跨 Activity 实例缓存（切 tab 会 finish 重建，用静态缓存点开就是热数据） */
        private var cDetail: Running.MemDetail? = null
        private var cAt = 0L
    }
    private lateinit var memDetailBox: LinearLayout
    private lateinit var tvMemChevron: TextView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        c = M3.of(this)
        themeKey0 = Theme.key(this)
        memPss = getSharedPreferences("cfg", MODE_PRIVATE).getBoolean("mem_pss", false)
        val root = FrameLayout(this).apply { setBackgroundColor(c.surface) }
        // 顶栏：浮在内容之上，上滑时跟导航栏一起收起
        val header = pageHeader(c, "正在运行", listOf("⟳" to { loadNow(true) })).apply {
            setBackgroundColor(c.surface)
            statusBarPadding()
        }
        root.addView(header, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(84))
        }

        // ---- 内存卡片（点一下展开「设备内存」详情） ----
        val memCard = card(c, c.surfaceContainerHigh, 20, 16, onClick = { toggleMemDetail() })
        val mr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tvMem = text("读取中…", c.onSurface, Typo.bodyLarge, true)
        mr.addView(tvMem, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        tvMemChevron = text("▾", c.onSurfaceVariant, Typo.bodyLarge).apply { setPadding(dp(8), 0, dp(2), 0) }
        mr.addView(tvMemChevron, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        memCard.addView(mr)
        bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(this@RunningActivity, c.surfaceVariant, 4)
            clipToOutline = true
        }
        memCard.addView(bar, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply { topMargin = dp(10) })
        tvSub = text("", c.onSurfaceVariant, Typo.caption).apply { setPadding(0, dp(8), 0, 0) }
        memCard.addView(tvSub)
        statChips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        memCard.addView(statChips)
        memDetailBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        memCard.addView(memDetailBox)
        content.addView(memCard, lp())

        // 说明默认收起：一行提示 + 「查看说明」展开
        val tipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(4), 0)
            isClickable = true
            setOnClickListener { tipsOpen = !tipsOpen; renderTips() }
        }
        tvTips = text("", c.primary, Typo.label, true)
        tipsRow.addView(tvTips)
        content.addView(tipsRow)
        tvTipsBody = text(
            "内存口径：卡片顶部「已用 / 总计 / 可用」来自系统 MemoryInfo（§ 可回收缓存也算进「可用」）；" +
                "展开项是 dumpsys meminfo 的分解（已用 PSS + 内核；可用 = 缓存 PSS + 缓存内核 + 实际可用）。\n" +
                "缓存属于可回收内存，不是被真正占满。\n" +
                "RSS 来自 ps，含共享页，通常偏大；PSS 来自 /proc/*/smaps_rollup，按比例分摊共享页，和系统设置里显示的一致。\n" +
                "刷新：进入本页时自动读取一次，之后下拉刷新或点右上 ⟳。",
            c.onSurfaceVariant, Typo.label).apply { setPadding(dp(4), dp(4), dp(4), 0) }
        content.addView(tvTipsBody)
        renderTips()

        // ---- 搜索 + 内存口径切换（RSS / PSS，放在搜索框右边，给过滤标签腾出整行） ----
        val search = m3Input("搜索应用 / 包名 / 进程", c)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun afterTextChanged(s: Editable?) { query = s?.toString() ?: ""; renderList() }
        })
        val toggle = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(2), dp(2), dp(2), dp(2))
            background = rounded(this@RunningActivity, Color.TRANSPARENT, 10, c.outline, 1)
        }
        fun seg(t: String, pss: Boolean): TextView = TextView(this).apply {
            text = t
            setTextSize(TypedValue.COMPLEX_UNIT_SP, Typo.label)
            setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
            setPadding(dp(9), dp(5), dp(9), dp(5))
            isClickable = true
            setOnClickListener {
                if (memPss != pss) {
                    memPss = pss
                    getSharedPreferences("cfg", MODE_PRIVATE).edit().putBoolean("mem_pss", pss).apply()
                    styleToggle()
                    renderList()
                    if (snap != null) tvSub.text = subLine(snap)
                }
            }
        }
        chipRss = seg("RSS", false)
        chipPss = seg("PSS", true)
        toggle.addView(chipRss)
        toggle.addView(chipPss)
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        searchRow.addView(search, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        searchRow.addView(toggle, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { marginStart = dp(8) })
        content.addView(searchRow, lp().apply { topMargin = dp(12) })

        // ---- 过滤标签（全部 / 用户 / 系统 带当前数量） ----
        chipBox = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val hsv = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipBox)
        }
        content.addView(hsv, lp().apply { topMargin = dp(10) })
        buildChips()
        styleToggle()

        tvHint = text("", c.error, Typo.caption).apply {
            setPadding(dp(4), dp(12), dp(4), 0)
            visibility = View.GONE
        }
        content.addView(tvHint)

        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(listBox, lp().apply { topMargin = dp(10) })

        sv = ScrollView(this).apply { addView(content) }
        val nav = bottomNav(c, Tab.RUN) { t -> switchTab(t) }
        content.padTopFor(header)
        navHider = NavHider(nav, header, this)

        // 下拉刷新 = 手动重读一次
        swRefresh = SwipeRefreshLayout(this).apply {
            addView(sv)
            setColorSchemeColors(c.primary)
            setOnRefreshListener { loadNow(true) }
        }.progressBelow(header)
        sv.setOnScrollChangeListener { _, _, scrollY, _, oldY ->
            navHider?.onScroll(scrollY, oldY)
            val child = sv.getChildAt(0) ?: return@setOnScrollChangeListener
            if (scrollY + sv.height >= child.height - dp(900)) appendNext()
        }
        // 导航栏浮在内容之上（叠层），上滑隐藏后没有空白
        val body = FrameLayout(this)
        body.addView(swRefresh, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        body.addView(nav, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        body.bottomInsetPadding(nav)
        root.addView(body, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // 内容后加会盖住顶栏，把顶栏提到最上层（否则 ⟳ 点不到）
        header.bringToFront()
        setContentView(root)
        m3Window(c)
    }

    private fun renderTips() {
        tvTips.text = if (tipsOpen) "收起说明 ▴" else "PSS · 系统内存统计 · 查看说明 ▾"
        tvTipsBody.visibility = if (tipsOpen) View.VISIBLE else View.GONE
    }

    // ---------------- 设备内存详情（点击内存卡展开） ----------------

    /** 取当前可用的缓存（本实例优先，其次跨实例缓存） */
    private fun cachedDetail(): Pair<Running.MemDetail?, Long> {
        if (memDetail != null && memDetailAt >= cAt) return memDetail to memDetailAt
        return cDetail to cAt
    }

    /** 进页面就后台预读一次：dumpsys meminfo 要 ~5.6 秒，提前读好，点卡片时直接展开 */
    private fun prefetchMemDetail() {
        if (memDetailLoading) return
        val (d, at) = cachedDetail()
        if (d != null && System.currentTimeMillis() - at < MEM_DETAIL_TTL) return
        val m = Sh.mode(this)
        if (m == null || m == Mode.NORMAL) return   // 普通模式读不了，别白跑
        loadMemDetail()
    }

    private fun toggleMemDetail() {
        memExpanded = !memExpanded
        if (memExpanded) {
            // 先显示已有缓存（有就瞬间出来），过期了再后台刷新
            val (d, at) = cachedDetail()
            if (d != null) { memDetail = d; memDetailAt = at }
            rebuildMemDetail()
            if (d == null || System.currentTimeMillis() - at > MEM_DETAIL_TTL) loadMemDetail()
        } else {
            rebuildMemDetail()
        }
    }

    private fun loadMemDetail() {
        if (memDetailLoading) return
        memDetailLoading = true
        if (memExpanded) rebuildMemDetail()
        Thread {
            val d = try { Running.loadMemDetail(this) } catch (t: Throwable) {
                Running.MemDetail().also { it.err = t.toString() }
            }
            runOnUiThread {
                memDetailLoading = false
                memDetail = d
                memDetailAt = System.currentTimeMillis()
                cDetail = d
                cAt = memDetailAt
                if (memExpanded) rebuildMemDetail()
            }
        }.start()
    }

    private fun fmtKb(kb: Long): String = when {
        kb >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.2f GB", kb / 1048576.0)
        kb >= 1024L -> String.format(java.util.Locale.US, "%.2f MB", kb / 1024.0)
        else -> "$kb KB"
    }

    private fun rebuildMemDetail() {
        memDetailBox.removeAllViews()
        if (!memExpanded) {
            memDetailBox.visibility = View.GONE
            tvMemChevron.text = "▾"
            return
        }
        memDetailBox.visibility = View.VISIBLE
        tvMemChevron.text = "▴"

        val d = memDetail
        if (d == null) {
            if (memDetailLoading) {
                memDetailBox.addView(text("读取中…（dumpsys meminfo 要几秒）", c.onSurfaceVariant, Typo.label)
                    .apply { setPadding(0, dp(10), 0, 0) })
            }
            return
        }
        if (!d.ok) {
            memDetailBox.addView(text(d.err.ifEmpty { "读取失败" }, c.error, Typo.label)
                .apply { setPadding(0, dp(10), 0, 0) })
            return
        }

        // ---- 设备内存 ----
        detailTitle("设备内存 · 系统 MemoryInfo 口径")
        memDetailBox.addView(detailBar(listOf(c.primary to d.usedKb, c.outlineVariant to d.freeKb)))
        memDetailBox.addView(legendRow(c.primary, "已用", fmtKb(d.usedKb)))
        memDetailBox.addView(legendRow(c.outlineVariant, "可用", fmtKb(d.freeKb)))

        // ---- 已用内存分解 ----
        detailTitle("已用内存分解 · PSS + 内核")
        memDetailBox.addView(detailBar(listOf(c.primary to d.usedPssKb, tint(c.primary, 0.45f) to d.kernelKb)))
        memDetailBox.addView(legendRow(c.primary, "已用 PSS", fmtKb(d.usedPssKb)))
        memDetailBox.addView(legendRow(tint(c.primary, 0.45f), "内核", fmtKb(d.kernelKb)))

        // ---- 可用内存分解 ----
        detailTitle("可用内存分解 · 缓存 + 实际可用")
        memDetailBox.addView(detailBar(listOf(
            tint(c.primary, 0.35f) to d.cachedPssKb,
            tint(c.primary, 0.18f) to d.cachedKernelKb,
            c.outlineVariant to d.realFreeKb
        )))
        memDetailBox.addView(legendRow(tint(c.primary, 0.35f), "缓存 PSS", fmtKb(d.cachedPssKb)))
        memDetailBox.addView(legendRow(tint(c.primary, 0.18f), "缓存内核", fmtKb(d.cachedKernelKb)))
        memDetailBox.addView(legendRow(c.outlineVariant, "实际可用", fmtKb(d.realFreeKb)))

        // ---- 其他 ----
        detailTitle("其他")
        memDetailBox.addView(kvRow("GPU", fmtKb(d.gpuKb)))
        memDetailBox.addView(fractionBar(d.gpuKb, d.totalKb, c.tertiary))
        memDetailBox.addView(kvRow("丢失内存", fmtKb(d.lostKb)))
        memDetailBox.addView(fractionBar(d.lostKb, d.totalKb, c.tertiary))

        // ---- ZRAM ----
        detailTitle("ZRAM")
        memDetailBox.addView(kvRow("ZRAM 物理", fmtKb(d.zramPhysicalKb)))
        memDetailBox.addView(fractionBar(d.zramPhysicalKb, d.swapTotalKb, c.primary))
        memDetailBox.addView(kvRow("ZRAM 交换已用", fmtKb(d.zramSwapKb) + " / " + fmtKb(d.swapTotalKb)))
        memDetailBox.addView(fractionBar(d.zramSwapKb, d.swapTotalKb, c.primary))

        // ---- 内存阈值 ----
        detailTitle("内存阈值")
        memDetailBox.addView(kvRow("OOM 阈值", fmtKb(d.oomKb)))
        memDetailBox.addView(fractionBar(d.oomKb, d.totalKb, c.outline))
        memDetailBox.addView(kvRow("恢复限制", fmtKb(d.restoreKb)))
        memDetailBox.addView(fractionBar(d.restoreKb, d.totalKb, c.outline))

        memDetailBox.addView(text(
            (if (memDetailLoading) "数据：dumpsys meminfo · 刷新中…\n" else "数据：dumpsys meminfo\n") +
                "点卡片收起；进页面时会后台预读一次（约 5 秒，只读一次）",
            c.onSurfaceVariant, Typo.micro).apply { setPadding(0, dp(10), 0, 0) })
    }

    private fun detailTitle(t: String) {
        memDetailBox.addView(text(t, c.onSurface, Typo.bodySmall, true).apply { setPadding(0, dp(14), 0, 0) })
    }

    /** 两段/多段比例条（按数值切分整条宽度） */
    private fun detailBar(parts: List<Pair<Int, Long>>): View {
        val total = parts.sumOf { it.second }.coerceAtLeast(1L)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(this@RunningActivity, tint(c.onSurface, 0.08f), 4)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply {
                topMargin = dp(8)
            }
        }
        parts.forEach { (col, v) ->
            if (v > 0) row.addView(View(this).apply {
                setBackgroundColor(col)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, v.toFloat() / total)
            })
        }
        return row
    }

    /** 固定最大值里的占比条（GPU / 丢失内存 / ZRAM / 阈值用） */
    private fun fractionBar(v: Long, max: Long, color: Int): View {
        val f = if (max > 0) (v.toFloat() / max).coerceIn(0f, 1f) else 0f
        val box = FrameLayout(this).apply {
            background = rounded(this@RunningActivity, tint(c.onSurface, 0.08f), 4)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply {
                topMargin = dp(4); bottomMargin = dp(6)
            }
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (f > 0f) row.addView(View(this).apply {
            setBackgroundColor(color)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, f)
        })
        row.addView(View(this), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, (1f - f).coerceAtLeast(0.0001f)))
        box.addView(row, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return box
    }

    private fun legendRow(color: Int, label: String, value: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        row.addView(View(this).apply {
            background = rounded(this@RunningActivity, color, 4, tint(c.onSurface, 0.18f), 1)
            layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(8) }
        })
        row.addView(text(label, c.onSurfaceVariant, Typo.caption), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(text(value, c.onSurface, Typo.caption, true))
        return row
    }

    private fun kvRow(label: String, value: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        row.addView(text(label, c.onSurfaceVariant, Typo.caption), lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(text(value, c.onSurface, Typo.caption, true))
        return row
    }

    private fun styleToggle() {
        listOf(chipRss to !memPss, chipPss to memPss).forEach { (tv, sel) ->
            tv.setTextColor(if (sel) c.onSecondaryContainer else c.onSurfaceVariant)
            tv.background = if (sel) rounded(this, c.secondaryContainer, 8)
            else rounded(this, Color.TRANSPARENT, 8)
        }
    }

    /** 内存口径列名 */
    private fun memLabel(): String = if (memPss) "PSS" else "RSS"

    private fun memOf(a: Running.A): Long = if (memPss) a.pssKb else a.rssKb
    private fun memOf(p: Running.P): Long = if (memPss) p.pssKb else p.rssKb

    private fun subLine(s: Running.Snap?): String {
        if (s == null || !s.ok) return ""
        val pssMiss = memPss && s.apps.isNotEmpty() && s.apps.all { it.pssKb == 0L }
        return "RAM 来自系统 MemoryInfo · 应用 ${s.apps.size} 个 · 进程 ${s.procCount} 个 · 服务 ${s.svcCount} 个 · 列表内存：${memLabel()}" +
            if (!pssMiss) "" else if (Sh.mode(this) == Mode.ROOT) "（读不到，系统限制）"
            else "（读不到：PSS 需要 Root，Shizuku / 普通模式请用 RSS）"
    }

    /** 进入页面（或从设置里改完权限回来）自动刷新一次；之后只手动点 ⟳ */
    override fun onResume() {
        super.onResume()
        if (themeKey0 != Theme.key(this)) { recreate(); return }
        loadNow(false)
        prefetchMemDetail()
    }

    // ---------------- 数据 ----------------

    private fun loadNow(manual: Boolean) {
        // 正在加载时不排队重跑（本轮结果就是最新的），但必须把下拉刷新的圈收掉，
        // 否则 SwipeRefreshLayout 先置 isRefreshing=true 后没人复位，圈会一直转。
        if (loading) { swRefresh?.isRefreshing = false; return }
        loading = true
        // 手动刷新（⟳ / 下拉）时把内存详情的缓存也标旧，下一轮 prefetch 会重读
        if (manual) { memDetailAt = 0L; cAt = 0L }
        Thread {
            val s = Running.load(this)
            runOnUiThread {
                loading = false
                snap = s
                render(s, manual)
                swRefresh?.isRefreshing = false
                if (manual) prefetchMemDetail()
            }
        }.start()
    }

    private fun render(s: Running.Snap, manual: Boolean) {
        if (!s.ok) {
            tvHint.text = s.err
            tvHint.visibility = View.VISIBLE
            listBox.removeAllViews()
            lastSig = ""
            tvMem.text = "内存 —"
            tvSub.text = ""
            statChips.removeAllViews()
            bar.removeAllViews()
            buildChips()
            swRefresh?.isRefreshing = false
            return
        }
        tvHint.visibility = View.GONE
        val used = (s.totalKb - s.availKb).coerceAtLeast(0L)
        tvMem.text = "已用 ${mb(used)} / 总计 ${mb(s.totalKb)} · 可用 ${mb(s.availKb)}"
        tvSub.text = subLine(s)
        bar.removeAllViews()
        if (s.totalKb > 0) {
            bar.addView(View(this).apply {
                setBackgroundColor(c.primary)
                layoutParams = lp(0, dp(8), used.coerceAtLeast(1L).toFloat())
            })
            bar.addView(View(this).apply {
                layoutParams = lp(0, dp(8), s.availKb.coerceAtLeast(1L).toFloat())
            })
        }

        val cnt = IntArray(8)
        s.apps.forEach { cnt[it.kind]++ }
        statChips.removeAllViews()
        listOf(Running.K_FG, Running.K_VIS, Running.K_SVC, Running.K_PERS, Running.K_CCH).forEach { k ->
            if (cnt[k] > 0) {
                statChips.addView(tag("${Running.KIND_NAMES[k]} ${cnt[k]}", kindColor(k), c.isDark),
                    lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
            }
        }

        buildChips()
        if (s.sig == lastSig && !manual) {
            // 列表结构没变：只原地刷一下每张卡片的内存数字
            s.apps.forEach { a -> cardSubs[a.pkg]?.text = subText(a) }
            return
        }
        lastSig = s.sig
        renderList()
    }

    private fun subText(a: Running.A): String {
        val v = memOf(a)
        val mem = if (v > 0) "${memLabel()} ${mb(v)}" else "${memLabel()} —"
        return "${a.procs.size} 个进程 · ${a.svcs.size} 个服务 · $mem"
    }

    /** 某个过滤标签在当前快照下能匹配多少项 */
    private fun filterCount(i: Int): Int {
        val s = snap ?: return 0
        if (!s.ok) return 0
        return s.apps.count { matchFilter(it, i) }
    }

    private fun matchFilter(a: Running.A, i: Int): Boolean = when (i) {
        1 -> !a.system
        2 -> a.system
        3 -> a.svcs.isNotEmpty()
        4 -> a.kind >= Running.K_CCH
        else -> true
    }

    private fun buildChips() {
        val names = arrayOf("全部", "用户", "系统", "服务", "缓存")
        chipBox.removeAllViews()
        names.forEachIndexed { i, raw ->
            val sel = i == filter
            // 只有「全部 / 用户 / 系统」带数量（跟系统管理器风格一致），后面两个不加避免挤
            val n = if (i <= 2) filterCount(i) else 0
            val s = if (n > 0) "$raw ($n)" else raw
            val tv = TextView(this).apply {
                text = s
                setTextSize(TypedValue.COMPLEX_UNIT_SP, Typo.label)
                setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
                setTextColor(if (sel) c.onSecondaryContainer else c.onSurfaceVariant)
                setPadding(dp(9), dp(6), dp(9), dp(6))
                background = if (sel) rounded(this@RunningActivity, c.secondaryContainer, 8)
                else rounded(this@RunningActivity, Color.TRANSPARENT, 8, c.outline, 1)
                isClickable = true
                setOnClickListener { filter = i; buildChips(); renderList() }
            }
            chipBox.addView(tv, lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(5) })
        }
    }

    private fun renderList() {
        val s = snap ?: return
        listBox.removeAllViews()
        cardSubs.clear()
        curList = emptyList()
        rendered = 0
        if (!s.ok) return
        val q = query.trim().lowercase()
        var labelBudget = 0
        val out = s.apps.filter { a ->
            if (!matchFilter(a, filter)) return@filter false
            if (q.isEmpty()) true
            else {
                var hit = a.pkg.lowercase().contains(q) || a.procs.any { it.name.lowercase().contains(q) }
                if (!hit) {
                    // 需要中文名兜底时才解析名字；分小批 gc，避免一次 mmap 太多 APK
                    if (++labelBudget > 0 && labelBudget % 8 == 0) Runtime.getRuntime().gc()
                    hit = displayName(a).lowercase().contains(q)
                }
                hit
            }
        }
        if (out.isEmpty()) {
            listBox.addView(text("没有匹配的应用", c.onSurfaceVariant, Typo.bodySmall))
            return
        }
        curList = out
        // 末尾的“加载更多”占位，卡片插在它前面
        footer = text("", c.onSurfaceVariant, Typo.label).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(10))
            visibility = View.GONE
        }
        listBox.addView(footer, lp())
        appendNext()
    }

    /** 追加一批卡片（懒加载，避免一次建 100+ 个卡片把内存撑高） */
    private fun appendNext() {
        val s = snap ?: return
        if (!s.ok || curList.isEmpty() || rendered >= curList.size) return
        val end = minOf(rendered + CHUNK, curList.size)
        for (i in rendered until end) {
            val idx = (listBox.childCount - 1).coerceAtLeast(0)
            listBox.addView(appCard(curList[i]), idx, lp().apply { bottomMargin = dp(8) })
        }
        rendered = end
        if (rendered < curList.size) {
            footer.visibility = View.VISIBLE
            footer.text = "上滑加载更多（已显示 $rendered / ${curList.size}）"
        } else {
            footer.visibility = View.GONE
        }
        // 加载图标时系统会把各应用的 APK 资源 mmap 进来（十几 MB/个），
        // 建完一批后提示 GC 一次，映射能尽快释放，避免 PSS 峰值挂很久
        sv.postDelayed({ Runtime.getRuntime().gc() }, 600)
    }

    // ---------------- 列表卡片 ----------------

    /** 应用名按需解析：只有要显示的卡片才去查（避免一次性把 100+ 个 APK 资源 mmap 进来） */
    private fun displayName(a: Running.A): String {
        if (a.name != a.pkg) return a.name
        val n = AppMeta.label(packageManager, a.pkg)
        if (n.isNotEmpty()) a.name = n
        return a.name
    }

    private fun kindColor(k: Int): Int = when (k) {
        Running.K_FG -> Tags.GREEN
        Running.K_VIS, Running.K_PRCP -> Tags.BLUE
        Running.K_SVC -> Tags.PURPLE
        else -> Tags.GRAY
    }

    private fun appCard(a: Running.A): LinearLayout {
        val cd = card(c, c.surfaceContainerLow, 20, 14, onClick = { showDetail(a) })
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(appIcon(packageManager, a.pkg, 44))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(displayName(a), c.onSurface, 17f, true))
        col.addView(text(if (a.system) "${a.pkg} · 系统" else a.pkg, c.onSurfaceVariant, Typo.label)
            .apply { setPadding(0, dp(2), 0, 0) })
        row.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        row.addView(tag(Running.KIND_NAMES[a.kind], kindColor(a.kind), c.isDark))
        cd.addView(row)
        val sub = text(subText(a), c.onSurfaceVariant, Typo.caption).apply { setPadding(0, dp(6), 0, 0) }
        cd.addView(sub)
        cardSubs[a.pkg] = sub
        return cd
    }

    // ---------------- 详情 ----------------

    private fun showDetail(a: Running.A) {
        val d = Dialog(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(20), dp(22), dp(12))
            background = glassBg(c, 28)
        }
        val hr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hr.addView(appIcon(packageManager, a.pkg, 40))
        val hc = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        hc.addView(text(displayName(a), c.onSurface, 19f, true))
        hc.addView(text(a.pkg, c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(2), 0, 0) })
        hr.addView(hc, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        hr.addView(tag(Running.KIND_NAMES[a.kind], kindColor(a.kind), c.isDark))
        root.addView(hr)

        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        body.addView(text("进程（${a.procs.size}）", c.onSurfaceVariant, Typo.caption, true)
            .apply { setPadding(0, dp(14), 0, 0) })
        a.procs.forEach { p -> body.addView(procRow(a, p, d)) }
        if (a.procs.isNotEmpty()) {
            body.addView(text("点进程可结束它（kill -9）", c.onSurfaceVariant, Typo.micro).apply { setPadding(0, dp(2), 0, dp(4)) })
        }

        if (a.svcs.isNotEmpty()) {
            body.addView(text("服务（${a.svcs.size}）", c.onSurfaceVariant, Typo.caption, true)
                .apply { setPadding(0, dp(12), 0, 0) })
            a.svcs.forEach { s -> body.addView(svcRow(s)) }
        }

        root.addView(ScrollView(this).apply { addView(body) },
            lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val btns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(8), 0, 0)
        }
        btns.addView(button("强行停止", Btn.TONAL, c) { d.dismiss(); confirmForceStop(a) })
        btns.addView(button("应用信息", Btn.TEXT, c) { d.dismiss(); openAppInfo(a.pkg) })
        btns.addView(button("关闭", Btn.TEXT, c) { d.dismiss() })
        root.addView(btns, lp())

        d.setContentView(root)
        d.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(),
                (resources.displayMetrics.heightPixels * 0.72f).toInt())
            w.setGravity(Gravity.CENTER)
            w.setDimAmount(0.20f)
            applyWindowBlur(w, 30)
        }
        d.show()
    }

    private fun procRow(a: Running.A, p: Running.P, d: Dialog): LinearLayout {
        val k = Running.kindOf(p.adj)
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.08f)), null, null)
            setOnClickListener { d.dismiss(); confirmKill(a, p) }
        }
        r.addView(tag(Running.KIND_NAMES[k], kindColor(k), c.isDark))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text("pid ${p.pid}", c.onSurface, Typo.bodySmall, true))
        col.addView(text(p.name, c.onSurfaceVariant, Typo.label).apply { setPadding(0, dp(1), 0, 0) })
        r.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) })
        val pv = memOf(p)
        r.addView(text(if (pv > 0) "${memLabel()} ${mb(pv)}" else "${memLabel()} —", c.onSurfaceVariant, Typo.label))
        return r
    }

    private fun svcRow(s: Running.S): LinearLayout {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(7), 0, dp(7))
        }
        r.addView(tag(if (s.fg) "前台服务" else "服务", if (s.fg) Tags.PURPLE else Tags.GRAY, c.isDark))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(s.cls, c.onSurface, Typo.bodySmall, true))
        col.addView(text(s.comp, c.onSurfaceVariant, Typo.micro).apply { setPadding(0, dp(1), 0, 0) })
        r.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) })
        return r
    }

    // ---------------- 动作 ----------------

    private fun confirmForceStop(a: Running.A) {
        val name = displayName(a)
        if (a.pkg in SYSTEM_PKGS) {
            // 系统包：多问一层，避免手滑把系统界面 / 设置干掉
            confirmDialog("强行停止系统应用？",
                "「$name」（${a.pkg}）是系统应用。\n\n" +
                    "强行停止可能导致系统界面重启、状态栏/通知异常，甚至需要重启手机恢复。\n" +
                    "真的要继续吗？",
                "继续", c) {
                optionsDialog("再次确认：停止「$name」？", listOf("确认：am force-stop ${a.pkg}"), c) {
                    runShell("am force-stop ${a.pkg}", "已强行停止 $name")
                }
            }
            return
        }
        optionsDialog("强行停止「$name」？", listOf("确认：结束该应用全部进程（am force-stop）"), c) {
            runShell("am force-stop ${a.pkg}", "已强行停止 $name")
        }
    }

    private fun confirmKill(a: Running.A, p: Running.P) {
        optionsDialog("结束进程？\n${p.name}（pid ${p.pid}）", listOf("确认：kill -9 ${p.pid}"), c) {
            runShell("kill -9 ${p.pid}", "已发送 kill -9 给 pid ${p.pid}")
        }
    }

    private fun runShell(cmd: String, okMsg: String) {
        val m = Sh.mode(this)
        if (m == null || m == Mode.NORMAL) {
            toast("需要 Root 或 Shizuku 模式（设置 → 权限方式）")
            return
        }
        Thread {
            val r = Privilege.of(this).exec(cmd, 8000)
            val err = r.errOrEmpty()
            runOnUiThread {
                toast(if (r.ok) okMsg else "执行失败：${err.take(80)}")
                loadNow(true)
            }
        }.start()
    }

    private fun openAppInfo(pkg: String) {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
        } catch (t: Throwable) { toast("打不开: $t") }
    }

    private fun mb(kb: Long): String {
        if (kb <= 0) return "0 MB"
        if (kb >= 1024L * 1024L) return String.format("%.1f GB", kb / 1048576.0)
        if (kb >= 1024L) return String.format("%.0f MB", kb / 1024.0)
        return "$kb KB"
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }
}
