package com.eta.notifmgr

import android.app.Activity
import android.content.Context
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 检查更新：读 GitHub Releases 的最新 release（api.github.com）。
 *
 * - 只在「设置 → 关于 → 检查更新」手动点、或首页自动检查时联网；**不发任何本机数据**。
 * - 自动检查：默认开，24 小时最多一次（`update_last`），可在设置里关（`update_auto`）。
 * - 「跳过此版本」写 `update_skip`（tag），同一个版本不再提示。
 * - 下载不代劳：弹出更新说明后，用系统浏览器打开 Release 页面（或 APK 直链），由用户自己装。
 */
object Update {
    private const val API = "https://api.github.com/repos/Apingkk/NotifMgr/releases/latest"
    private const val FILE = "cfg"
    private const val K_AUTO = "update_auto"
    private const val K_LAST = "update_last"
    private const val K_SKIP = "update_skip"
    private const val INTERVAL_MS = 24L * 3600 * 1000

    class Info(
        val tag: String,
        val version: String,
        val notes: String,
        val pageUrl: String,
        val apkUrl: String?
    )

    class Result(
        val ok: Boolean,
        val info: Info? = null,
        val err: String = "",
        val hasNew: Boolean = false
    )

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun currentVersion(c: Context): String = try {
        c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: ""
    } catch (_: Throwable) { "" }

    fun autoCheck(c: Context): Boolean = sp(c).getBoolean(K_AUTO, true)

    fun setAutoCheck(c: Context, on: Boolean) = sp(c).edit().putBoolean(K_AUTO, on).apply()

    fun lastCheckAt(c: Context): Long = sp(c).getLong(K_LAST, 0L)

    fun skippedTag(c: Context): String = sp(c).getString(K_SKIP, "") ?: ""

    fun skip(c: Context, tag: String) = sp(c).edit().putString(K_SKIP, tag).apply()

    fun markChecked(c: Context) = sp(c).edit().putLong(K_LAST, System.currentTimeMillis()).apply()

    /** 该不该自动查：开关开着、距上次超过 24h */
    fun shouldAutoCheck(c: Context): Boolean =
        autoCheck(c) && System.currentTimeMillis() - lastCheckAt(c) > INTERVAL_MS

    /**
     * 网络请求（**必须在后台线程调用**）。
     * 返回的 Result 里 hasNew 表示「最新版比当前新，且不是被跳过的那个 tag」。
     */
    fun check(c: Context): Result {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(API).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "NotifMgr/" + currentVersion(c))
            }
            val code = conn.responseCode
            if (code != 200) {
                return Result(false, err = Str.s(R.string.update_001, code))
            }
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val o = JSONObject(text)
            val tag = o.optString("tag_name", "")
            if (tag.isEmpty()) return Result(false, err = Str.s(R.string.update_002))
            val ver = tag.removePrefix("v").removePrefix("V")
            var apkUrl: String? = null
            o.optJSONArray("assets")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val a = arr.optJSONObject(i) ?: continue
                    val n = a.optString("name", "")
                    if (n.endsWith(".apk")) { apkUrl = a.optString("browser_download_url", "").ifEmpty { null }; break }
                }
            }
            val info = Info(
                tag = tag,
                version = ver,
                notes = o.optString("body", "").trim(),
                pageUrl = o.optString("html_url", "https://github.com/Apingkk/NotifMgr/releases"),
                apkUrl = apkUrl
            )
            val newer = compare(ver, currentVersion(c)) > 0
            val hasNew = newer && tag != skippedTag(c)
            Result(true, info, hasNew = hasNew)
        } catch (t: Throwable) {
            Result(false, err = t.message ?: t.toString())
        } finally {
            try { conn?.disconnect() } catch (_: Throwable) {}
        }
    }

    /** release 正文是 Markdown：显示前去掉标题井号、加粗星号、行内代码反引号 */
    fun cleanNotes(md: String): String {
        val out = StringBuilder()
        for (raw in md.lines()) {
            var l = raw.trimEnd()
            l = l.replace(Regex("^#{1,6}\\s*"), "")       // "## v1.2.2" -> "v1.2.2"
            l = l.replace("**", "").replace("`", "")
            l = l.replace(Regex("^- "), "· ")
            if (l.trim() == "---") continue
            out.append(l).append('\n')
        }
        return out.toString().trim()
    }

    /** 版本号比较：1.10.0 > 1.9.3；非数字段忽略 */
    fun compare(a: String, b: String): Int {
        val x = a.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val n = maxOf(x.size, y.size)
        for (i in 0 until n) {
            val p = x.getOrElse(i) { 0 }
            val q = y.getOrElse(i) { 0 }
            if (p != q) return if (p > q) 1 else -1
        }
        return 0
    }
}

/** 发现新版时的对话框：版本号 + 更新说明（截断）+ 打开 Release 页 / 跳过此版本 / 稍后 */
fun Activity.showUpdateDialog(info: Update.Info, c: M3, auto: Boolean) {
    val d = android.app.Dialog(this)
    val box = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setPadding(dp(24), dp(24), dp(24), dp(12))
        background = glassBg(c, 28)
    }
    box.addView(text(Str.s(R.string.update_003, info.tag), c.onSurface, Typo.title, true))
    box.addView(text(Str.s(R.string.update_004, Update.currentVersion(this), info.version), c.onSurfaceVariant, Typo.caption)
        .apply { setPadding(0, dp(6), 0, 0) })
    val notes = Update.cleanNotes(info.notes).take(1200).ifEmpty { Str.s(R.string.update_005) }
    val sv = android.widget.ScrollView(this).apply {
        addView(text(notes, c.onSurfaceVariant, Typo.caption).apply {
            setLineSpacing(0f, 1.2f)
            setPadding(0, dp(12), 0, 0)
        })
    }
    box.addView(sv, android.widget.LinearLayout.LayoutParams(
        android.widget.LinearLayout.LayoutParams.MATCH_PARENT, dp(220)))
    val row = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.END
        setPadding(0, dp(8), 0, 0)
    }
    row.addView(text(Str.s(R.string.update_006), c.onSurfaceVariant, Typo.caption).apply {
        setPadding(dp(12), dp(10), dp(12), dp(10))
        isClickable = true
        setOnClickListener {
            Update.skip(this@showUpdateDialog, info.tag)
            d.dismiss()
            Toast.makeText(this@showUpdateDialog, Str.s(R.string.update_007, info.tag), Toast.LENGTH_SHORT).show()
        }
    })
    row.addView(text(Str.s(R.string.update_008), c.onSurfaceVariant, Typo.caption).apply {
        setPadding(dp(12), dp(10), dp(12), dp(10))
        isClickable = true
        setOnClickListener { d.dismiss() }
    })
    row.addView(button(Str.s(R.string.update_009), Btn.FILLED, c) {
        d.dismiss()
        openUpdatePage(info)
    })
    box.addView(row)
    box.addView(text(
        if (auto) Str.s(R.string.update_010)
        else Str.s(R.string.update_011),
        c.onSurfaceVariant, Typo.micro).apply { setPadding(0, dp(4), 0, 0) })
    d.setContentView(box)
    dialogWindow(d)
}

/** 打开 Release 页面（优先 APK 直链，没有就打开页面） */
fun Activity.openUpdatePage(info: Update.Info) {
    try {
        startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse(info.apkUrl ?: info.pageUrl)))
    } catch (t: Throwable) {
        Toast.makeText(this, Str.s(R.string.update_012, t.message ?: t), Toast.LENGTH_SHORT).show()
    }
}
