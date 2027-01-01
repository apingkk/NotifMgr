package com.eta.notifmgr

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * HistoryFile 单测：history.json 的文件层（原子写 / 读坏备份 / 读不到）。
 * 用临时目录跑，不需要 Context（这层原来一条测试都没有）。
 */
class HistoryFileTest {

    private lateinit var dir: File

    @Before fun setUp() {
        dir = Files.createTempDirectory("notifmgr-test").toFile()
    }

    @After fun tearDown() {
        dir.deleteRecursively()
    }

    private val target get() = File(dir, "history.json")
    private val tmp get() = File(dir, "history.json.tmp")

    @Test fun write_creates_file_and_leaves_no_tmp() {
        assertTrue(HistoryFile.writeAtomic(target, """{"v":1,"data":[]}"""))
        assertEquals("""{"v":1,"data":[]}""", target.readText())
        assertFalse(tmp.exists())
    }

    @Test fun write_replaces_existing_content() {
        target.writeText("old")
        assertTrue(HistoryFile.writeAtomic(target, "new"))
        assertEquals("new", target.readText())
        assertFalse(tmp.exists())
    }

    @Test fun write_over_unicode_and_large_text() {
        val text = (1..2000).joinToString("\n") { "第${it}条 · 通知内容 › 测试" }
        assertTrue(HistoryFile.writeAtomic(target, text))
        assertEquals(text, target.readText())
    }

    @Test fun write_fails_when_dir_missing() {
        val bad = File(dir, "nope/history.json")
        assertFalse(HistoryFile.writeAtomic(bad, "x"))
        assertFalse(bad.exists())
    }

    @Test fun read_missing_returns_null() {
        assertNull(HistoryFile.readText(target))
    }

    @Test fun read_returns_text() {
        target.writeText("hello")
        assertEquals("hello", HistoryFile.readText(target))
    }

    @Test fun backup_copies_non_empty_file() {
        target.writeText("half-json{")
        val bad = File(dir, "history.json.bad")
        assertTrue(HistoryFile.backupCorrupt(target, bad))
        assertEquals("half-json{", bad.readText())
        // 原文件不动（还能再读一次 / 之后再覆盖写）
        assertTrue(target.exists())
    }

    @Test fun backup_skips_missing_or_empty_file() {
        val bad = File(dir, "history.bad")
        assertFalse(HistoryFile.backupCorrupt(target, bad))
        assertFalse(bad.exists())

        target.writeText("")
        assertFalse(HistoryFile.backupCorrupt(target, bad))
        assertFalse(bad.exists())
    }

    @Test fun tmp_name_is_sibling_with_suffix() {
        assertEquals("history.json.tmp", HistoryFile.tmpOf(target).name)
        assertEquals(dir.absolutePath, HistoryFile.tmpOf(target).parent)
    }

    @Test fun write_then_read_roundtrip_with_codec() {
        val groups = listOf(
            HistGroup("com.tencent.mm", "msg", "微信", listOf(HistEntry("你好", 1_000L, 3)), "1|tag")
        )
        assertTrue(HistoryFile.writeAtomic(target, HistoryCodec.encode(groups)))
        val d = HistoryCodec.decode(HistoryFile.readText(target)!!, "com.eta.notifmgr")
        assertFalse(d.repaired)
        assertEquals(groups, d.groups)
    }
}
