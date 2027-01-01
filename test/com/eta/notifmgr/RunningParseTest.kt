package com.eta.notifmgr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RunningParse 单测：样本全部取自本机（Honor AAK-AN00 / Android 16）真实输出的截段。
 * 这几段正则跨 ROM 最容易失效，以前一条测试都没有。
 */
class RunningParseTest {

    // ---- lru ----

    @Test fun lru_basic_line() {
        val p = RunningParse.lru("  #135: fg     TOP  LCMNFUAT 10906:io.github.mangi.eta/u0a420 act:activities|recents")
        assertEquals(10906, p!!.pid)
        assertEquals("io.github.mangi.eta", p.name)
        assertEquals("u0a420", p.uid)
        assertEquals("fg", p.adj)
        assertEquals("TOP", p.st)
    }

    @Test fun lru_sub_process_name_keeps_colon() {
        val p = RunningParse.lru("  #128: cch    CACC -------- 24070:com.hihonor.photos:vision/u0a221 act:client")
        assertEquals("com.hihonor.photos:vision", p!!.name)
        assertEquals("u0a221", p.uid)
        assertEquals("cch", p.adj)
    }

    @Test fun lru_garbage_returns_null() {
        assertNull(RunningParse.lru("ACTIVITY MANAGER LRU PROCESSES (dumpsys activity lru)"))
        assertNull(RunningParse.lru("  #12: fg TOP LCMNFUAT notapid:com.x/u0a1 act"))
        assertNull(RunningParse.lru(""))
    }

    @Test fun lru_user_space_check() {
        assertTrue(RunningParse.isUser0("u0a420"))
        assertTrue(RunningParse.isUser0("u0i17"))
        assertTrue(RunningParse.isUser0("1000"))
        assertFalse(RunningParse.isUser0("u10a420"))
        assertFalse(RunningParse.isUser0("u128a1"))
    }

    // ---- kindOf / resolvePkg / rssKb ----

    @Test fun kind_mapping() {
        assertEquals(Running.K_FG, RunningParse.kindOf("fg"))
        assertEquals(Running.K_VIS, RunningParse.kindOf("vis"))
        assertEquals(Running.K_PRCP, RunningParse.kindOf("prcp"))
        assertEquals(Running.K_SVC, RunningParse.kindOf("svcb"))
        assertEquals(Running.K_PERS, RunningParse.kindOf("pers"))
        assertEquals(Running.K_SYS, RunningParse.kindOf("sys"))
        assertEquals(Running.K_CCH, RunningParse.kindOf("cch+10"))
        assertEquals(Running.K_OTHER, RunningParse.kindOf("unknown"))
    }

    @Test fun resolve_pkg_variants() {
        val pk = mapOf(
            "com.tencent.mm" to false,
            "com.hihonor.photos" to true,
            "com.example.app" to false
        )
        assertEquals("com.tencent.mm", RunningParse.resolvePkg("com.tencent.mm", pk))
        assertEquals("com.tencent.mm", RunningParse.resolvePkg("com.tencent.mm:push", pk))
        assertEquals("com.hihonor.photos", RunningParse.resolvePkg("com.hihonor.photos:vision", pk))
        // 进程名比包名长一段（.remote）：逐段砍包名
        assertEquals("com.example.app", RunningParse.resolvePkg("com.example.app.remote", pk))
        // 完全不认识的：回退到 `:` 前那段
        assertEquals("org.unknown.svc", RunningParse.resolvePkg("org.unknown.svc:xx", pk))
    }

    @Test fun ps_units() {
        assertEquals(7532L, RunningParse.rssKb(7532, ""))
        assertEquals(7532L, RunningParse.rssKb(7532, "K"))
        assertEquals(1024L * 12, RunningParse.rssKb(12, "M"))
        assertEquals(1024L * 1024L * 3, RunningParse.rssKb(3, "g"))
    }

    // ---- svc ----

    @Test fun svc_line_basic() {
        val s = RunningParse.svc(
            "com.google.android.gms/.nearby.presence.service.LifeCycleService c:com.google.android.gms" +
                "|com.google.android.gms|9830:com.google.android.gms/u0a165|0|0"
        )
        assertEquals("com.google.android.gms/.nearby.presence.service.LifeCycleService", s!!.comp)
        assertEquals("com.google.android.gms", s.pkg)
        assertEquals("9830:com.google.android.gms/u0a165", s.appField)
        assertFalse(s.fg)
    }

