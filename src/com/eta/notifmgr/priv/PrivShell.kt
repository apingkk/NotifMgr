package com.eta.notifmgr.priv

import com.eta.notifmgr.Mode

/**
 * 一次特权 shell 调用的结果：成功与否看 code / ok，失败原因跟着结果走（不再有全局 lastErr）。
 * 注意：ok 只代表退出码为 0。有些命令的最后一条是 grep，没命中也照样有可用输出（实测
 * `dumpsys ... | grep` 会 su exit=2），这类调用点按「out 是否为空」判断成败，退出码只用于报错文案。
 */
data class ExecResult(val code: Int, val out: String, val err: String) {
    val ok: Boolean get() = code == 0
    /** 给界面 / 日志用：成功返回空串 */
    fun errOrEmpty(): String = if (ok) "" else err
}

/**
 * 一种特权通道（普通 / Shizuku / Root）。每个实现自己决定怎么跑、怎么失败、怎么判断可用。
 * 调用方只拿 ExecResult，不看模式做分支。
 */
interface PrivShell {
    val mode: Mode

    /** 执行一条 shell 命令；超时 / 被拒绝 / 未授权都体现在 ExecResult 里 */
    fun exec(cmd: String, timeoutMs: Long = 8000): ExecResult

    /** 通道当前是否可用（设置页 / 自检显示用），可能做一次轻量探测 */
    fun probe(): Boolean
}
