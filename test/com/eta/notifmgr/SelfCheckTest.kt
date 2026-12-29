package com.eta.notifmgr

import org.junit.Assert.assertEquals
import org.junit.Test

class SelfCheckTest {
    private fun r(fail: Int = 0, warn: Int = 0): SelfCheck.Report {
        val items = ArrayList<CheckItem>()
        repeat(fail) { items.add(CheckItem("f$it", SelfCheck.FAIL, "x")) }
        repeat(warn) { items.add(CheckItem("w$it", SelfCheck.WARN, "x")) }
        repeat(2) { items.add(CheckItem("ok$it", SelfCheck.OK, "x")) }
        return SelfCheck.Report(items, true, true, Mode.ROOT, true, "可用（su 正常）",
            10, 20, 15, 0, 0)
    }

    @Test fun title_ok() {
        assertEquals("运行正常", r().title)
        assertEquals(SelfCheck.OK, r().level)
    }

    @Test fun title_warn() {
        val x = r(warn = 2)
        assertEquals("部分可用（2 项受限）", x.title)
        assertEquals(SelfCheck.WARN, x.level)
    }

    @Test fun title_fail_wins_over_warn() {
        val x = r(fail = 1, warn = 3)
        assertEquals("需要处理（1 项）", x.title)
        assertEquals(SelfCheck.FAIL, x.level)
    }

    @Test fun describe_types_bitmask() {
        assertEquals("对话 + 提醒 + 静默 + 常驻", SelfCheck.describe(15))
        assertEquals("对话 + 提醒", SelfCheck.describe(3))
        assertEquals("常驻", SelfCheck.describe(8))
        assertEquals("无", SelfCheck.describe(0))
    }
}
