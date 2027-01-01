package com.eta.notifmgr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogBufferTest {

    @Test fun drain_returns_lines_in_write_order_and_clears() {
        val b = LogBuffer(10)
        b.add("a\n"); b.add("b\n"); b.add("c\n")
        assertEquals(listOf("a\n", "b\n", "c\n"), b.drain())
        assertEquals(0, b.size())
        assertTrue(b.drain().isEmpty())
    }

    @Test fun over_cap_drops_oldest_keeps_newest() {
        val b = LogBuffer(3)
        for (i in 1..5) b.add("$i\n")
        assertEquals(3, b.size())
        assertEquals(listOf("3\n", "4\n", "5\n"), b.drain())
    }

    @Test fun cap_one_keeps_only_last() {
        val b = LogBuffer(1)
        b.add("x\n"); b.add("y\n")
        assertEquals(listOf("y\n"), b.drain())
    }

    @Test fun cap_below_one_is_clamped_to_one() {
        val b = LogBuffer(0)
        b.add("x\n"); b.add("y\n")
        assertEquals(listOf("y\n"), b.drain())
    }

    @Test fun concurrent_add_and_drain_lose_nothing() {
        val b = LogBuffer(10_000)
        val threads = (1..4).map { t ->
            Thread {
                for (i in 0 until 500) b.add("$t-$i\n")
            }.also { it.start() }
        }
        threads.forEach { it.join() }
        val all = b.drain()
        assertEquals(2000, all.size)
        assertEquals(0, b.size())
    }
}
