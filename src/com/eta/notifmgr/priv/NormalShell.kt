package com.eta.notifmgr.priv

import com.eta.notifmgr.Mode
import com.eta.notifmgr.R
import com.eta.notifmgr.Str

/** 普通模式（只用通知使用权）：没有 shell 能力，明确失败并给出原因，不再返回“假装成功”的空串。 */
object NormalShell : PrivShell {
    override val mode = Mode.NORMAL

    override fun exec(cmd: String, timeoutMs: Long): ExecResult =
        ExecResult(-1, "", Str.s(R.string.shellnormal_001))

    override fun probe(): Boolean = true
}
