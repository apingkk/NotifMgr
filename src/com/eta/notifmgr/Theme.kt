package com.eta.notifmgr

import android.content.Context
import android.content.res.Configuration
import android.os.Build

/** 内置配色：关闭「跟随系统配色」后可以选。seed 用来生成整套 M3 色板。 */
enum class ThemePreset(val id: String, val label: String, val seed: Int) {
    PURPLE("purple", "紫", 0xFF6750A4.toInt()),
    BLUE("blue", "蓝", 0xFF0061A4.toInt()),
    GREEN("green", "绿", 0xFF146C2E.toInt()),
    ORANGE("orange", "橙", 0xFF9A4600.toInt()),
    TEAL("teal", "青", 0xFF006A6A.toInt()),
    PINK("pink", "粉", 0xFF984061.toInt());

    companion object {
        fun byId(id: String?): ThemePreset = values().firstOrNull { it.id == id } ?: PURPLE
    }
}

/**
 * 主题偏好，存在 cfg prefs：
 * - theme_follow_system（Boolean，默认 true）：跟随系统动态色（Android 12+）；关掉后使用「固定配色」
 * - theme_preset（String，默认 purple）：固定配色的 id
 *
 * 所有页面都通过 M3.of(ctx) 拿色板，所以改完这里就会全应用生效。
 */
object Theme {
    private const val FILE = "cfg"
    private const val KEY_FOLLOW = "theme_follow_system"
    private const val KEY_PRESET = "theme_preset"

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun followSystem(c: Context): Boolean = sp(c).getBoolean(KEY_FOLLOW, true)

    fun preset(c: Context): ThemePreset =
        ThemePreset.byId(sp(c).getString(KEY_PRESET, ThemePreset.PURPLE.id))

    fun setFollowSystem(c: Context, follow: Boolean) =
        sp(c).edit().putBoolean(KEY_FOLLOW, follow).apply()

    fun setPreset(c: Context, p: ThemePreset) =
        sp(c).edit().putString(KEY_PRESET, p.id).apply()

    /** 当前主题指纹：Activity 在 onResume 里比对，变了就 recreate() 让整页换色 */
    fun key(c: Context): String {
        val dark = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val dyn = followSystem(c) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        return (if (dyn) "dyn" else preset(c).id) + (if (dark) "|d" else "|l")
    }
}