    @Test fun svc_line_foreground_and_system_uid() {
        val s = RunningParse.svc(
            "com.hihonor.systemmanager/com.hihonor.harassmentinterception.service.HarassmentInterceptionService" +
                " c:com.hihonor.systemmanager|com.hihonor.systemmanager|9046:com.hihonor.systemmanager:service/1000|1|2"
        )
        assertTrue(s!!.fg)
        assertEquals("9046:com.hihonor.systemmanager:service/1000", s.appField)
    }

    @Test fun svc_line_short_or_broken_returns_null() {
        assertNull(RunningParse.svc("just-a-line"))
        assertNull(RunningParse.svc("a|b|c|d"))
    }

    @Test fun svc_empty_pkg_falls_back_to_component() {
        val s = RunningParse.svc("com.foo/.Svc c:com.foo||123:com.foo/u0a1|0|0")
        assertEquals("com.foo", s!!.pkg)
    }

    // ---- sections ----

    @Test fun sections_split_by_markers() {
        val out = """
            @@LRU
            ACTIVITY MANAGER LRU PROCESSES (dumpsys activity lru)
              #135: fg     TOP  LCMNFUAT 10906:io.github.mangi.eta/u0a420 act:activities|recents
            @@SVC
            com.foo/.Svc c:com.foo|com.foo|100:com.foo/u0a1|1|0
            @@PS
            PID   RSS
                1 7532
              100  12M
            @@PSS
            /proc/100/smaps_rollup:Pss:                 332 kB
            /proc/200/smaps_rollup:Pss:                  64 kB
        """.trimIndent()
        val sec = RunningParse.sections(out)
        assertEquals(1, sec.lru.size)
        assertEquals(1, sec.svc.size)
        assertEquals(7532L, sec.ps[1])
        assertEquals(12L * 1024, sec.ps[100])
        assertEquals(332L, sec.pss[100])
        assertEquals(64L, sec.pss[200])
    }

    @Test fun sections_ignores_noise_outside_sections() {
        val out = "some warning text\n@@LRU\n  not a lru line\n77777 999\n"
        val sec = RunningParse.sections(out)
        assertTrue(sec.lru.isEmpty())
        assertTrue(sec.ps.isEmpty())
    }

    // ---- meminfo ----

    @Test fun mem_detail_from_real_output() {
        val out = """
            Total RAM: 15,602,372K (status normal)
             Free RAM: 9,115,740K (4,311,664K cached pss + 3,310,508K cached kernel + 1,493,568K free)
                  GPU: 1,544,744K (1,389,456K dmabuf +   155,288K private)
             Used RAM: 8,756,107K (6,479,267K used pss + 2,276,840K kernel)
             Lost RAM: 2,022,889K
                 ZRAM: 2,040,936K physical used for 6,443,648K in swap (16,777,212K total swap)
        """.trimIndent()
        val d = RunningParse.memDetail(out)
        assertTrue(d.ok)
        assertEquals(15_602_372L, d.totalKb)
        assertEquals(9_115_740L, d.freeKb)
        assertEquals(4_311_664L, d.cachedPssKb)
        assertEquals(3_310_508L, d.cachedKernelKb)
        assertEquals(1_493_568L, d.realFreeKb)
        assertEquals(1_544_744L, d.gpuKb)
        assertEquals(8_756_107L, d.usedKb)
        assertEquals(6_479_267L, d.usedPssKb)
        assertEquals(2_276_840L, d.kernelKb)
        assertEquals(2_022_889L, d.lostKb)
        assertEquals(2_040_936L, d.zramPhysicalKb)
        assertEquals(6_443_648L, d.zramSwapKb)
        assertEquals(16_777_212L, d.swapTotalKb)
    }

    @Test fun mem_detail_empty_output_is_not_ok() {
        val d = RunningParse.memDetail("")
        assertFalse(d.ok)
        assertTrue(d.err.isNotEmpty())
    }

    @Test fun mem_detail_partial_still_ok_but_missing_fields_zero() {
        val d = RunningParse.memDetail("Total RAM: 1,000K\n Used RAM: 500K\n")
        assertTrue(d.ok)
        assertEquals(1_000L, d.totalKb)
        assertEquals(500L, d.usedKb)
        assertEquals(0L, d.gpuKb)
        assertEquals(0L, d.zramPhysicalKb)
    }
}
