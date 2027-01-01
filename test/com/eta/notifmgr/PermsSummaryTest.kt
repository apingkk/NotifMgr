package com.eta.notifmgr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 权限引导顶部那句状态的判定（Perms.summary）。
 * 关键点：ok == null（系统查不了、需手动确认）不算已完成，不能当「全部开启」。
 * —— 之前引导页只数 ok == false，于是出现过「全部就绪 ✅」下面第 4 项却写「需手动确认」。
 */
class PermsSummaryTest {

    @Test fun allTrue_全部开启() {
        assertEquals("4 项权限已全部开启", Perms.summary(listOf(true, true, true, true)))
    }

    @Test fun nullIsNotDone_onlyManualLeft() {
        val line = Perms.summary(listOf(true, true, true, null))
        assertEquals("自动检测项已通过，1 项需手动确认", line)
        assertFalse(line.contains("全部"))
    }

    @Test fun nullAndFalse_reportRemaining() {
        // 2 项已完成、1 项未开启、1 项需手动确认 → 说「还有 2 项待处理」，不能说全部就绪
        val line = Perms.summary(listOf(true, true, false, null))
        assertEquals("还有 2 项待处理（已完成 2/4）", line)
    }

    @Test fun allNull_manualOnly_noFalseClaim() {
        // 全是需手动确认（没有可自动检测的项）：不能说「自动检测项已通过」，只能报进度
        val line = Perms.summary(listOf(null, null))
        assertEquals("还有 2 项待处理（已完成 0/2）", line)
        assertFalse(line.contains("已通过"))
    }

    @Test fun manualOnlyPlusOneDone_stillProgress() {
        // 1 项已开启 + 2 项需手动确认：还剩 2 项未完成，不能说「自动检测项已通过」以外的全部
        val line = Perms.summary(listOf(true, null, null))
        assertEquals("自动检测项已通过，2 项需手动确认", line)
        assertFalse(line.contains("已全部开启"))
    }

    @Test fun noneDone_countsAll() {
        assertEquals("还有 4 项待处理（已完成 0/4）", Perms.summary(listOf(false, false, false, null)))
    }

    @Test fun neverSaysAllWhenAnyNotDone() {
        val cases = listOf(
            listOf(true, true, true, null),
            listOf(true, true, false, null),
            listOf(false, false, false, false),
            listOf(null)
        )
        for (c in cases) assertFalse(Perms.summary(c).contains("已全部开启"))
        assertTrue(Perms.summary(listOf(true)).contains("已全部开启"))
    }
}
