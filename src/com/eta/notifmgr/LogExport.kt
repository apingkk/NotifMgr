package com.eta.notifmgr

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.provider.Settings
import com.eta.notifmgr.priv.Privilege
import java.io.File
import java.io.FileNotFoundException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 日志导出：把排查问题需要的诊断信息拼成一份纯文本。
 * 内容：设备 / 系统 / 应用版本、权限方式、状态自检、隐藏与延时规则摘要、设置、listener.log、diag.log、logcat 片段。
 * 不包含任何通知的标题 / 正文。
 *
 * 文件写到 外部应用目录/Android/data/<pkg>/files/logs/（拿不到就退回 filesDir/logs），
 * 通过 LogProvider（content://<pkg>.logs/<文件名>）分享给别的应用。
 */
object LogExport {
    const val AUTHORITY = "com.eta.notifmgr.logs"
    private const val DIR = "logs"

    fun dir(c: Context): File {
        val base = c.getExternalFilesDir(null)
        return File(base ?: c.filesDir, DIR)
    }

    fun uriFor(name: String): Uri = Uri.parse("content://$AUTHORITY/$name")

    /** 写文件，返回 File（文件名 notifmgr-log-yyyyMMdd-HHmmss.txt） */
    fun save(c: Context, text: String): File {
        val d = dir(c)
        if (!d.exists()) d.mkdirs()
        val name = "notifmgr-log-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"
        val f = File(d, name)
        f.writeText(text)
        return f
    }

