package com.eta.notifmgr

/**
 * 「正在运行」的纯文本解析：把 dumpsys / ps 的输出切成结构化数据。
 * 不碰 Context、不跑 shell、不碰 Android API —— 全部可以在纯 JVM 单测里覆盖
 * （见 test/com/eta/notifmgr/RunningParseTest.kt），样本直接取自本机 Honor / Android 16 的真实输出。
 *
 * 之所以单独拆出来：这几段正则跨 ROM 最容易失效，而以前它和 exec 写在一起、一条单测都没有。
 */
object RunningParse {

    /** `dumpsys activity lru` 的一行：`#135: fg     TOP  LCMNFUAT 10906:io.github.mangi.eta/u0a420 act:...` */
    data class Lru(val pid: Int, val name: String, val uid: String, val adj: String, val st: String)

    /** 服务脚本输出的一行：`组件|包|pid:进程/用户|是否前台|前台次数` */
    data class Svc(val comp: String, val pkg: String, val appField: String, val fg: Boolean)

    /** 脚本输出按 `@@LRU / @@SVC / @@PS / @@PSS` 分段后的结果 */
    class Sections(
        val lru: List<String>,
        val svc: List<String>,
        val ps: Map<Int, Long>,
        val pss: Map<Int, Long>
    )

    /** 设备内存详情（`dumpsys meminfo` 末尾几行） */
    class MemDetail {
        var ok = false
        var err = ""
        var totalKb = 0L; var freeKb = 0L
        var cachedPssKb = 0L; var cachedKernelKb = 0L; var realFreeKb = 0L
        var usedKb = 0L; var usedPssKb = 0L; var kernelKb = 0L
        var gpuKb = 0L
        var lostKb = 0L
        var zramPhysicalKb = 0L; var zramSwapKb = 0L; var swapTotalKb = 0L
    }

    private val RE_LRU = Regex("""^\s*#\s*(\d+):\s+(\S+)\s+(\S+)\s+(\S+)\s+(\d+):(.+)/([^/\s]+)(?:\s|$)""")
    private val RE_PS = Regex("""^\s*(\d+)\s+(\d+)([mMkKgG]?)\s*$""")
    private val RE_PSS = Regex("""^/proc/(\d+)/smaps_rollup:Pss:\s+(\d+)\s*kB""")
    private val RE_NUM = Regex("""([0-9][0-9,]*)K""")

    private fun nums(seg: String): List<Long> =
        RE_NUM.findAll(seg).mapNotNull { it.groupValues[1].replace(",", "").toLongOrNull() }.toList()

    /** 按脚本的 `@@XXX` 标记分段；顺带把 ps / pss 行解析成 pid→KB */
    fun sections(out: String): Sections {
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
        return Sections(lru, svc, ps, pss)
    }

    /** lru 行 → 进程；`#` 编号 / adj / 状态 / 进程名 / 用户都取出来，解析不了返回 null */
    fun lru(line: String): Lru? {
        val m = RE_LRU.find(line) ?: return null
        val pid = m.groupValues[5].toIntOrNull() ?: return null
        return Lru(pid, m.groupValues[6], m.groupValues[7], m.groupValues[2], m.groupValues[3])
    }

    /** 服务行 → 一条服务记录；`组件 c:xxx` 的尾巴要削掉，包名空时从组件里取 */
    fun svc(line: String): Svc? {
        val p = line.split('|')
        if (p.size < 5) return null
        val comp = p[0].substringBefore(" c:")
        val pkg = p[1].ifEmpty { comp.substringBefore('/') }
        return Svc(comp, pkg, p[2], p[3] == "1")
    }

    /** 只算主用户（user 0）的进程：`u0a266` / `u0i17` / 纯数字 */
    fun isUser0(uidTok: String): Boolean =
        uidTok.startsWith("u0a") || uidTok.startsWith("u0i") || uidTok.all { it.isDigit() }

    /** ps 的内存列可能是 KB / MB / GB，统一成 KB */
    fun rssKb(v: Long, unit: String): Long = when (unit.lowercase()) {
        "m" -> v * 1024L
        "g" -> v * 1024L * 1024L
        else -> v
    }

    /** oom adj 字符串 → 状态分类（K_* 见 Running） */
    fun kindOf(adj: String): Int = when {
        adj.startsWith("fg") -> Running.K_FG
        adj.startsWith("vis") -> Running.K_VIS
        adj.startsWith("prcp") -> Running.K_PRCP
        adj.startsWith("svc") -> Running.K_SVC
        adj.startsWith("pers") -> Running.K_PERS
        adj.startsWith("sys") -> Running.K_SYS
        adj.startsWith("cch") -> Running.K_CCH
        else -> Running.K_OTHER
    }

    /** 进程名 → 包名：先直接命中，再按 `:` 前的进程名找，再逐段砍包名（`com.foo.bar:svc` → `com.foo.bar`） */
    fun resolvePkg(name: String, pk: Map<String, Boolean>): String {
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

    /**
     * `dumpsys meminfo` 末尾几行 → 内存详情。只认这 6 个前缀：
     * Total RAM / Free RAM / GPU / Used RAM / Lost RAM / ZRAM。
     */
    fun memDetail(out: String): MemDetail {
        val d = MemDetail()
        for (ln in out.lineSequence()) {
            val t = ln.trim()
            when {
                t.startsWith("Total RAM:") -> nums(t).firstOrNull()?.let { d.totalKb = it }
                t.startsWith("Free RAM:") -> nums(t).let { v ->
                    d.freeKb = v.getOrElse(0) { 0L }
                    d.cachedPssKb = v.getOrElse(1) { 0L }
                    d.cachedKernelKb = v.getOrElse(2) { 0L }
                    d.realFreeKb = v.getOrElse(3) { 0L }
                }
                t.startsWith("GPU:") -> nums(t).firstOrNull()?.let { d.gpuKb = it }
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
            }
        }
        d.ok = d.totalKb > 0 && d.usedKb > 0
        if (!d.ok) d.err = "没解析到内存数据（ROM 的 dumpsys meminfo 格式可能不同）"
        return d
    }
}
