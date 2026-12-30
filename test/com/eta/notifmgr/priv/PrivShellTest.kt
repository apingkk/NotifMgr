package com.eta.notifmgr.priv

import com.eta.notifmgr.Mode
import com.eta.notifmgr.priv.NormalShell
import com.eta.notifmgr.priv.Privilege
import com.eta.notifmgr.priv.RootShell
import com.eta.notifmgr.priv.ShizukuShell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivShellTest {

    @Test fun factory_maps_modes() {
        assertTrue(Privilege.forMode(Mode.ROOT) === RootShell)
        assertTrue(Privilege.forMode(Mode.SHIZUKU) === ShizukuShell)
        assertTrue(Privilege.forMode(Mode.NORMAL) === NormalShell)
        // 还没选过权限方式时按普通模式处理
        assertTrue(Privilege.forMode(null) === NormalShell)
    }

    @Test fun normal_mode_fails_explicitly() {
        val r = NormalShell.exec("id -u")
        assertFalse(r.ok)
        assertEquals(-1, r.code)
        assertEquals("", r.out)
        assertTrue(r.err.contains("Root 或 Shizuku"))
        assertTrue(r.errOrEmpty().isNotEmpty())
        // 普通模式本身是“可用”的（只是没有 shell 能力）
        assertTrue(NormalShell.probe())
    }

    @Test fun ok_result_has_empty_err() {
        val r = com.eta.notifmgr.priv.ExecResult(0, "out", "")
        assertTrue(r.ok)
        assertEquals("", r.errOrEmpty())
    }

    @Test fun failure_result_keeps_err() {
        val r = com.eta.notifmgr.priv.ExecResult(1, "", "su exit=1 boom")
        assertFalse(r.ok)
        assertEquals("su exit=1 boom", r.errOrEmpty())
    }
}
