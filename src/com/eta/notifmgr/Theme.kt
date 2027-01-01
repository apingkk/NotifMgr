package com.eta.notifmgr

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.annotation.StringRes

/** 内置配色：关闭「跟随系统配色（Monet）」后可以选。seed 用来生成整套 M3 色板。 */
enum class ThemePreset(val id: String, @StringRes val labelRes: Int, val seed: Int) {
    PURPLE("purple", R.string.theme_001, 0xFF6750A4.toInt()),
    BLUE("blue", R.string.theme_002, 0xFF0061A4.toInt()),
    GREEN("green", R.string.theme_003, 0xFF146C2E.toInt()),
    ORANGE("orange", R.string.theme_004, 0xFF9A4600.toInt()),
    TEAL("teal", R.string.theme_005, 0xFF006A6A.toInt()),
    PINK("pink", R.string.theme_006, 0xFF984061.toInt());

    /** 按需取文案：进程存活期间换语言也能跟着变 */
    val label: String get() = Str.s(labelRes)

    companion object {
        fun byId(id: String?): ThemePreset = values().firstOrNull { it.id == id } ?: PURPLE
    }
}

/**
 * 主题偏好，都存在 cfg prefs：
 * - theme_mode（String，system / light / dark，默认 system）：深浅色
 * - theme_follow_system（Boolean，默认 true）：跟随系统配色（Monet，Android 12+）；关掉后使用「固定配色」
 * - theme_preset（String，默认 purple）：固定配色的 id
 * - theme_pure_black（Boolean，默认 false）：深色模式下用纯黑背景
 *
 * 所有页面都通过 M3.of(ctx) 拿色板，所以改完这里就会全应用生效。
 */
object Theme {
    const val MODE_SYSTEM = "system"
    const val MODE_LIGHT = "light"
    const val MODE_DARK = "dark"

    private const val FILE = "cfg"
    private const val KEY_MODE = "theme_mode"
    private const val KEY_FOLLOW = "theme_follow_system"
    private const val KEY_PRESET = "theme_preset"
    private const val KEY_BLACK = "theme_pure_black"

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun darkMode(c: Context): String = sp(c).getString(KEY_MODE, MODE_SYSTEM) ?: MODE_SYSTEM

    fun setDarkMode(c: Context, mode: String) = sp(c).edit().putString(KEY_MODE, mode).apply()

    /** 当前实际是不是深色：theme_mode 强制优先，否则跟系统 uiMode */
    fun dark(c: Context): Boolean = when (darkMode(c)) {
        MODE_LIGHT -> false
        MODE_DARK -> true
        else -> (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    fun followSystem(c: Context): Boolean = sp(c).getBoolean(KEY_FOLLOW, true)

    fun setFollowSystem(c: Context, follow: Boolean) =
        sp(c).edit().putBoolean(KEY_FOLLOW, follow).apply()

    fun preset(c: Context): ThemePreset =
        ThemePreset.byId(sp(c).getString(KEY_PRESET, ThemePreset.PURPLE.id))

    fun setPreset(c: Context, p: ThemePreset) =
        sp(c).edit().putString(KEY_PRESET, p.id).apply()

    fun pureBlack(c: Context): Boolean = sp(c).getBoolean(KEY_BLACK, false)

    fun setPureBlack(c: Context, on: Boolean) =
        sp(c).edit().putBoolean(KEY_BLACK, on).apply()

    /** 现在能不能真的用系统动态色：开着「跟随系统配色」且 Android 12+ */
    fun monetActive(c: Context): Boolean =
        followSystem(c) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    /** 当前主题指纹：Activity 在 onResume 里比对，变了就 recreate() 让整页换色 */
    fun key(c: Context): String {
        val dark = dark(c)
        val src = if (monetActive(c)) "dyn" else preset(c).id
        return "$src|${if (dark) "d" else "l"}|${if (dark && pureBlack(c)) "b" else "-"}"
    }

    /** 副标题里用的一句话摘要 */
    fun summary(c: Context): String {
        val src = when {
            monetActive(c) -> Str.s(R.string.theme_007)
            else -> Str.s(R.string.theme_008, preset(c).label)
        }
        val mode = when (darkMode(c)) {
            MODE_LIGHT -> Str.s(R.string.theme_009)
            MODE_DARK -> Str.s(R.string.theme_010)
            else -> Str.s(R.string.theme_011)
        }
        return "$src · $mode"
    }
}
