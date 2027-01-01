package com.eta.notifmgr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 权限引导顶部状态的判定（Perms.summaryOf）。
 * 关键点：ok == null（系统查不了、需手动确认）不算已完成，不能当「全部开启」。
 * —— 之前引导页只数 ok == false，于是出现过「全部就绪 ✅」下面第 4 项却写「需手动确认」。
 *
 * 文案在 res/values / res/values-zh 里，JVM 单测里没有资源上下文，所以断言分支 [Perms.SumKind] 和计数。
 */
class PermsSummaryTest {

    @Test fun allTrue_allOn() {
        val s = Perms.summaryOf(listOf(true, true, true, true))
        assertEquals(Perms.SumKind.ALL_ON, s.kind)
        assertEquals(4, s.total)
        assertEquals(0, s.todo)
        assertEquals(0, s.manual)
    }

    @Test fun nullIsNotDone_onlyManualLeft() {
        val s = Perms.summaryOf(listOf(true, true, true, null))
        assertEquals(Perms.SumKind.AUTO_OK_MANUAL, s.kind)
        assertEquals(1, s.manual)
        assertEquals(1, s.todo)
        assertEquals(3, s.done)
    }

    @Test fun nullAndFalse_reportRemaining() {
        // 2 项已完成、1 项未开启、1 项需手动确认 → 还有 2 项待处理
        val s = Perms.summaryOf(listOf(true, true, false, null))
        assertEquals(Perms.SumKind.PROGRESS, s.kind)
        assertEquals(2, s.todo)
        assertEquals(2, s.done)
        assertEquals(4, s.total)
    }

    @Test fun allNull_manualOnly_isProgress() {
        // 全是需手动确认（没有可自动检测的项）→ 不能走「自动检测项已通过」分支
        val s = Perms.summaryOf(listOf(null, null))
        assertEquals(Perms.SumKind.PROGRESS, s.kind)
        assertEquals(2, s.todo)
        assertEquals(0, s.done)
    }

    @Test fun manualOnlyPlusOneDone() {
        val s = Perms.summaryOf(listOf(true, null, null))
        assertEquals(Perms.SumKind.AUTO_OK_MANUAL, s.kind)
        assertEquals(2, s.manual)
    }

    @Test fun noneDone_countsAll() {
        val s = Perms.summaryOf(listOf(false, false, false, null))
        assertEquals(Perms.SumKind.PROGRESS, s.kind)
        assertEquals(4, s.todo)
        assertEquals(0, s.done)
    }

    @Test fun neverAllOnWhenAnyNotDone() {
        val cases = listOf(
            listOf(true, true, true, null),
            listOf(true, true, false, null),
            listOf(false, false, false, false),
            listOf(null)
        )
        for (c in cases) assertTrue(Perms.summaryOf(c).kind != Perms.SumKind.ALL_ON)
        assertEquals(Perms.SumKind.ALL_ON, Perms.summaryOf(listOf(true)).kind)
    }
}
