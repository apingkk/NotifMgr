package com.eta.notifmgr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CapStateTest {

    private val K = "0|com.tencent.mm|10266|groupA|10266"
    private val K2 = "0|com.tencent.mm|10266|groupB|10266"

    // ---- 基本转移 ----

    @Test fun hold_then_isHeld() {
        val s = CapState().reduce(CapEvent.Hold(K, 1_000L))
        assertTrue(s.isHeld(K))
        assertFalse(s.isReleased(K))
        assertEquals(1_000L, s.held[K])
    }

    @Test fun hold_clears_released_same_key() {
        val s = CapState().reduce(CapEvent.Release(K, 1_000L)).reduce(CapEvent.Hold(K, 2_000L))
        assertTrue(s.isHeld(K))
        assertFalse(s.isReleased(K))
        assertEquals(2_000L, s.held[K])
    }

    @Test fun hold_other_key_keeps_previous() {
        val s = CapState().reduce(CapEvent.Hold(K, 1_000L)).reduce(CapEvent.Hold(K2, 2_000L))
        assertEquals(2, s.held.size)
    }

    @Test fun clearHeld_removes_only_held() {
        val s = CapState().reduce(CapEvent.Hold(K, 1_000L)).reduce(CapEvent.ClearHeld(K))
        assertFalse(s.isHeld(K))
        assertFalse(s.isReleased(K))
    }

    @Test fun release_moves_held_to_released() {
        val s = CapState().reduce(CapEvent.Hold(K, 1_000L)).reduce(CapEvent.Release(K, 5_000L))
        assertFalse(s.isHeld(K))
        assertTrue(s.isReleased(K))
        assertEquals(5_000L, s.released[K])
    }

    @Test fun untrack_clears_both() {
        val s = CapState().reduce(CapEvent.Hold(K, 1L)).reduce(CapEvent.Release(K, 2L)).reduce(CapEvent.Untrack(K))
        assertFalse(s.isHeld(K)); assertFalse(s.isReleased(K))
        val t = CapState().reduce(CapEvent.Hold(K, 1L)).reduce(CapEvent.Untrack(K))
        assertFalse(t.isHeld(K))
    }

    @Test fun removed_keeps_held_but_clears_others() {
        // 我们 snooze 的：系统也会回调 removed，held 要保留
        val s = CapState().reduce(CapEvent.Hold(K, 1L)).reduce(CapEvent.Removed(K))
        assertTrue(s.isHeld(K))
        // 已放回的 / 无关的：清掉
        val r = CapState().reduce(CapEvent.Release(K2, 2L)).reduce(CapEvent.Removed(K2))
        assertFalse(r.isReleased(K2))
    }

    // ---- wasJustReleased（10 秒窗口，从 released 的时间戳推出来） ----

    @Test fun wasJustReleased_within_10s_only() {
        val s = CapState().reduce(CapEvent.Release(K, 100_000L))
        assertTrue(s.wasJustReleased(K, 100_000L))
        assertTrue(s.wasJustReleased(K, 109_999L))
        assertFalse(s.wasJustReleased(K, 110_001L))
        assertFalse(s.wasJustReleased(K2, 100_000L))
    }

    // ---- Prune ----

    @Test fun prune_drops_expired_held_and_released() {
        val now = 100 * 3600_000L
        val s = CapState(
            held = mapOf(K to now - CapState.SNOOZE_TTL_MS - 1, K2 to now - 1_000L),
            released = mapOf(K to now - CapState.RELEASED_TTL_MS - 1, K2 to now - 1_000L)
        ).reduce(CapEvent.Prune(now))
        assertFalse(s.isHeld(K)); assertTrue(s.isHeld(K2))
        assertFalse(s.isReleased(K)); assertTrue(s.isReleased(K2))
    }

    @Test fun prune_boundary_keeps_entry_just_inside_ttl() {
        val now = 100 * 3600_000L
        val alive = CapState(held = mapOf(K to now - CapState.SNOOZE_TTL_MS + 1)).reduce(CapEvent.Prune(now))
        assertTrue(alive.held.isNotEmpty())
        // 差值刚好等于 TTL 算过期
        val expired = CapState(held = mapOf(K to now - CapState.SNOOZE_TTL_MS)).reduce(CapEvent.Prune(now))
        assertTrue(expired.held.isEmpty())
    }

    // ---- Reconcile（重启 / 重连对账） ----

    @Test fun reconcile_keeps_only_still_held_and_drops_unknown() {
        val now = 10_000L
        val s = CapState(
            held = mapOf(K to 1_000L, K2 to 2_000L),
            released = mapOf("other" to 3_000L)
        ).reduce(CapEvent.Reconcile(setOf(K), now))
        assertTrue(s.isHeld(K))
        assertFalse(s.isHeld(K2))
        assertTrue(s.isReleased("other"))     // 不在 stillHeld 里、TTL 内：保留
    }

    @Test fun reconcile_drops_released_that_are_still_held_per_history() {
        val s = CapState(released = mapOf(K to 3_000L))
            .reduce(CapEvent.Reconcile(setOf(K), 10_000L))
        assertFalse(s.isReleased(K))
    }

    @Test fun reconcile_is_idempotent() {
        val now = 10_000L
        val once = CapState(held = mapOf(K to 1_000L))
            .reduce(CapEvent.Reconcile(setOf(K), now))
        val twice = once.reduce(CapEvent.Reconcile(setOf(K), now))
        assertEquals(once, twice)
    }

    @Test fun reconcile_drops_expired_held_even_if_in_history() {
        val now = 100 * 3600_000L
        val s = CapState(held = mapOf(K to 1L))
            .reduce(CapEvent.Reconcile(setOf(K), now))
        assertFalse(s.isHeld(K))
    }

    @Test fun reconcile_with_empty_history_clears_held() {
        val s = CapState(held = mapOf(K to 5_000L)).reduce(CapEvent.Reconcile(emptySet(), 10_000L))
        assertTrue(s.held.isEmpty())
    }

    // ---- 持久化编解码（CapStore.encode / decode） ----

    @Test fun codec_round_trip_with_pipe_and_unicode_keys() {
        val m = mapOf(
            "0|com.tencent.mm|10266|群聊😀|10266" to 1_799_000_000_000L,
            "128|com.example.app|7|tag with space|10001" to 0L
        )
        assertEquals(m, CapStore.decode(CapStore.encode(m)))
    }

    @Test fun codec_empty_and_null() {
        assertTrue(CapStore.decode(null).isEmpty())
        assertTrue(CapStore.decode(emptySet()).isEmpty())
        assertTrue(CapStore.encode(emptyMap()).isEmpty())
    }

    @Test fun codec_skips_malformed_entries() {
        val set = setOf(
            "{\"k\":\"ok|key\",\"t\":1799000000000}",   // 正常
            "not json at all",                            // 不是 JSON
            "{\"t\":1}",                                 // 缺 key
            "{\"k\":\"\",\"t\":1}",                     // key 为空
            "[1,2,3]"                                     // 不是对象
        )
        assertEquals(mapOf("ok|key" to 1_799_000_000_000L), CapStore.decode(set))
    }

    @Test fun codec_entry_is_json_object_so_control_chars_survive() {
        // SharedPreferences 的 XML 里不能放 \u0001 这类控制字符（否则解析失败整份状态变空），
        // 所以每条用 JSON 对象存；key 里的特殊字符由 JSON 自己转义
        val key = "0|com.x|1|a\u0001b\"c\\d|10001"
        val enc = CapStore.encode(mapOf(key to 42L)).single()
        assertFalse(enc.contains('\u0001'))
        assertEquals(mapOf(key to 42L), CapStore.decode(setOf(enc)))
    }

    @Test fun codec_round_trip_simulates_process_restart() {
        // 模拟：进程 1 hold(K) → 存盘；进程 2 读盘 → isHeld(K) 还是 true
        val saved = CapStore.encode(CapState().reduce(CapEvent.Hold(K, 1_000L)).held)
        val restored = CapState(held = CapStore.decode(saved))
        assertTrue(restored.isHeld(K))
        assertEquals(1_000L, restored.held[K])
    }
}
