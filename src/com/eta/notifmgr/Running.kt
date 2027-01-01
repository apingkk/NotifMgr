package com.eta.notifmgr

import android.app.ActivityManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.eta.notifmgr.priv.Privilege

/**
 * 「正在运行的应用」数据快照。
 * 来源（都通过 Root / Shizuku 跑 shell）：
 *  - `dumpsys activity lru`：每进程的 pid、进程名、uid、oom adj 类别（fg/vis/svc/cch…）、procState
 *  - `dumpsys activity services | awk`：ServiceRecord 精简成一行（组件|包|进程|是否前台|前台次数）
 *  - `ps -A -o pid,rss`：每进程 RSS（KB），比 dumpsys meminfo 快几百倍（meminfo 要 6~10 秒）
 * 内存总量/可用来自 ActivityManager.MemoryInfo，不需要 shell。
 * `dumpsys activity lru` + services 只要 ~25ms，所以页面可以每 3 秒自动刷新。
 */
object Running {
    class P(val pid: Int, val name: String, val adj: String, val st: String) {
        var rssKb = 0L
        var pssKb = 0L
    }
    class S(val comp: String, val cls: String, val pkg: String, val proc: String, val fg: Boolean)
    class A(val pkg: String, var name: String, val system: Boolean) {
        val procs = ArrayList<P>()
        val svcs = ArrayList<S>()
        var rssKb = 0L
        var pssKb = 0L
        var kind = K_CCH
    }

    class Snap {
        var ok = false
        var err = ""
        var apps: List<A> = emptyList()
        var procCount = 0
        var svcCount = 0
        var totalKb = 0L
        var availKb = 0L
        var sig = ""
    }

    fun loadMemDetail(c: Context): RunningParse.MemDetail {
        if (Sh.mode(c) == null || Sh.mode(c) == Mode.NORMAL) {
            return RunningParse.MemDetail().also { it.err = Str.s(R.string.run_001) }
        }
        val cmd = "dumpsys meminfo | /system/bin/grep -E '^(Total RAM| Free RAM| +GPU| Used RAM| Lost RAM| +ZRAM):'"
        val res = Privilege.of(c).exec(cmd, 20000)
        // 同上：grep 没命中某些进程时退出码非 0，但输出可用 → 只看输出
        if (res.out.isEmpty()) {
            return RunningParse.MemDetail().also { it.err = Str.s(R.string.run_002, res.err.ifEmpty { Str.s(R.string.misc_001) }) }
        }
        return RunningParse.memDetail(res.out)
    }

    const val K_FG = 0
    const val K_VIS = 1
    const val K_PRCP = 2
    const val K_SVC = 3
    const val K_PERS = 4
    const val K_SYS = 5
    const val K_CCH = 6
    const val K_OTHER = 7
    /** 进程分类名：按需取（数组存的是资源 id），换语言后即时生效 */
    private val KIND_RES = intArrayOf(R.string.run_003, R.string.run_004, R.string.run_005, R.string.run_006, R.string.run_007, R.string.run_008, R.string.run_009, R.string.run_010)
    fun kindName(k: Int): String = Str.s(KIND_RES[k.coerceIn(0, KIND_RES.size - 1)])


    private const val SCRIPT = """echo '@@LRU'
dumpsys activity lru
echo '@@SVC'
dumpsys activity services | /system/bin/awk '
/^  \* ServiceRecord\{/ {
  if (h != "") printf "%s|%s|%s|%s|%s\n", h, pkg, app, fg, sf
  h = $0; sub(/^  \* ServiceRecord\{[0-9a-fA-F]+ /, "", h); sub(/\}.*/, "", h); sub(/^u[0-9]+ /, "", h)
  pkg = ""; app = ""; fg = 0; sf = 0; next
}
/^    packageName=/ { v = $0; sub(/^ +packageName=/, "", v); pkg = v; next }
/^    app=ProcessRecord\{/ { if (app == "") { v = $0; sub(/^ +app=ProcessRecord\{[0-9a-fA-F]+ /, "", v); sub(/\}.*/, "", v); app = v } next }
/^    isForeground=true/ { fg = 1; next }
/^    startForegroundCount=/ { v = $0; sub(/^ +startForegroundCount=/, "", v); sf = v + 0; next }
END { if (h != "") printf "%s|%s|%s|%s|%s\n", h, pkg, app, fg, sf }
'
echo '@@PS'
ps -A -o pid,rss
echo '@@PSS'
/system/bin/grep -H '^Pss:' /proc/[0-9]*/smaps_rollup 2>/dev/null
"""


    // 已安装包列表缓存（分包判断用），60 秒
    @Volatile private var pkgCache: Map<String, Boolean> = emptyMap()   // pkg -> 是否系统应用
    @Volatile private var pkgAt = 0L

