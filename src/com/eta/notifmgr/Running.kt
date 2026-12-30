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

    /**
     * 设备内存详情（来自 `dumpsys meminfo` 末尾那几行，Honor 上大约 5 秒，所以只在展开时按需加载）：
     *   Total RAM: 15,602,372K (status normal)
     *    Free RAM: 8,650,625K (5,188,797K cached pss + 2,529,672K cached kernel + 932,156K free)
     *         GPU: 1,988,896K (1,894,948K dmabuf + 93,948K private)
     *    Used RAM: 10,531,257K (7,785,805K used pss + 2,745,452K kernel)
     *    Lost RAM: 2,002,872K
     *        ZRAM: 2,427,308K physical used for 8,132,532K in swap (16,777,212K total swap)
     *      Tuning: 384 (large 512), oom 322,560K, restore limit 107,520K (high-end-gfx)
     */
    class MemDetail {
        var ok = false
        var err = ""
        var totalKb = 0L; var freeKb = 0L
        var cachedPssKb = 0L; var cachedKernelKb = 0L; var realFreeKb = 0L
        var usedKb = 0L; var usedPssKb = 0L; var kernelKb = 0L
        var gpuKb = 0L; var gpuDmabufKb = 0L; var gpuPrivateKb = 0L
        var lostKb = 0L
        var zramPhysicalKb = 0L; var zramSwapKb = 0L; var swapTotalKb = 0L
        var oomKb = 0L; var restoreKb = 0L
        var tuning = ""
    }

    private val RE_NUM = Regex("""([0-9][0-9,]*)K""")

    private fun nums(seg: String): List<Long> =
        RE_NUM.findAll(seg).mapNotNull { it.groupValues[1].replace(",", "").toLongOrNull() }.toList()

    fun loadMemDetail(c: Context): MemDetail {
        val d = MemDetail()
        if (Sh.mode(c) == null || Sh.mode(c) == Mode.NORMAL) {
            d.err = "需要 Root 或 Shizuku 权限"
            return d
        }
        val cmd = "dumpsys meminfo | /system/bin/grep -E '^(Total RAM| Free RAM| +GPU| Used RAM| Lost RAM| +ZRAM| +Tuning):'"
        val res = Privilege.of(c).exec(cmd, 20000)
        // 同上：grep 没命中某些进程时退出码非 0，但输出可用 → 只看输出
        if (res.out.isEmpty()) {
            d.err = "读取失败：${res.err.ifEmpty { "没有输出" }}"
            return d
        }
        for (ln in res.out.lineSequence()) {
            val t = ln.trim()
            when {
                t.startsWith("Total RAM:") -> nums(t).firstOrNull()?.let { d.totalKb = it }
                t.startsWith("Free RAM:") -> {
                    nums(t).let { v ->
                        d.freeKb = v.getOrElse(0) { 0L }
                        d.cachedPssKb = v.getOrElse(1) { 0L }
                        d.cachedKernelKb = v.getOrElse(2) { 0L }
                        d.realFreeKb = v.getOrElse(3) { 0L }
                    }
                }
                t.startsWith("GPU:") -> nums(t).let { v ->
                    d.gpuKb = v.getOrElse(0) { 0L }
                    d.gpuDmabufKb = v.getOrElse(1) { 0L }
                    d.gpuPrivateKb = v.getOrElse(2) { 0L }
                }
                t.startsWith("Used RAM:") -> nums(t).let { v ->
                    d.usedKb = v.getOrElse(0) { 0L }
                    d.usedPssKb = v.getOrElse(1) { 0L }
                    d.kernelKb = v.getOrElse(2) { 0L }
                }
                t.startsWith("Lost RAM:") -> nums(t).firstOrNull()?.let { d.lostKb = it }
                t.startsWith("ZRAM:") -> nums(t).let { v ->
                    d.zramPhysicalKb = v.getOrElse(0) { 0L }
                    d.zramSwapKb = v.getOrElse(1) { 0L }
                    d.swapTotalKb = v.getOrElse(2) { 0L }
                }
                t.startsWith("Tuning:") -> {
                    d.tuning = t
                    val oom = Regex("""oom\s+([0-9][0-9,]*)K""").find(t)?.groupValues?.get(1)
                    val res = Regex("""restore limit\s+([0-9][0-9,]*)K""").find(t)?.groupValues?.get(1)
                    d.oomKb = oom?.replace(",", "")?.toLongOrNull() ?: 0L
                    d.restoreKb = res?.replace(",", "")?.toLongOrNull() ?: 0L
                }
            }
        }
        d.ok = d.totalKb > 0 && d.usedKb > 0
        if (!d.ok) d.err = "没解析到内存数据（ROM 的 dumpsys meminfo 格式可能不同）"
        return d
    }

    const val K_FG = 0
    const val K_VIS = 1
    const val K_PRCP = 2
    const val K_SVC = 3
    const val K_PERS = 4
    const val K_SYS = 5
    const val K_CCH = 6
    const val K_OTHER = 7
    val KIND_NAMES = arrayOf("前台运行", "可见", "可感知", "服务", "常驻", "系统", "缓存", "其他")

    fun kindOf(adj: String): Int = when {
        adj.startsWith("fg") -> K_FG
        adj.startsWith("vis") -> K_VIS
        adj.startsWith("prcp") -> K_PRCP
        adj.startsWith("svc") -> K_SVC
        adj.startsWith("pers") -> K_PERS
        adj.startsWith("sys") -> K_SYS
        adj.startsWith("cch") -> K_CCH
        else -> K_OTHER
    }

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

    private val RE_LRU = Regex("""^\s*#\s*(\d+):\s+(\S+)\s+(\S+)\s+(\S+)\s+(\d+):(.+)/([^/\s]+)(?:\s|$)""")
    private val RE_PS = Regex("""^\s*(\d+)\s+(\d+)([mMkKgG]?)\s*$""")
    private val RE_PSS = Regex("""^/proc/(\d+)/smaps_rollup:Pss:\s+(\d+)\s*kB""")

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

    private fun resolvePkg(name: String, pk: Map<String, Boolean>): String {
        if (pk.containsKey(name)) return name
        val base = name.substringBefore(':')
        if (pk.containsKey(base)) return base
        var s = base
        while (true) {
            val i = s.lastIndexOf('.')
            if (i <= 0) break
            s = s.substring(0, i)
            if (pk.containsKey(s)) return s
        }
        return base
    }

    private fun isUser0(uidTok: String): Boolean =
        uidTok.startsWith("u0a") || uidTok.startsWith("u0i") || uidTok.all { it.isDigit() }

    private fun rssKb(v: Long, unit: String): Long = when (unit.lowercase()) {
        "m" -> v * 1024L
        "g" -> v * 1024L * 1024L
        else -> v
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
            s.err = "当前是「普通（通知使用权）」模式。\n读取运行中的应用需要 Root 或 Shizuku 权限：\n设置 → 权限方式，切到 Root 或 Shizuku。"
            return s
        }
        val res = Privilege.of(c).exec(SCRIPT, 12000)
        val out = res.out
        // 注意：脚本最后一条 grep 命中不到文件时 su 会返回非 0，但输出是完整可用的
        // （实测 Honor 上 su exit=2 且 @@LRU 正常）。所以这里只看有没有输出，退出码只用于报错文案。
        if (out.isEmpty()) {
            s.ok = false
            s.err = "读取失败：${res.err.ifEmpty { "没有输出（su/Shizuku 不可用？）" }}"
            return s
        }

        // ---- 分段 ----
        var sec = 0
        val lru = ArrayList<String>()
        val svc = ArrayList<String>()
        val ps = HashMap<Int, Long>()
        val pss = HashMap<Int, Long>()
        for (raw in out.lineSequence()) {
            val ln = raw.trimEnd()
            when (ln) {
                "@@LRU" -> { sec = 1; continue }
                "@@SVC" -> { sec = 2; continue }
                "@@PS" -> { sec = 3; continue }
                "@@PSS" -> { sec = 4; continue }
            }
            when (sec) {
                1 -> if (ln.contains("#")) lru.add(ln)
                2 -> if (ln.contains("|")) svc.add(ln)
                3 -> RE_PS.find(ln)?.let { m ->
                    val pid = m.groupValues[1].toIntOrNull() ?: return@let
                    val v = m.groupValues[2].toLongOrNull() ?: 0L
                    ps[pid] = rssKb(v, m.groupValues[3])
                }
                4 -> RE_PSS.find(ln)?.let { m ->
                    val pid = m.groupValues[1].toIntOrNull() ?: return@let
                    pss[pid] = m.groupValues[2].toLongOrNull() ?: 0L
                }
            }
        }

        val pk = pkgs(c)
        val apps = LinkedHashMap<String, A>()

        // 注意：这里不查应用名（AppMeta.label 会让 PackageManager 把每个应用的 APK 资源
        // mmap 进本进程，115 个应用峰值会涨 200MB+）。名字由界面按卡片按需取（见 RunningActivity.displayName）
        fun appFor(pkg: String): A = apps.getOrPut(pkg) { A(pkg, pkg, pk[pkg] ?: false) }

        // ---- 进程 ----
        for (ln in lru) {
            val m = RE_LRU.find(ln) ?: continue
            val pid = m.groupValues[5].toIntOrNull() ?: continue
            val name = m.groupValues[6]
            val uid = m.groupValues[7]
            if (!isUser0(uid)) continue          // 跳过 user 128 之类（隐私空间/多开）
            val adj = m.groupValues[2]
            val st = m.groupValues[3]
            val pkg = resolvePkg(name, pk)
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
            val p = ln.split('|')
            if (p.size < 5) continue
            val compRaw = p[0]
            val pkg = p[1].ifEmpty { resolvePkg(compRaw.substringBefore('/'), pk) }
            if (!pk.containsKey(pkg)) continue
            val appField = p[2]                 // pid:proc/uid
            val pid = appField.substringBefore(':').toIntOrNull() ?: 0
            val tok = appField.substringAfter('/', "")
            if (tok.isNotEmpty() && !isUser0(tok)) continue
            val proc = appField.substringBefore("/").substringAfter(":")
            val comp = compRaw.substringBefore(" c:")
            val cls = comp.substringAfterLast('.')
            val fg = p[3] == "1"
            appFor(pkg).svcs.add(S(comp, cls, pkg, proc.ifEmpty { pkg }, fg))
            if (fg && pid > 0) { /* 前台服务信息已够 */ }
        }

        // ---- 归类 + 统计 ----
        var pc = 0; var sc = 0
        val list = ArrayList<A>()
        for (a in apps.values) {
            if (a.procs.isEmpty() && a.svcs.isEmpty()) continue
            a.kind = a.procs.minOfOrNull { kindOf(it.adj) } ?: K_OTHER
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
