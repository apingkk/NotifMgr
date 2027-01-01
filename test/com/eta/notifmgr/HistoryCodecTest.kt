package com.eta.notifmgr

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HistoryCodecTest {

    private fun g(
        pkg: String = "com.tencent.mm",
        ch: String? = "msg",
        title: String = "微信",
        entries: List<HistEntry> = listOf(HistEntry("你好", 1_000L, 3)),
        nkey: String = "1|tag",
        delTs: Long = 0L,
        fkey: String = "",
        relTs: Long = 0L,
        ongoing: Boolean = false,
        userId: Int = 0
    ) = HistGroup(pkg, ch, title, entries, nkey, delTs, fkey, relTs, ongoing, userId)

    // ---- clean ----

    @Test fun clean_merges_same_text_within_60s() {
        val out = HistoryCodec.clean(listOf(
            HistEntry("生成中", 10_000L, 2),
            HistEntry("生成中", 40_000L, 4),   // 30s 后同文本 → 合并，取较新的 ts / imp
            HistEntry("完成了", 50_000L, 3)
        ))
        assertEquals(listOf(
            HistEntry("完成了", 50_000L, 3),
            // 合并后取较新的 ts；imp 取两者较大值（0 是没拿到 RankingMap 的兜底值，不能盖掉真实值）
            HistEntry("生成中", 40_000L, 4)
        ), out)
    }

    @Test fun clean_zero_imp_does_not_override_real_imp() {
        // 首次 post 时 RankingMap 还没有这条（impOf 返回 0），ranking 更新后才拿到 3：
        // 无论 0 出现在新还是旧的那条，合并后都应该是 3
        val zeroOlder = HistoryCodec.clean(listOf(
            HistEntry("提示", 40_000L, 3),
            HistEntry("提示", 10_000L, 0)
        ))
        assertEquals(3, zeroOlder.single().imp)
        assertEquals(40_000L, zeroOlder.single().ts)

        val zeroNewer = HistoryCodec.clean(listOf(
            HistEntry("提示", 40_000L, 0),
            HistEntry("提示", 10_000L, 3)
        ))
        assertEquals(3, zeroNewer.single().imp)
        assertEquals(40_000L, zeroNewer.single().ts)
    }

    @Test fun clean_keeps_same_text_far_apart() {
        val out = HistoryCodec.clean(listOf(
            HistEntry("已完成", 0L, 3),
            HistEntry("已完成", 3600_000L, 3)   // 1 小时后，不能合并
        ))
        assertEquals(2, out.size)
    }

    @Test fun clean_sorts_desc_and_truncates() {
        val entries = (1..History.MAX_ENTRIES + 5).map { HistEntry("第${it}条", it * 100_000L, 3) }
        val out = HistoryCodec.clean(entries)
        assertEquals(History.MAX_ENTRIES, out.size)
        assertEquals((History.MAX_ENTRIES + 5).toLong(), out.first().ts / 100_000L)   // 最新的在前
        assertTrue(out.zipWithNext().all { (a, b) -> a.ts >= b.ts })
    }

    // ---- encode / decode 往返 ----

    @Test fun encode_decode_round_trip() {
        val src = listOf(
            g(fkey = "0|com.tencent.mm|1|tag|10001", relTs = 5_000L, userId = 0),
            g(pkg = "com.example.clone", ch = null, title = "分身", nkey = "2|", ongoing = true, userId = 128)
        )
        val d = HistoryCodec.decode(HistoryCodec.encode(src), "com.eta.notifmgr")
        assertFalse(d.repaired)
        assertEquals(src, d.groups)
    }

    @Test fun decode_of_empty_envelope_is_empty() {
        val d = HistoryCodec.decode("{\"v\":1,\"data\":[]}", "com.eta.notifmgr")
        assertTrue(d.groups.isEmpty())
        assertFalse(d.repaired)
    }

    // ---- 文件格式版本（schema） ----

    @Test fun encode_writes_schema_envelope() {
        val out = HistoryCodec.encode(listOf(g()))
        // org.json 的 JSONObject 不保证键顺序，所以按字段取，不按前缀匹配
        val root = JSONObject(out)
        assertEquals(HistoryCodec.SCHEMA, root.getInt("v"))
        assertEquals(1, root.getJSONArray("data").length())
        // 数组里的字段名没变（旧版解码器也能读 data 里那份）
        assertEquals("1|tag", root.getJSONArray("data").getJSONObject(0).getString("nkey"))
    }

    @Test fun legacy_top_level_array_is_read_and_marked_repaired() {
        // v0 旧文件：顶层直接是数组；读出来要标 repaired（让 History 顺手写回新格式）
        val one = JSONObject().apply {
            put("pkg", "com.a"); put("channel", "ch"); put("title", "T"); put("nkey", "1|tag")
            put("entries", JSONArray().put(JSONObject().apply { put("text", "x"); put("ts", 100L); put("imp", 3) }))
        }
        val legacy = JSONArray().put(one).toString()
        val d = HistoryCodec.decode(legacy, "com.eta.notifmgr")
        assertTrue(d.repaired)
        assertEquals(1, d.groups.size)
        assertEquals("com.a", d.groups[0].pkg)
    }

    @Test fun legacy_empty_array_is_marked_repaired() {
        val d = HistoryCodec.decode("[]", "com.eta.notifmgr")
        assertTrue(d.groups.isEmpty())
        assertTrue(d.repaired)   // v0 空文件也要写回成 {v,data}
    }

    @Test fun older_schema_version_is_marked_repaired() {
        val enc = HistoryCodec.encode(listOf(g())).replace("\"v\":${HistoryCodec.SCHEMA}", "\"v\":0")
        val d = HistoryCodec.decode(enc, "com.eta.notifmgr")
        assertEquals(1, d.groups.size)
        assertTrue(d.repaired)
    }

    @Test fun envelope_without_data_is_empty() {
        val d = HistoryCodec.decode("{\"v\":1}", "com.eta.notifmgr")
        assertTrue(d.groups.isEmpty())
        assertFalse(d.repaired)
    }

    @Test fun decode_of_garbage_throws() {
        try {
            HistoryCodec.decode("{not json", "com.eta.notifmgr")
            fail("应当抛异常，由 History.load 负责备份 .bad 并兜底")
        } catch (_: Throwable) { }
    }

    // ---- 旧数据兼容修复 ----

    @Test fun flat_legacy_format_is_grouped() {
        val json = JSONArray().put(JSONObject().apply {
            put("pkg", "com.a"); put("channel", "ch"); put("title", "T"); put("text", "x"); put("ts", 100L); put("imp", 3)
        }).toString()
        val d = HistoryCodec.decode(json, "com.eta.notifmgr")
        assertTrue(d.repaired)
        assertEquals(1, d.groups.size)
        assertEquals("com.a", d.groups[0].pkg)
        assertEquals(listOf(HistEntry("x", 100L, 3)), d.groups[0].entries)
    }

    @Test fun legacy_group_without_nkey_merges_into_new_group() {
        val groups = listOf(
            g(nkey = "", entries = listOf(HistEntry("旧", 10_000L, 3))),
            g(nkey = "1|tag", entries = listOf(HistEntry("新", 20_000L, 3)))
        )
        val d = HistoryCodec.decode(HistoryCodec.encode(groups), "com.eta.notifmgr")
        assertTrue(d.repaired)
        assertEquals(1, d.groups.size)
        assertEquals("1|tag", d.groups[0].nkey)
        assertEquals(listOf("新", "旧"), d.groups[0].entries.map { it.text })
    }

    @Test fun two_groups_both_with_nkey_stay_separate() {
        val groups = listOf(
            g(nkey = "1|a", entries = listOf(HistEntry("a", 10_000L, 3))),
            g(nkey = "2|b", entries = listOf(HistEntry("b", 20_000L, 3)))
        )
        val d = HistoryCodec.decode(HistoryCodec.encode(groups), "com.eta.notifmgr")
        assertFalse(d.repaired)
        assertEquals(2, d.groups.size)
    }

    @Test fun duplicate_recorded_after_release_is_dropped() {
        // 释放回通知栏时被系统再回调一次：新条目的 ts ≈ relTs 且文本同上一条
        // （两条间隔 75s，测试里别让 clean() 先把它们并掉，否则测不到这段修复）
        val groups = listOf(
            g(relTs = 100_000L, entries = listOf(
                HistEntry("同一条", 101_000L, 3),
                HistEntry("同一条", 26_000L, 3)
            ))
        )
        val d = HistoryCodec.decode(HistoryCodec.encode(groups), "com.eta.notifmgr")
        assertTrue(d.repaired)
        assertEquals(listOf(HistEntry("同一条", 26_000L, 3)), d.groups[0].entries)
    }

    @Test fun own_package_is_removed() {
        val groups = listOf(
            g(pkg = "com.eta.notifmgr", nkey = "9|agg"),
            g(pkg = "com.tencent.mm")
        )
        val d = HistoryCodec.decode(HistoryCodec.encode(groups), "com.eta.notifmgr")
        assertTrue(d.repaired)
        assertEquals(listOf("com.tencent.mm"), d.groups.map { it.pkg })
    }

    @Test fun ongoing_groups_merge_by_pkg_channel_user() {
        // v2.1.0 前常驻通知按槽位分组：同一渠道换标题就多一组 → 合并成最近的一条
        val groups = listOf(
            g(title = "歌1", nkey = "1|", ongoing = true, entries = listOf(HistEntry("歌1", 10_000L, 2))),
            g(title = "歌2", nkey = "2|", ongoing = true, entries = listOf(HistEntry("歌2", 30_000L, 2))),
            g(title = "分身歌", nkey = "3|", ongoing = true, userId = 128, entries = listOf(HistEntry("分身歌", 20_000L, 2)))
        )
        val d = HistoryCodec.decode(HistoryCodec.encode(groups), "com.eta.notifmgr")
        assertTrue(d.repaired)
        assertEquals(2, d.groups.size)
        assertEquals("歌2", d.groups[0].title)
        assertEquals(1, d.groups[0].entries.size)
        assertEquals(128, d.groups[1].userId)
    }

    @Test fun ongoing_merge_keeps_trash_separate_and_sorts_by_latest() {
        val groups = listOf(
            g(title = "活着", nkey = "1|", ongoing = true, entries = listOf(HistEntry("活着", 10_000L, 2))),
            g(title = "已删", nkey = "2|", ongoing = true, delTs = 5_000L, entries = listOf(HistEntry("已删", 20_000L, 2))),
            g(title = "普通", nkey = "3|", entries = listOf(HistEntry("普通", 30_000L, 3)))
        )
        val d = HistoryCodec.decode(HistoryCodec.encode(groups), "com.eta.notifmgr")
        assertEquals(3, d.groups.size)
        assertEquals(listOf("普通", "已删", "活着"), d.groups.map { it.title })
    }

    @Test fun groups_are_sorted_and_truncated() {
        val groups = (1..History.MAX_GROUPS + 3).map {
            g(title = "t$it", nkey = "$it|", entries = listOf(HistEntry("t$it", it * 1000L, 3)))
        }
        val d = HistoryCodec.decode(HistoryCodec.encode(groups), "com.eta.notifmgr")
        assertEquals(History.MAX_GROUPS, d.groups.size)
        assertEquals("t${History.MAX_GROUPS + 3}", d.groups.first().title)
    }
}
