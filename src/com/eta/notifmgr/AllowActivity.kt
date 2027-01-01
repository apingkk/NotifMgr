package com.eta.notifmgr

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 接管白名单：列出全部已装应用（用户 / 系统可筛选，可按名称 / 包名搜索）。
 * 勾选 = 这个应用的通知**不被接管**（照常留在通知栏）。
 * 数据：Capture.allow(c) 的 `包名` 项；渠道级项 `包名|渠道ID` 在顶部单独列出可移除。
 * 独立于「应用」页（不共用布局，也不读 ChanStore / 通知状态）。
 */
class AllowActivity : Activity() {
    private class AppBasic(val pkg: String, val label: String, val system: Boolean, val userId: Int = 0)

    companion object {
        private val LABELS = HashMap<String, String>()
    }

    private lateinit var c: M3
    private lateinit var listBox: LinearLayout
    private lateinit var filterRow: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var tvSub: TextView
    private var themeKey0 = ""
    /** 0 全部 / 1 用户 / 2 系统 */
    private var scope = 0
    private var query = ""
    private var apps: List<AppBasic> = emptyList()
    /** 分身空间的应用（userId != 0），单列一块放最上面 */
    private var clones: List<AppBasic> = emptyList()
    private var loaded = false
    private var loading = false
    private var curRows: List<AppBasic> = emptyList()
    private var rendered = 0
    private val CHUNK = 24
    private var footer: TextView? = null
    private var lastSig = ""

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        c = M3.of(this)
        themeKey0 = Theme.key(this)
        scope = getSharedPreferences("cfg", MODE_PRIVATE).getInt("allow_scope", 0)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(c.surface)
        }
        root.setOnApplyWindowInsetsListener { v, ins ->
            v.setPadding(0, ins.systemWindowInsetTop, 0, ins.systemWindowInsetBottom)
            ins
        }
        root.addView(topBar(c, "接管白名单", onBack = { finish() }), lp())
        tvSub = text("", c.onSurfaceVariant, 12.5f).apply { setPadding(dp(18), 0, dp(18), dp(8)) }
        root.addView(tvSub, lp())

        val search = m3Input("搜索应用 / 包名", c).apply {
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    query = s?.toString()?.trim()?.lowercase() ?: ""
                    forceRefresh()
                }
            })
        }
        root.addView(LinearLayout(this).apply {
            setPadding(dp(16), 0, dp(16), dp(6))
            addView(search)
        }, lp())

        filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(2), dp(16), dp(8))
        }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(filterRow)
        }, lp())

        listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(0), dp(16), dp(28))
        }
        scroll = ScrollView(this).apply {
            addView(listBox)
            setOnScrollChangeListener { _, _, y, _, _ ->
                if (y + height >= listBox.height - dp(240)) appendNext()
            }
        }
        root.addView(scroll, lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        m3Window(c)
        buildFilter()
        refresh()
        loadAppsAsync()
    }

    override fun onResume() {
        super.onResume()
        if (themeKey0 != Theme.key(this)) { recreate(); return }
        buildFilter()
        forceRefresh()
    }

    private fun buildFilter() {
        filterRow.removeAllViews()
        listOf("全部", "用户", "系统").forEachIndexed { i, label ->
            filterRow.addView(chip(label, scope == i) {
                scope = i
                getSharedPreferences("cfg", MODE_PRIVATE).edit().putInt("allow_scope", i).apply()
                buildFilter()
                forceRefresh()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            })
        }
        filterRow.addView(text("勾选 = 不接管（照常留在通知栏）", c.onSurfaceVariant, 11.5f)
            .apply { setPadding(dp(4), 0, 0, 0) })
    }

    private fun chip(label: String, selected: Boolean, onClick: () -> Unit): TextView =
        text(label, if (selected) c.primary else c.onSurfaceVariant, 12.5f, selected).apply {
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = RippleDrawable(
                ColorStateList.valueOf(tint(c.primary, 0.12f)),
                rounded(this@AllowActivity,
                    if (selected) tint(c.primary, 0.16f) else c.surfaceContainerLow, 16,
                    if (selected) tint(c.primary, 0.38f) else 0, 1),
                null)
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun loadAppsAsync() {
        if (loading) return
        loading = true
        val app = applicationContext
        Thread {
            val pm = app.packageManager
            val raw = try { pm.getInstalledApplications(0) } catch (_: Throwable) { emptyList() }
            var n = 0
            val out = raw.map { ai ->
                val pkg = ai.packageName
                val sys = (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0
                val label = LABELS[pkg] ?: AppMeta.label(pm, pkg).also { LABELS[pkg] = it }
                if (++n % 12 == 0) Runtime.getRuntime().gc()
                AppBasic(pkg, label.ifEmpty { pkg }, sys)
            }
            // 分身空间（用户 128 等）：主空间应用列表里看不到，用 pm 列出来
            val outClone = ArrayList<AppBasic>()
            try {
                val r = com.eta.notifmgr.priv.Privilege.of(app).exec("pm list users", 5000)
                if (r.ok) {
                    Regex("UserInfo\\{(\\d+):").findAll(r.out).map { it.groupValues[1].toInt() }
                        .filter { it != 0 && it < 900 }.forEach { uid ->
                            // 只列第三方的（-3）：分身空间里同样有一堆系统包 \/ overlay（android、webview、gms…），
                            // 用户只想看到微信这种真正在分身里跑的应用
                            val rr = com.eta.notifmgr.priv.Privilege.of(app)
                                .exec("pm list packages -3 --user $uid", 5000)
                            if (rr.ok) rr.out.lineSequence()
                                .map { it.trim().removePrefix("package:") }.filter { it.isNotEmpty() }
                                .forEach { pk ->
                                    val lb = LABELS[pk] ?: AppMeta.label(pm, pk).also { LABELS[pk] = it }
                                    outClone.add(AppBasic(pk, (lb.ifEmpty { pk }) + " · 分身" + if (uid != 128) " ($uid)" else "", false, uid))
                                }
                        }
                }
            } catch (_: Throwable) { }
            runOnUiThread {
                apps = out
                clones = outClone.distinctBy { it.pkg to it.userId }
                    .sortedWith(compareBy<AppBasic> { it.label.lowercase() }.thenBy { it.pkg })
                loaded = true
                loading = false
                forceRefresh()
            }
        }.start()
    }

    private fun forceRefresh() { lastSig = ""; refresh() }

    private fun refresh() {
        val allow = Capture.allow(this)
        val sig = "$loaded|$scope|$query|${allow.hashCode()}|${c.isDark}"
        if (sig == lastSig) return
        lastSig = sig

        // 渠道级放行 = 带 | 但不是「包名|uN」（分身整包键）的
        val userKeyRe = Regex("^.+\\|u\\d+$")
        val chanKeys = allow.filter { it.contains('|') && !userKeyRe.matches(it) }.sorted()
        val pkgAllow = allow.filter { !it.contains('|') }.toSet()
        val cloneAllow = allow.filter { userKeyRe.matches(it) }.toSet()

        val rows = apps.filter { a ->
            if (scope == 1 && a.system) return@filter false
            if (scope == 2 && !a.system) return@filter false
            if (query.isEmpty()) true
            else a.label.lowercase().contains(query) || a.pkg.lowercase().contains(query)
        }.sortedWith(compareBy<AppBasic> { it.label.lowercase() }.thenBy { it.pkg })

        curRows = rows
        rendered = 0
        listBox.removeAllViews()
        footer = null

        // 分身空间应用（独立勾选，键是 包名|u128，不影响主空间同名应用）
        if (clones.isNotEmpty() && scope != 2) {
            val cs = clones.filter { a ->
                if (query.isEmpty()) true
                else a.label.lowercase().contains(query) || a.pkg.lowercase().contains(query)
            }
            if (cs.isNotEmpty()) {
                listBox.addView(text("分身应用（${cs.size}）· 只在分身空间里，和主空间分开勾", c.onSurfaceVariant, 12.5f, true)
                    .apply { setPadding(dp(4), dp(2), dp(4), dp(6)) })
                cs.forEach { a ->
                    listBox.addView(row(a), lp().apply { bottomMargin = dp(8) })
                }
                listBox.addView(View(this).apply {
                    setBackgroundColor(tint(c.outlineVariant, 0.5f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        topMargin = dp(4); bottomMargin = dp(10)
                    }
                })
            }
        }

        // 渠道级放行（包名|渠道ID）：这些不来自应用勾选，单独列出可移除
        if (chanKeys.isNotEmpty()) {
            listBox.addView(text("渠道级放行（${chanKeys.size}）", c.onSurfaceVariant, 12.5f, true)
                .apply { setPadding(dp(4), dp(2), dp(4), dp(6)) })
            chanKeys.forEach { k ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(10), dp(12), dp(10))
                    background = rounded(this@AllowActivity, c.surfaceContainerLow, 14)
                    isClickable = true
                    setOnClickListener {
                        Capture.removeAllow(this@AllowActivity, k)
                        forceRefresh()
                        toast("已移除 $k")
                    }
                }
                row.addView(text(k, c.onSurface, 13.5f).apply {
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                }, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(text("移除", c.error, 12.5f, true))
                listBox.addView(row, lp().apply { bottomMargin = dp(8) })
            }
            listBox.addView(View(this).apply {
                setBackgroundColor(tint(c.outlineVariant, 0.5f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(4); bottomMargin = dp(10)
                }
            })
        }

        val f = text("", c.onSurfaceVariant, 12f).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(10))
            visibility = View.GONE
        }
        footer = f
        listBox.addView(f)

        if (rows.isEmpty()) {
            listBox.addView(text(if (loaded) "没有匹配的应用。\n换个关键词，或切到「全部」。" else "正在读取应用列表…",
                c.onSurfaceVariant, 14f).apply { setPadding(0, dp(8), 0, 0) })
            tvSub.text = if (!loaded) "正在读取应用列表…"
                         else "共 ${apps.size} 个应用 · 已放行 ${pkgAllow.size} 个"
            return
        }
        tvSub.text = "共 ${apps.size} 个应用 · 已放行 ${pkgAllow.size} 个 · 不接管勾选的应用"
        appendNext()
    }

    private fun appendNext() {
        if (curRows.isEmpty() || rendered >= curRows.size) return
        val end = minOf(rendered + CHUNK, curRows.size)
        val idx = (listBox.childCount - 1).coerceAtLeast(0)
        for (i in rendered until end) {
            listBox.addView(row(curRows[i]), idx + (i - rendered), lp().apply { bottomMargin = dp(8) })
        }
        rendered = end
        val f = footer
        if (rendered < curRows.size) {
            f?.visibility = View.VISIBLE
            f?.text = "上滑加载更多（已显示 $rendered / ${curRows.size}）"
        } else f?.visibility = View.GONE
        scroll.postDelayed({ Runtime.getRuntime().gc() }, 600)
    }

    private fun row(a: AppBasic): View {
        val pm = packageManager
        val key = Capture.appKey(a.pkg, a.userId)
        val on = Capture.allow(this).contains(key)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(12), dp(12))
            background = RippleDrawable(ColorStateList.valueOf(tint(c.onSurface, 0.06f)),
                rounded(this@AllowActivity, c.surfaceContainerLow, 16), null)
            isClickable = true
            setOnClickListener {
                if (on) {
                    Capture.removeAllow(this@AllowActivity, key)
                    toast("已取消放行：${a.label}")
                } else {
                    Capture.addAllow(this@AllowActivity, key)
                    // 白名单只对「之后到达」的通知生效；之前已被收纳（snooze）的立即释放回来
                    val n = releaseHeld(a.pkg, a.userId)
                    toast(if (n > 0) "已放行：${a.label}，并释放了 $n 条已收纳的通知"
                          else "已放行：${a.label}（不接管）")
                }
                forceRefresh()
            }
            contentDescription = "${a.label} ${a.pkg}${if (a.userId != 0) " 分身" else ""} ${if (on) "已放行" else "接管中"}"
        }
        row.addView(appIcon(pm, a.pkg, 36))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(text(a.label, c.onSurface, 15f, true)
            .apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        col.addView(text(if (a.userId != 0) "分身空间 · ${a.pkg}" else a.pkg, c.onSurfaceVariant, 11.5f)
            .apply { setPadding(0, dp(2), 0, 0); maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        row.addView(col, lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
        // 勾选框：勾 = 白名单（不接管）
        val box = TextView(this).apply {
            text = if (on) "✓" else ""
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(c.onPrimary)
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginStart = dp(10) }
            background = if (on) rounded(this@AllowActivity, c.primary, 8)
                       else rounded(this@AllowActivity, c.surface, 8, c.outline, 2)
        }
        row.addView(box)
        return row
    }

    /** 把该包「已被托管、还 snooze 在系统里」的通知立刻释放回通知栏，返回释放条数 */
    private fun releaseHeld(pkg: String, userId: Int = 0): Int {
        val pend = History.pendingRelease(this, includeOngoing = true)
            .filter { it.pkg == pkg && it.userId == userId }
        if (pend.isEmpty()) return 0
        var n = 0
        pend.forEach { g ->
            if (ListenerService.releaseHeld(g.fkey)) { History.markReleased(this, g.key()); n++ }
        }
        return n
    }

    private fun toast(s: String) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show()
    }
}