    /** 拼日志文本。会跑 shell（自检 / logcat），需要在后台线程调用。 */
    fun build(c: Context): String {
        val sb = StringBuilder()
        val nl = "\n"
        val pm = c.packageManager

        sb.append(Str.s(R.string.log_001, nl))
        sb.append(Str.s(R.string.log_002)).append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())).append(nl)
        var vn = ""; var vc = 0
        try {
            val pi = pm.getPackageInfo(c.packageName, 0)
            vn = pi.versionName ?: ""; vc = pi.longVersionCode.toInt()
        } catch (_: Throwable) { }
        sb.append(Str.s(R.string.log_003)).append(AppMeta.label(pm, c.packageName)).append(" (").append(c.packageName).append(") v").append(vn)
            .append(" (").append(vc).append(")").append(nl)
        sb.append(Str.s(R.string.log_004)).append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            .append(" · Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")")
            .append(" · ").append(Build.SUPPORTED_ABIS.joinToString(",")).append(nl)
        sb.append(Str.s(R.string.log_005)).append(Build.DISPLAY ?: "").append(" · ").append(Build.FINGERPRINT ?: "").append(nl)
        val dm = c.resources.displayMetrics
        sb.append(Str.s(R.string.log_006)).append(dm.widthPixels).append('x').append(dm.heightPixels)
            .append(" · density ").append(dm.densityDpi).append(" · ").append(dm.density).append(nl)
        sb.append(Str.s(R.string.log_007)).append(Sh.mode(c)?.title ?: Str.s(R.string.log_008)).append("（").append(Sh.status(c)).append("）").append(nl)
        val granted = (Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: "")
            .contains(c.packageName)
        sb.append(Str.s(R.string.log_009)).append(if (granted) Str.s(R.string.log_010) else Str.s(R.string.log_011))
            .append(Str.s(R.string.log_012)).append(if (ListenerService.connected) Str.s(R.string.log_013) else Str.s(R.string.log_014)).append(nl)

        sb.append(nl).append(Str.s(R.string.log_015)).append(nl)
        try {
            SelfCheck.run(c).items.forEach { it ->
                val mark = when (it.level) {
                    SelfCheck.OK -> "[OK] "
                    SelfCheck.WARN -> "[WARN] "
                    else -> "[!] "
                }
                sb.append(mark).append(it.name).append("：").append(it.detail)
                    .append(if (it.hint.isEmpty()) "" else "（${it.hint}）").append(nl)
            }
        } catch (t: Throwable) { sb.append(Str.s(R.string.log_016)).append(t.toString()).append(nl) }

        sb.append(nl).append(Str.s(R.string.log_017)).append(nl)
        val hidden = Hidden.all(c)
        if (hidden.isEmpty()) sb.append(Str.s(R.string.log_018)).append(nl)
        hidden.sorted().forEach { key ->
            val i = key.indexOf('|')
            val pkg = if (i > 0) key.substring(0, i) else key
            val ch = if (i > 0) key.substring(i + 1) else ""
            val ri = Hidden.info(c, key)
            sb.append(pkg).append('|').append(ch)
                .append(Str.s(R.string.log_019)).append(ri?.chanName?.takeIf { it.isNotEmpty() } ?: "-")
                .append(Str.s(R.string.log_020)).append(Hidden.fmtTime(ri?.createdAt ?: 0L))
                .append(Str.s(R.string.log_021)).append(ri?.hits ?: 0)
                .append(Str.s(R.string.log_022)).append(Hidden.fmtTime(ri?.lastHit ?: 0L)).append(nl)
        }

        sb.append(nl).append(Str.s(R.string.log_023)).append(nl)
        val sn = Snoozed.all(c)
        if (sn.isEmpty()) sb.append(Str.s(R.string.log_024)).append(nl)
        sn.forEach { (key, r) ->
            sb.append(key).append(Str.s(R.string.log_025)).append(r.chanName.ifEmpty { "-" })
                .append(Str.s(R.string.log_026)).append(Hidden.fmtTime(r.until))
                .append(Str.s(R.string.log_027)).append(r.hits).append(Str.s(R.string.log_028)).append(nl)
        }

        sb.append(nl).append(Str.s(R.string.log_029)).append(nl)
        try {
            val cfg = c.getSharedPreferences("cfg", Context.MODE_PRIVATE).all
            if (cfg.isEmpty()) sb.append(Str.s(R.string.log_030)).append(nl)
            cfg.forEach { (k, v) -> sb.append(k).append('=').append(v).append(nl) }
        } catch (_: Throwable) { }

        // 缓冲区里的日志先落盘，导出的内容才是最新的
        try { LogSink.flushAll(c) } catch (_: Throwable) { }

        sb.append(nl).append(Str.s(R.string.log_031)).append(nl)
        sb.append(Diag.tail(c, "listener.log", 250).ifEmpty { Str.s(R.string.log_032) }).append(nl)

        sb.append(nl).append(Str.s(R.string.log_033)).append(nl)
        sb.append(Diag.tail(c, "diag.log", 250).ifEmpty { Str.s(R.string.log_034) }).append(nl)

        sb.append(nl).append("--- logcat ---").append(nl)
        sb.append(logcat(c)).append(nl)
        return sb.toString()
    }

    /** 过滤 logcat 噪声：丢空行、丢 logd 的 "beginning of ..." 二进制块和超长行 */
    private fun clean(s: String, maxLines: Int): String =
        s.lines()
            .filter { it.isNotBlank() && !it.contains("beginning of") && it.length <= 400 }
            .takeLast(maxLines)
            .joinToString("\n")
            .trim()
            .ifEmpty { Str.s(R.string.log_035) }

    private fun logcat(c: Context): String {
        val m = Sh.mode(c)
        if (m == Mode.ROOT || m == Mode.SHIZUKU) {
            val shell = Privilege.of(c)
            val a = shell.exec("logcat -d -t 4000 -s NotifMgr:V 2>/dev/null | tail -n 200", 8000).out
            val b = shell.exec(
                "logcat -d -t 4000 -s NotificationService:V NotificationListeners:V ManagedServices:V 2>/dev/null " +
                    "| grep -i 'notifmgr' | tail -n 120",
                8000
            ).out
            val out = StringBuilder()
            out.append(Str.s(R.string.log_036)).append("\n")
            out.append(clean(a, 200)).append("\n")
            out.append(Str.s(R.string.log_037)).append("\n")
            out.append(clean(b, 120))
            return out.toString()
        }
                return try {
            val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "400", "-s", "NotifMgr:V"))
            val txt = p.inputStream.bufferedReader().readText()
            p.waitFor()
            clean(txt, 120)
        } catch (t: Throwable) {
            Str.s(R.string.log_038, t.message)
        }
    }
}

/** 给 LogExport 做文件分享用：只读打开 logs 目录下的文件（app 私有的 FileProvider）。 */
class LogProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = context ?: throw FileNotFoundException("no context")
        val name = uri.lastPathSegment ?: throw FileNotFoundException("no name")
        if (name.contains('/') || name.contains("..") || name.isEmpty()) throw FileNotFoundException("bad name")
        val f = File(LogExport.dir(ctx), name)
        if (!f.exists()) throw FileNotFoundException(f.absolutePath)
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String = "text/plain"

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor? {
        val ctx = context ?: return null
        val name = uri.lastPathSegment ?: return null
        val f = File(LogExport.dir(ctx), name)
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val row = cols.map {
            when (it) {
                OpenableColumns.DISPLAY_NAME -> name
                OpenableColumns.SIZE -> if (f.exists()) f.length() else null
                else -> null
            }
        }
        return MatrixCursor(cols.map { it as String? }.toTypedArray(), 1).apply { addRow(row) }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
