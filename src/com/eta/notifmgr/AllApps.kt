package com.eta.notifmgr

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView

/**
 * 「全部应用」：本机装入的所有应用（+ 已读到类别的包）都能点进类别页，
 * 这样还没发过通知的应用 / 渠道也能提前设隐藏规则（没有这个入口只能按包名手打）。
 *
 * - 列表来自 PackageManager.getInstalledApplications + ChanStore 的包，应用名在后台线程读；
 *   读应用名会把各 APK 的资源 mmap 进来，所以每 12 个 gc 一次（同 RunningActivity 的做法）。
 * - 类别数 / 总开关只有 Root / Shizuku 读到类别时才有，读不到就只显示应用名 + 包名。
 */
fun Activity.showAllApps(c: M3, chans: Map<String, Pair<Boolean?, List<Chan>>>) {
    class Row(val pkg: String, val label: String, val chanCount: Int, val allow: Boolean?)

    val d = Dialog(this)
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(20), dp(16), dp(12))
        background = glassBg(c, 28)
    }
    box.addView(text("全部应用", c.onSurface, 20f, true).apply { setPadding(dp(8), 0, dp(8), 0) })
    val sub = text("正在读取应用列表…", c.onSurfaceVariant, 12f)
        .apply { setPadding(dp(8), dp(4), dp(8), dp(10)) }
    box.addView(sub)
    val et = m3Input("搜索应用名 / 包名", c)
    box.addView(et, lp().apply { topMargin = dp(4); bottomMargin = dp(8) })

    var rows: List<Row> = emptyList()
    var filtered: List<Row> = emptyList()

    val lv = ListView(this).apply {
        divider = null
        setPadding(0, 0, 0, 0)
        clipToPadding = false
    }
    val adapter = object : BaseAdapter() {
        override fun getCount(): Int = filtered.size
        override fun getItem(position: Int): Any = filtered[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val r = filtered[position]
            val v = LinearLayout(this@showAllApps).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(10), dp(8), dp(10))
                isClickable = true
                setOnClickListener {
                    d.dismiss()
                    startActivity(Intent(this@showAllApps, ChannelsActivity::class.java).putExtra("pkg", r.pkg))
                }
            }
            v.addView(text(if (r.label == r.pkg) r.pkg else r.label, c.onSurface, 15f))
            val bits = ArrayList<String>(2)
            if (r.label != r.pkg) bits.add(r.pkg)
            when {
                r.chanCount > 0 -> bits.add("${r.chanCount} 个类别" + if (r.allow == false) " · 总开关已关" else "")
                r.chanCount == 0 -> bits.add("没有类别" + if (r.allow == false) " · 总开关已关" else "")
                else -> bits.add(if (chans.isEmpty()) "类别未读取（需 Shizuku / Root）" else "点开查看类别")
            }
            v.addView(text(bits.joinToString(" · "), c.onSurfaceVariant, 12f))
            return v
        }
    }
    lv.adapter = adapter
    box.addView(lv, lp())

    fun applyFilter() {
        val q = et.text.toString().trim().lowercase()
        filtered = if (q.isEmpty()) rows else rows.filter {
            it.pkg.lowercase().contains(q) || it.label.lowercase().contains(q)
        }
        adapter.notifyDataSetChanged()
        sub.text = if (rows.isEmpty()) "还没有应用数据"
        else "共 ${rows.size} 个应用" + (if (q.isEmpty()) "" else " · 匹配 ${filtered.size} 个") + " · 点应用进入类别页"
    }
    et.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, cc: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, cc: Int) {}
        override fun afterTextChanged(s: android.text.Editable?) { applyFilter() }
    })

    val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
    btnRow.addView(button("关闭", Btn.TEXT, c) { d.dismiss() })
    box.addView(btnRow, lp().apply { topMargin = dp(4) })
    d.setContentView(box)
    d.window?.let { w ->
        w.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        w.setLayout((resources.displayMetrics.widthPixels * 0.92f).toInt(),
            (resources.displayMetrics.heightPixels * 0.74f).toInt())
        w.setGravity(Gravity.CENTER)
        w.setDimAmount(0.20f)
        applyWindowBlur(w, 30)
    }
    d.show()
    applyFilter()

    val app = applicationContext
    val snap = chans
    Thread {
        val pm = app.packageManager
        val installed = try {
            pm.getInstalledApplications(0).map { it.packageName }
        } catch (_: Throwable) { emptyList<String>() }
        val pkgs = LinkedHashSet<String>(installed)
        pkgs.addAll(snap.keys)
        val labels = HashMap<String, String>(pkgs.size)
        var n = 0
        for (p in pkgs) {
            labels[p] = AppMeta.label(pm, p)
            if (++n % 12 == 0) Runtime.getRuntime().gc()
        }
        val out = pkgs.map { p ->
            val ch = snap[p]
            Row(p, labels[p] ?: p, ch?.second?.size ?: -1, ch?.first)
        }.sortedWith(compareBy({ it.label.lowercase() }, { it.pkg }))
        runOnUiThread { if (d.isShowing) { rows = out; applyFilter() } }
    }.start()
}
