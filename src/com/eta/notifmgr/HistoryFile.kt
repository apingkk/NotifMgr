package com.eta.notifmgr

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * history.json 的文件层（纯文件操作，不碰 Context / 线程 / SharedPreferences）：
 * - [writeAtomic]：先写 `.tmp` 再原子替换，写一半崩溃不会留下半截 JSON；
 * - [readText]：读不到返回 null；
 * - [backupCorrupt]：读坏了留一份 `.bad` 供事后找回，别让下一次写盘把原文件覆盖成空历史。
 *
 * 抽出来的目的：History 里的这层原来一条单测都没有（只测了 HistoryCodec 的纯编解码），
 * 现在可以在 tmp 目录里直接跑 JVM 单测（见 HistoryFileTest）。
 */
object HistoryFile {

    /** 同目录 `xxx.tmp` 的临时文件名 */
    fun tmpOf(target: File): File = File(target.parentFile, target.name + ".tmp")

    /** 读文本；文件不存在 / 读失败返回 null */
    fun readText(file: File): String? = try {
        if (file.exists()) file.readText() else null
    } catch (_: Throwable) {
        null
    }

    /**
     * 原子写：先写 `.tmp`，再替换目标文件。返回是否成功。
     * 失败时删掉 `.tmp`（不乱留垃圾），由调用方（History.flush）决定重试。
     */
    fun writeAtomic(target: File, text: String): Boolean {
        val tmp = tmpOf(target)
        return try {
            tmp.writeText(text)
            replaceAtomically(tmp, target)
            true
        } catch (_: Throwable) {
            try { tmp.delete() } catch (_: Throwable) { }
            false
        }
    }

    /**
     * 读坏了（半截 JSON / 编码异常）时把原文件复制一份成 `.bad`。返回是否备份了。
     * 空文件不备份（没什么可找回的）。
     */
    fun backupCorrupt(file: File, bad: File): Boolean {
        return try {
            if (file.exists() && file.length() > 0L) {
                file.copyTo(bad, overwrite = true)
                true
            } else false
        } catch (_: Throwable) {
            false
        }
    }

    /** 同目录 tmp → 目标文件的原子替换（API 26+ 用 NIO；失败退回 renameTo） */
    private fun replaceAtomically(tmp: File, target: File) {
        try {
            Files.move(
                tmp.toPath(), target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
            return
        } catch (_: Throwable) { }
        // 个别文件系统不支持 ATOMIC_MOVE：退成「先删再改名」（窗口极小，且 tmp 已完整写好）
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) throw IOException("rename failed: ${target.path}")
        }
    }
}