    @Synchronized
    private fun pkgs(c: Context): Map<String, Boolean> {
        val now = System.currentTimeMillis()
        if (pkgCache.isNotEmpty() && now - pkgAt < 60_000) return pkgCache
        val m = HashMap<String, Boolean>()
        try {
            val pm = c.packageManager
            for (pi in pm.getInstalledPackages(0)) {
                val ai = pi.applicationInfo
                val sys = ai != null && (ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                m[pi.packageName] = sys
            }
        } catch (_: Throwable) { }
        if (m.isNotEmpty()) { pkgCache = m; pkgAt = now }
        return pkgCache.ifEmpty { pkgCache }
    }

    fun load(c: Context): Snap {
        val s = Snap()
        val am = c.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        am?.let {
            val mi = ActivityManager.MemoryInfo()
            it.getMemoryInfo(mi)
            s.totalKb = mi.totalMem / 1024
            s.availKb = mi.availMem / 1024
        }
        if (Sh.mode(c) == null || Sh.mode(c) == Mode.NORMAL) {
            s.ok = false
            s.err = Str.s(R.string.run_011)
            return s
        }
        val res = Privilege.of(c).exec(SCRIPT, 12000)
        val out = res.out
        // 注意：脚本最后一条 grep 命中不到文件时 su 会返回非 0，但输出是完整可用的
        // （实测 Honor 上 su exit=2 且 @@LRU 正常）。所以这里只看有没有输出，退出码只用于报错文案。
        if (out.isEmpty()) {
            s.ok = false
            s.err = Str.s(R.string.run_012, res.err.ifEmpty { Str.s(R.string.misc_002) })
            return s
        }

        // ---- 分段（纯函数见 RunningParse.sections）----
        val sec = RunningParse.sections(out)
        val lru = sec.lru
        val svc = sec.svc
        val ps = sec.ps
        val pss = sec.pss

        val pk = pkgs(c)
        val apps = LinkedHashMap<String, A>()

        // 注意：这里不查应用名（AppMeta.label 会让 PackageManager 把每个应用的 APK 资源
        // mmap 进本进程，115 个应用峰值会涨 200MB+）。名字由界面按卡片按需取（见 RunningActivity.displayName）
        fun appFor(pkg: String): A = apps.getOrPut(pkg) { A(pkg, pkg, pk[pkg] ?: false) }

        // ---- 进程 ----
        for (ln in lru) {
            val p0 = RunningParse.lru(ln) ?: continue
            if (!RunningParse.isUser0(p0.uid)) continue   // 跳过 user 128 之类（隐私空间/多开）
            val pid = p0.pid
            val name = p0.name
            val adj = p0.adj
            val st = p0.st
            val pkg = RunningParse.resolvePkg(name, pk)
            val a = appFor(pkg)
            val pp = P(pid, name, adj, st)
            pp.rssKb = ps[pid] ?: 0L
            pp.pssKb = pss[pid] ?: 0L
            a.procs.add(pp)
            a.rssKb += pp.rssKb
            a.pssKb += pp.pssKb
        }

        // ---- 服务 ----
        for (ln in svc) {
            val r = RunningParse.svc(ln) ?: continue
            val pkg = if (pk.containsKey(r.pkg)) r.pkg else RunningParse.resolvePkg(r.pkg, pk)
            if (!pk.containsKey(pkg)) continue
            val tok = r.appField.substringAfter('/', "")
            if (tok.isNotEmpty() && !RunningParse.isUser0(tok)) continue
            val proc = r.appField.substringBefore("/").substringAfter(":")
            val cls = r.comp.substringAfterLast('.')
            appFor(pkg).svcs.add(S(r.comp, cls, pkg, proc.ifEmpty { pkg }, r.fg))
        }

        // ---- 归类 + 统计 ----
        var pc = 0; var sc = 0
        val list = ArrayList<A>()
        for (a in apps.values) {
            if (a.procs.isEmpty() && a.svcs.isEmpty()) continue
            a.kind = a.procs.minOfOrNull { RunningParse.kindOf(it.adj) } ?: K_OTHER
            // 有前台服务的进程，至少算「服务」而不是缓存
            if (a.svcs.any { it.fg } && a.kind > K_SVC) a.kind = K_SVC
            pc += a.procs.size
            sc += a.svcs.size
            list.add(a)
        }
        list.sortWith(compareBy<A> { it.kind }.thenByDescending { it.rssKb })
        s.apps = list
        s.procCount = pc
        s.svcCount = sc
        s.ok = true
        // sig 只看「结构」（哪些应用/进程/服务、状态），不含内存数值：
        // 内存数值每 3 秒原地更新，避免整个列表重建导致闪烁
        s.sig = buildString {
            for (a in list) {
                append(a.pkg).append('|').append(a.kind).append('|')
                a.procs.forEach { append(it.pid).append(',').append(it.adj).append(';') }
                a.svcs.forEach { append(it.cls).append(it.fg).append(';') }
                append('\n')
            }
        }
        return s
    }
}
