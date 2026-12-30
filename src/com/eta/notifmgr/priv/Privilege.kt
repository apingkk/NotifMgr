package com.eta.notifmgr.priv

import android.content.Context
import com.eta.notifmgr.Mode
import com.eta.notifmgr.Sh

/** 工厂：按当前选定的权限方式返回对应的 PrivShell 实现（null 也回到普通模式）。 */
object Privilege {
    fun forMode(m: Mode?): PrivShell = when (m) {
        Mode.ROOT -> RootShell
        Mode.SHIZUKU -> ShizukuShell
        else -> NormalShell
    }

    fun of(c: Context): PrivShell = forMode(Sh.mode(c))
}
