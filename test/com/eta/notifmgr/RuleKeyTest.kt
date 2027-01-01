package com.eta.notifmgr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RuleKeyTest {

    // ---- split：主空间 / 分身 / 旧格式 ----

    @Test fun old_key_without_user_is_main_user() {
        val r = RuleKey.split("com.tencent.mm|reminder_channel_id")
        assertEquals(Triple("com.tencent.mm", "reminder_channel_id", 0), r)
    }

    @Test fun key_with_u128_is_clone_user() {
        val r = RuleKey.split("com.tencent.mm|reminder_channel_id|u128")
        assertEquals(Triple("com.tencent.mm", "reminder_channel_id", 128), r)
    }

    @Test fun channel_id_may_contain_pipe() {
        assertEquals(Triple("com.example", "a|b", 0), RuleKey.split("com.example|a|b"))
        assertEquals(Triple("com.example", "a|b", 128), RuleKey.split("com.example|a|b|u128"))
        // 最后一段看起来像 uN 才剥；中间段像 uN 不剥
        assertEquals(Triple("com.example", "a|u128|b", 0), RuleKey.split("com.example|a|u128|b"))
    }

    // ---- split：非法 / 边界 ----

    @Test fun malformed_keys_return_null() {
        assertNull(RuleKey.split("com.example"))          // 缺字段
        assertNull(RuleKey.split("|reminder"))            // 空包名
        assertNull(RuleKey.split("com.example|"))         // 空渠道
        assertNull(RuleKey.split(""))
    }

    @Test fun bad_user_suffix_is_part_of_channel() {
        // u、u0、u12x、溢出、超过 MAX_USER_ID 都不算用户号后缀
        assertEquals(Triple("p", "ch|u", 0), RuleKey.split("p|ch|u"))
        assertEquals(Triple("p", "ch|u0", 0), RuleKey.split("p|ch|u0"))
        assertEquals(Triple("p", "ch|u12x", 0), RuleKey.split("p|ch|u12x"))
        assertEquals(Triple("p", "ch|u9999999999", 0), RuleKey.split("p|ch|u9999999999"))
        assertEquals(Triple("p", "ch|u" + (RuleKey.MAX_USER_ID + 1), 0),
            RuleKey.split("p|ch|u" + (RuleKey.MAX_USER_ID + 1)))
        // 大写 U 不认
        assertEquals(Triple("p", "ch|U128", 0), RuleKey.split("p|ch|U128"))
    }

    @Test fun max_user_id_is_accepted() {
        assertEquals(Triple("p", "ch", RuleKey.MAX_USER_ID),
            RuleKey.split("p|ch|u" + RuleKey.MAX_USER_ID))
    }

    // ---- of：往返 + 非法 userId 归一化 ----

    @Test fun of_round_trip() {
        assertEquals("com.tencent.mm|reminder_channel_id",
            RuleKey.of("com.tencent.mm", "reminder_channel_id", 0))
        assertEquals("com.tencent.mm|reminder_channel_id|u128",
            RuleKey.of("com.tencent.mm", "reminder_channel_id", 128))
        assertEquals(Triple("com.tencent.mm", "reminder_channel_id", 0),
            RuleKey.split(RuleKey.of("com.tencent.mm", "reminder_channel_id")))
        assertEquals(Triple("com.tencent.mm", "reminder_channel_id", 128),
            RuleKey.split(RuleKey.of("com.tencent.mm", "reminder_channel_id", 128)))
        // 渠道含 | 也能往返
        assertEquals(Triple("p", "a|b", 128), RuleKey.split(RuleKey.of("p", "a|b", 128)))
    }

    @Test fun invalid_user_id_falls_back_to_main() {
        assertEquals("p|ch", RuleKey.of("p", "ch", -1))
        assertEquals("p|ch", RuleKey.of("p", "ch", 0))
        assertEquals("p|ch", RuleKey.of("p", "ch", RuleKey.MAX_USER_ID + 1))
        assertEquals("p|ch", RuleKey.of("p", "ch", Int.MAX_VALUE))
    }

    // ---- countByUser：应用卡片「屏蔽 N / 延时 N」的分组 ----

    @Test fun count_by_pkg_and_user() {
        val m = RuleKey.countByUser(listOf(
            "com.tencent.mm|ch1",
            "com.tencent.mm|ch2",
            "com.tencent.mm|ch1|u128",
            "com.tencent.mm|ch1|u128",
            "com.tencent.mm|ch1|u128",
            "com.example|a|b|u128",
            "broken",              // 缺字段 → 忽略
        ))
        assertEquals(2, m["com.tencent.mm|0"])
        assertEquals(3, m["com.tencent.mm|128"])
        assertEquals(1, m["com.example|128"])
        assertEquals(3, m.size)
    }
}
