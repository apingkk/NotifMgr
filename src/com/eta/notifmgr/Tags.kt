package com.eta.notifmgr

/**
 * 非主题语义色（类型标签 / 警告文案）。
 * 不随主题色（primary/secondary…）变化，也不该在页面里散写 0xFF…：
 * 所有「语义色」只在这个对象里定义一次，页面用 Tags.XXX。
 *
 * 每个色只定义基色 base；tag() 的前景色 / 淡底 / 描边由 [fg] / [bg] 按深浅统一派生，
 * 单测（ContrastTest）就对这一对值做对比度断言。
 */
object Tags {
    /** 通知类型：横幅 / 默认 */
    const val GREEN = 0xFF2E7D32.toInt()

    /** 通知类型：响铃 / 延时中 / 已放行 / 进程可见 */
    const val BLUE = 0xFF1565C0.toInt()

    /** 通知类型：静默 / 服务 / 渠道 */
    const val PURPLE = 0xFF6750A4.toInt()

    /** 中性：渠道 / 系统 / 已隐藏 / 常驻 */
    const val GRAY = 0xFF6E6E6E.toInt()

    /** 警告 / 延时中 / 自检 WARN */
    const val AMBER = 0xFFB26A00.toInt()

    /** 浅色下 tag 字色压向的墨色（≈ onSurface，M3 baseline 的 #1D1B20） */
    const val INK = 0xFF1D1B20.toInt()

    /** 语义色全集，单测遍历用 */
    val ALL: List<Int> = listOf(GREEN, BLUE, PURPLE, GRAY, AMBER)

    /** tag 前景：深色往白提亮 55%，浅色往墨色压 28% */
    fun fg(base: Int, dark: Boolean): Int =
        if (dark) blend(base, 0xFFFFFFFF.toInt(), 0.55f) else blend(base, INK, 0.28f)

    /** tag 淡底：深色 14%、浅色 7% 同色叠在 surface 上 */
    fun bg(base: Int, dark: Boolean): Int = tint(base, if (dark) 0.14f else 0.07f)

    /** 淡底盖在 surface 上之后的实际颜色（对比度按合成后算，不按半透明原值） */
    fun bgOn(surface: Int, base: Int, dark: Boolean): Int =
        blend(surface, base, if (dark) 0.14f else 0.07f)
}
