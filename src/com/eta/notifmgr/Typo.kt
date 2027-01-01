package com.eta.notifmgr

/**
 * 字号 / 间距 token（设计稿口径：9 档字号 + 4/8/12/16/24 间距）。
 * 页面里不再直接写 `text(x, c, 13.5f)` 这种裸字号：字号只在这里定义一次。
 *
 * 收敛说明（2026-01-01，收敛清单 D）：原来散在 14 个文件里的 17 个字号（10 / 10.5 / 11 / 11.5 / 12 /
 * 12.5 / 13 / 13.5 / 14 / 14.5 / 15 / 15.5 / 16 / 16.5 / 20 / 22 / 26）按语义归到 10 个 token，
 * 相邻两档合并后单处最多变 0.5sp（11.5 / 10.5 → micro 11、12.5 → label 12、13.5 → caption 13、
 * 14.5 → bodySmall 14、15.5 → body 15），观感无差别。
 */
object Typo {
    /** 一级页大标题、关于页应用名（26sp） */
    const val display = 26f

    /** 顶栏返回箭头「←」等大符号（22sp） */
    const val symbol = 22f

    /** 子页面标题 / 对话框标题 / 检查结果主文案（20sp） */
    const val title = 20f

    /** 卡片主标题：应用名（16.5sp） */
    const val heading = 16.5f

    /** 对话框选项行 / 展开折叠的箭头（16sp） */
    const val bodyLarge = 16f

    /** 正文：通知标题、输入框（15sp） */
    const val body = 15f

    /** 次级正文：说明文案、分组小标题（14sp） */
    const val bodySmall = 14f

    /** 说明文字：消息文本、时间行（13sp） */
    const val caption = 13f

    /** 标签 / 小标题（12sp） */
    const val label = 12f

    /** 徽章 / 菜单分组小标题 / 脚注（11sp） */
    const val micro = 11f
}

/**
 * 间距 token：`setPadding` / margin 只从这 5 档里取（4 / 8 / 12 / 16 / 24）。
 * 历史代码里 2 / 6 / 10 / 14 / 18 / 20 / 22 这些中间值先留着（改成 token 会动到几十处布局，
 * 收益不抵回归风险）；新写或改到的 padding 用 Space.xxx。
 */
object Space {
    const val xs = 4
    const val sm = 8
    const val md = 12
    const val lg = 16
    const val xl = 24
}
