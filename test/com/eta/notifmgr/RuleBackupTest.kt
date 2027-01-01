package com.eta.notifmgr

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RuleBackupTest {

    private fun u(json: String): Int? = RuleBackup.userIdOf(JSONObject(json))

    @Test fun missing_or_null_userId_is_main_user() {
        assertEquals(0, u("""{"packageName":"p","channelId":"c"}"""))
        assertEquals(0, u("""{"userId":null}"""))
    }

    @Test fun valid_user_ids() {
        assertEquals(0, u("""{"userId":0}"""))
        assertEquals(128, u("""{"userId":128}"""))
        assertEquals(RuleKey.MAX_USER_ID, u("""{"userId":${RuleKey.MAX_USER_ID}}"""))
        assertEquals(128, u("""{"userId":"128"}"""))   // 字符串数字也接受
        assertEquals(128, u("""{"userId":128.0}"""))   // JSON 解析成 Double 的整数值
    }

    @Test fun invalid_user_ids_are_rejected_not_coerced() {
        assertNull(u("""{"userId":-1}"""))
        assertNull(u("""{"userId":${RuleKey.MAX_USER_ID + 1}}"""))
        assertNull(u("""{"userId":99999999999}"""))
        assertNull(u("""{"userId":"abc"}"""))
        assertNull(u("""{"userId":"u128"}"""))
        assertNull(u("""{"userId":true}"""))
        assertNull(u("""{"userId":1.5}"""))
        assertNull(u("""{"userId":[]}"""))
    }
}
