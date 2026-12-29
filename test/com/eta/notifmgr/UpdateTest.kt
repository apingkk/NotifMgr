package com.eta.notifmgr

import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateTest {
    @Test fun compare_basic() {
        assertEquals(0, Update.compare("1.3.0", "1.3.0"))
        assertEquals(0, Update.compare("v1.3.0", "1.3.0"))
        assertEquals(1, Update.compare("1.4.0", "1.3.0"))
        assertEquals(-1, Update.compare("1.2.9", "1.3.0"))
    }

    @Test fun compare_numeric_not_lexical() {
        // 字符串比较会把 "1.10.0" 判成小于 "1.9.0"
        assertEquals(1, Update.compare("1.10.0", "1.9.0"))
        // 缺省位补 0：1.3 和 1.3.0 视为同一版本
        assertEquals(0, Update.compare("1.3.0", "1.3"))
        assertEquals(0, Update.compare("1.3", "1.3.0"))
        assertEquals(1, Update.compare("1.3.1", "1.3"))
    }

    @Test fun compare_garbage_is_zero() {
        assertEquals(0, Update.compare("", ""))
        assertEquals(1, Update.compare("1.0.1", ""))
    }

    @Test fun cleanNotes_strips_markdown() {
        val md = """
            ## v1.2.2

            ### 修复
            - 修了一个 **输入法** 相关的 bug：`bottomInsetPadding()`
            - 第二行
            ---
            尾巴
        """.trimIndent()
        val out = Update.cleanNotes(md)
        assertEquals("v1.2.2", out.lines()[0])
        assert(out.contains("修了一个 输入法 相关的 bug：bottomInsetPadding()")) { out }
        assert(out.contains("· 第二行")) { out }
        assert(!out.contains("**")) { out }
        assert(!out.contains("`")) { out }
        assert(!out.contains("---")) { out }
        assert(out.endsWith("尾巴")) { out }
    }
}
