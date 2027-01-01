package com.eta.notifmgr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自检结论的分支（level）和 types 位掩码拆分。
 * 文案在 res/values / res/values-zh 里，JVM 单测里没有资源上下文，所以断言结构而不是文字。
 */
class SelfCheckTest {
    private fun r(fail: Int = 0, warn: Int = 0): SelfCheck.Report {
        val items = ArrayList<CheckItem>()
        repeat(fail) { items.add(CheckItem("f$it", SelfCheck.FAIL, "x")) }
        repeat(warn) { items.add(CheckItem("w$it", SelfCheck.WARN, "x")) }
        repeat(2) { items.add(CheckItem("ok$it", SelfCheck.OK, "x")) }
        return SelfCheck.Report(items, true, true, Mode.ROOT, true, "",
            10, 20, 15, 0, 0)
    }

    @Test fun title_ok() {
        val x = r()
        assertEquals(SelfCheck.OK, x.level)
        assertEquals(0, x.failCount)
        assertEquals(0, x.warnCount)
    }

    @Test fun title_warn() {
        val x = r(warn = 2)
        assertEquals(SelfCheck.WARN, x.level)
        assertEquals(2, x.warnCount)
    }

    @Test fun title_fail_wins_over_warn() {
        val x = r(fail = 1, warn = 3)
        assertEquals(SelfCheck.FAIL, x.level)
        assertEquals(1, x.failCount)
        assertEquals(3, x.warnCount)
    }

    @Test fun describe_types_bitmask() {
        // 15 = 对话+提醒+静默+常驻；3 = 对话+提醒；8 = 常驻；0 = 无
        assertEquals(
            listOf(R.string.check_045, R.string.check_046, R.string.check_047, R.string.check_048),
            SelfCheck.typeParts(15)
        )
        assertEquals(listOf(R.string.check_045, R.string.check_046), SelfCheck.typeParts(3))
        assertEquals(listOf(R.string.check_048), SelfCheck.typeParts(8))
        assertTrue(SelfCheck.typeParts(0).isEmpty())
        assertEquals(listOf(R.string.check_047), SelfCheck.typeParts(4))
    }
}
