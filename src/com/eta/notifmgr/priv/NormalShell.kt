package com.eta.notifmgr.priv

import com.eta.notifmgr.Mode

/** 普通模式（只用通知使用权）：没有 shell 能力，明确失败并给出原因，不再返回“假装成功”的空串。 */
object NormalShell : PrivShell {
    override val mode = Mode.NORMAL

    override fun exec(cmd: String, timeoutMs: Long): ExecResult =
        ExecResult(-1, "", "当前是普通模式（仅通知使用权），这项操作需要 Root 或 Shizuku")

    override fun probe(): Boolean = true
}
