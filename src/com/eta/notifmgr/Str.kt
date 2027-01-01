package com.eta.notifmgr

import android.content.Context

/**
 * 全局文案解析：所有用户可见文字都来自 `res/values/strings.xml`（默认英文）和
 * `res/values-zh/strings.xml`（中文），跟随系统语言切换。
 *
 * 之所以做成全局单例而不是到处传 Context：不少文案在 `object`（Sh / Capture / SelfCheck …）
 * 或枚举构造里构建，那里拿不到 Activity；[init] 在 `NotifApp.onCreate` 里先调一次。
 *
 * 纯 JVM 单测里没有 Android 环境（[app] 为 null）时返回空串 —— 单测不依赖文案文字。
 */
object Str {
    @Volatile private var app: Context? = null

    fun init(c: Context) {
        app = c.applicationContext
    }

    fun s(id: Int, vararg args: Any?): String {
        val c = app ?: return ""
        return if (args.isEmpty()) c.getString(id) else c.getString(id, *args)
    }

    /**
     * 复数文案：`id` 是 `R.plurals.*`，`n` 决定 one / other。
     * `args` 按占位符顺序传：数量本身也要传（资源里写 `%1$d`），它在英文 one 形式下仍会输出数字。
     */
    fun q(id: Int, n: Int, vararg args: Any?): String {
        val c = app ?: return ""
        return if (args.isEmpty()) c.resources.getQuantityString(id, n)
        else c.resources.getQuantityString(id, n, *args)
    }
}
