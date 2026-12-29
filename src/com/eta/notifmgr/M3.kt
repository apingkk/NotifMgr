package com.eta.notifmgr

import android.content.Context
import android.content.res.Configuration
import android.os.Build

/**
 * Material 3 色彩令牌（color roles）。
 * - Android 12+：从系统动态色（system_accent1..3 / system_neutral1..2）取色，
 *   用 CIELAB 亮度（= HCT tone）生成缺失的 tone（40/90/30/80…），色相/彩度保持；
 * - 其余情况：M3 官方 baseline 配色（light/dark 各一套）。
 * 参考 https://m3.material.io/styles/color/roles
 */
data class M3(
    val primary: Int, val onPrimary: Int,
    val primaryContainer: Int, val onPrimaryContainer: Int,
    val secondary: Int, val onSecondary: Int,
    val secondaryContainer: Int, val onSecondaryContainer: Int,
    val tertiary: Int, val onTertiary: Int,
    val tertiaryContainer: Int, val onTertiaryContainer: Int,
    val error: Int, val onError: Int,
    val errorContainer: Int, val onErrorContainer: Int,
    val background: Int, val onBackground: Int,
    val surface: Int, val onSurface: Int,
    val surfaceVariant: Int, val onSurfaceVariant: Int,
    val outline: Int, val outlineVariant: Int,
    val surfaceContainerLowest: Int, val surfaceContainerLow: Int,
    val surfaceContainer: Int, val surfaceContainerHigh: Int,
    val surfaceContainerHighest: Int,
    val isDark: Boolean, val dynamic: Boolean
) {
    companion object {
        fun of(ctx: Context): M3 {
            val dark = Theme.dark(ctx)
            var m = build(ctx, dark)
            // 深色 + 纯黑背景：surface 系列压到黑/深灰
            if (dark && Theme.pureBlack(ctx)) {
                m = m.copy(
                    background = BLACK, surface = BLACK,
                    surfaceContainerLowest = BLACK,
                    surfaceContainerLow = 0xFF0C0C0C.toInt(),
                    surfaceContainer = 0xFF121212.toInt(),
                    surfaceContainerHigh = 0xFF1A1A1A.toInt(),
                    surfaceContainerHighest = 0xFF242424.toInt()
                )
            }
            return m
        }

        /** 主题设置页的浅色/深色预览卡用：按指定深浅算色板（不吃 pureBlack） */
        fun preview(ctx: Context, dark: Boolean): M3 = build(ctx, dark)

        private fun build(ctx: Context, dark: Boolean): M3 {
            // 跟随系统配色（默认）且系统支持动态色 → 用系统动态色
            if (Theme.followSystem(ctx) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    return dynamic(ctx, dark)
                } catch (_: Throwable) { /* 回退固定配色 */ }
            }
            val p = Theme.preset(ctx)
            // 紫 = 官方 baseline，色值原样保留；其余用种子色生成整套 tone
            return if (p == ThemePreset.PURPLE) (if (dark) darkBase() else lightBase())
            else seeded(p.seed, dark)
        }

        private val BLACK = 0xFF000000.toInt()

        /**
         * 用种子色生成整套色板（CIELAB 近似 HCT 的 tone）：
         * - primary：直接用种子的色相/彩度
         * - secondary：彩度降到 34%
         * - tertiary：色相转 +60°、彩度 75%
         * - neutral / neutralVariant：彩度只留 4% / 10%（带一点主色倾向的中性灰）
         */
        private fun seeded(seed: Int, dark: Boolean): M3 {
            val lab = rgbToLab(seed)
            val a = lab[1]; val b = lab[2]
            val ch = Math.hypot(a, b)
            val h3 = Math.atan2(b, a) + Math.toRadians(60.0)
            fun p(t: Int) = labToArgb(t.toDouble(), a, b)
            fun s(t: Int) = labToArgb(t.toDouble(), a * 0.34, b * 0.34)
            fun tt(t: Int) = labToArgb(t.toDouble(), Math.cos(h3) * ch * 0.75, Math.sin(h3) * ch * 0.75)
            fun n(t: Int) = labToArgb(t.toDouble(), a * 0.04, b * 0.04)
            fun nv(t: Int) = labToArgb(t.toDouble(), a * 0.10, b * 0.10)

            val primary: Int; val onPrimary: Int; val primaryContainer: Int; val onPrimaryContainer: Int
            val secondary: Int; val onSecondary: Int; val secondaryContainer: Int; val onSecondaryContainer: Int
            val tertiary: Int; val onTertiary: Int; val tertiaryContainer: Int; val onTertiaryContainer: Int
            val surface: Int; val onSurface: Int; val surfaceVariant: Int; val onSurfaceVariant: Int
            val outline: Int; val outlineVariant: Int
            val lowest: Int; val low: Int; val container: Int; val high: Int; val highest: Int

            if (dark) {
                primary = p(80); onPrimary = p(20); primaryContainer = p(30); onPrimaryContainer = p(90)
                secondary = s(80); onSecondary = s(20); secondaryContainer = s(30); onSecondaryContainer = s(90)
                tertiary = tt(80); onTertiary = tt(20); tertiaryContainer = tt(30); onTertiaryContainer = tt(90)
                surface = n(6); onSurface = n(90)
                surfaceVariant = nv(30); onSurfaceVariant = nv(80)
                outline = nv(60); outlineVariant = nv(30)
                lowest = n(4); low = n(10); container = n(12); high = n(17); highest = n(22)
            } else {
                primary = p(40); onPrimary = p(100); primaryContainer = p(90); onPrimaryContainer = p(10)
                secondary = s(40); onSecondary = s(100); secondaryContainer = s(90); onSecondaryContainer = s(10)
                tertiary = tt(40); onTertiary = tt(100); tertiaryContainer = tt(90); onTertiaryContainer = tt(10)
                surface = n(98); onSurface = n(10)
                surfaceVariant = nv(90); onSurfaceVariant = nv(30)
                outline = nv(50); outlineVariant = nv(80)
                lowest = n(100); low = n(96); container = n(94); high = n(92); highest = n(90)
            }

            val base = if (dark) darkBase() else lightBase()
            return M3(
                primary = primary, onPrimary = onPrimary,
                primaryContainer = primaryContainer, onPrimaryContainer = onPrimaryContainer,
                secondary = secondary, onSecondary = onSecondary,
                secondaryContainer = secondaryContainer, onSecondaryContainer = onSecondaryContainer,
                tertiary = tertiary, onTertiary = onTertiary,
                tertiaryContainer = tertiaryContainer, onTertiaryContainer = onTertiaryContainer,
                error = base.error, onError = base.onError,
                errorContainer = base.errorContainer, onErrorContainer = base.onErrorContainer,
                background = surface, onBackground = onSurface,
                surface = surface, onSurface = onSurface,
                surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant,
                outline = outline, outlineVariant = outlineVariant,
                surfaceContainerLowest = lowest, surfaceContainerLow = low,
                surfaceContainer = container, surfaceContainerHigh = high,
                surfaceContainerHighest = highest,
                isDark = dark, dynamic = false
            )
        }

        private fun c(hex: Int): Int = 0xFF000000.toInt() or hex

        private fun lightBase(): M3 = M3(
            primary = c(0x6750A4), onPrimary = c(0xFFFFFF),
            primaryContainer = c(0xEADDFF), onPrimaryContainer = c(0x21005D),
            secondary = c(0x625B71), onSecondary = c(0xFFFFFF),
            secondaryContainer = c(0xE8DEF8), onSecondaryContainer = c(0x1D192B),
            tertiary = c(0x7D5260), onTertiary = c(0xFFFFFF),
            tertiaryContainer = c(0xFFD8E4), onTertiaryContainer = c(0x31111D),
            error = c(0xB3261E), onError = c(0xFFFFFF),
            errorContainer = c(0xF9DEDC), onErrorContainer = c(0x410E0B),
            background = c(0xFEF7FF), onBackground = c(0x1D1B20),
            surface = c(0xFEF7FF), onSurface = c(0x1D1B20),
            surfaceVariant = c(0xE7E0EC), onSurfaceVariant = c(0x49454F),
            outline = c(0x79747E), outlineVariant = c(0xCAC4D0),
            surfaceContainerLowest = c(0xFFFFFF), surfaceContainerLow = c(0xF7F2FA),
            surfaceContainer = c(0xF3EDF7), surfaceContainerHigh = c(0xECE6F0),
            surfaceContainerHighest = c(0xE6E0E9),
            isDark = false, dynamic = false
        )

        private fun darkBase(): M3 = M3(
            primary = c(0xD0BCFF), onPrimary = c(0x381E72),
            primaryContainer = c(0x4F378B), onPrimaryContainer = c(0xEADDFF),
            secondary = c(0xCCC2DC), onSecondary = c(0x332D41),
            secondaryContainer = c(0x4A4458), onSecondaryContainer = c(0xE8DEF8),
            tertiary = c(0xEFB8C8), onTertiary = c(0x492532),
            tertiaryContainer = c(0x633B48), onTertiaryContainer = c(0xFFD8E4),
            error = c(0xF2B8B5), onError = c(0x601410),
            errorContainer = c(0x8C1D18), onErrorContainer = c(0xF9DEDC),
            background = c(0x141218), onBackground = c(0xE6E0E9),
            surface = c(0x141218), onSurface = c(0xE6E0E9),
            surfaceVariant = c(0x49454F), onSurfaceVariant = c(0xCAC4D0),
            outline = c(0x938F99), outlineVariant = c(0x49454F),
            surfaceContainerLowest = c(0x0F0D13), surfaceContainerLow = c(0x1D1B20),
            surfaceContainer = c(0x211F26), surfaceContainerHigh = c(0x2B2930),
            surfaceContainerHighest = c(0x36343B),
            isDark = true, dynamic = false
        )

        private fun dynamic(ctx: Context, dark: Boolean): M3 {
            val r = ctx.resources
            fun g(id: Int): Int = r.getColor(id, null)
            val a1 = g(android.R.color.system_accent1_500)
            val a2 = g(android.R.color.system_accent2_500)
            val a3 = g(android.R.color.system_accent3_500)
            val n1 = g(android.R.color.system_neutral1_500)
            val n2 = g(android.R.color.system_neutral2_500)

            fun t(p: Int, tone: Int): Int = toneOf(p, tone)

            val primary: Int; val onPrimary: Int; val primaryContainer: Int; val onPrimaryContainer: Int
            val secondary: Int; val onSecondary: Int; val secondaryContainer: Int; val onSecondaryContainer: Int
            val tertiary: Int; val onTertiary: Int; val tertiaryContainer: Int; val onTertiaryContainer: Int
            val surface: Int; val onSurface: Int; val surfaceVariant: Int; val onSurfaceVariant: Int
            val outline: Int; val outlineVariant: Int
            val lowest: Int; val low: Int; val container: Int; val high: Int; val highest: Int

            if (dark) {
                primary = t(a1, 80); onPrimary = t(a1, 20); primaryContainer = t(a1, 30); onPrimaryContainer = t(a1, 90)
                secondary = t(a2, 80); onSecondary = t(a2, 20); secondaryContainer = t(a2, 30); onSecondaryContainer = t(a2, 90)
                tertiary = t(a3, 80); onTertiary = t(a3, 20); tertiaryContainer = t(a3, 30); onTertiaryContainer = t(a3, 90)
                surface = t(n1, 6); onSurface = t(n1, 90)
                surfaceVariant = t(n2, 30); onSurfaceVariant = t(n2, 80)
                outline = t(n2, 60); outlineVariant = t(n2, 30)
                lowest = t(n1, 4); low = t(n1, 10); container = t(n1, 12); high = t(n1, 17); highest = t(n1, 22)
            } else {
                primary = t(a1, 40); onPrimary = t(a1, 100); primaryContainer = t(a1, 90); onPrimaryContainer = t(a1, 10)
                secondary = t(a2, 40); onSecondary = t(a2, 100); secondaryContainer = t(a2, 90); onSecondaryContainer = t(a2, 10)
                tertiary = t(a3, 40); onTertiary = t(a3, 100); tertiaryContainer = t(a3, 90); onTertiaryContainer = t(a3, 10)
                surface = t(n1, 98); onSurface = t(n1, 10)
                surfaceVariant = t(n2, 90); onSurfaceVariant = t(n2, 30)
                outline = t(n2, 50); outlineVariant = t(n2, 80)
                lowest = t(n1, 100); low = t(n1, 96); container = t(n1, 94); high = t(n1, 92); highest = t(n1, 90)
            }

            val base = if (dark) darkBase() else lightBase()
            return M3(
                primary = primary, onPrimary = onPrimary,
                primaryContainer = primaryContainer, onPrimaryContainer = onPrimaryContainer,
                secondary = secondary, onSecondary = onSecondary,
                secondaryContainer = secondaryContainer, onSecondaryContainer = onSecondaryContainer,
                tertiary = tertiary, onTertiary = onTertiary,
                tertiaryContainer = tertiaryContainer, onTertiaryContainer = onTertiaryContainer,
                error = base.error, onError = base.onError,
                errorContainer = base.errorContainer, onErrorContainer = base.onErrorContainer,
                background = surface, onBackground = onSurface,
                surface = surface, onSurface = onSurface,
                surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant,
                outline = outline, outlineVariant = outlineVariant,
                surfaceContainerLowest = lowest, surfaceContainerLow = low,
                surfaceContainer = container, surfaceContainerHigh = high,
                surfaceContainerHighest = highest,
                isDark = dark, dynamic = true
            )
        }

        // ---------- HCT 近似：CIELAB 亮度当 tone ----------
        private fun lin(v: Double): Double = if (v <= 0.04045) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        private fun unlin(v: Double): Double = if (v <= 0.0031308) 12.92 * v else 1.055 * Math.pow(v, 1.0 / 2.4) - 0.055
        private fun fLab(t: Double): Double = if (t > 216.0 / 24389.0) Math.cbrt(t) else (24389.0 / 27.0 * t + 16.0) / 116.0
        private fun fInv(t: Double): Double = if (t * t * t > 216.0 / 24389.0) t * t * t else (116.0 * t - 16.0) / (24389.0 / 27.0)

        private fun rgbToLab(argb: Int): DoubleArray {
            val r = lin(((argb shr 16) and 255) / 255.0)
            val g = lin(((argb shr 8) and 255) / 255.0)
            val b = lin((argb and 255) / 255.0)
            val x = (0.4124564 * r + 0.3575761 * g + 0.1804375 * b) / 0.95047
            val y = 0.2126729 * r + 0.7151522 * g + 0.0721750 * b
            val z = (0.0193339 * r + 0.1191920 * g + 0.9503041 * b) / 1.08883
            val fx = fLab(x); val fy = fLab(y); val fz = fLab(z)
            return doubleArrayOf(116.0 * fy - 16.0, 500.0 * (fx - fy), 200.0 * (fy - fz))
        }

        private fun labRaw(L: Double, a: Double, b: Double): Int? {
            val fy = (L + 16.0) / 116.0
            val fx = fy + a / 500.0
            val fz = fy - b / 200.0
            val x = fInv(fx) * 0.95047
            val y = fInv(fy)
            val z = fInv(fz) * 1.08883
            val r = 3.2404542 * x - 1.5371385 * y - 0.4985314 * z
            val g = -0.9692660 * x + 1.8760108 * y + 0.0415560 * z
            val bl = 0.0556434 * x - 0.2040259 * y + 1.0572252 * z
            if (r < -0.002 || g < -0.002 || bl < -0.002 || r > 1.002 || g > 1.002 || bl > 1.002) return null
            fun to8(v: Double): Int = (255.0 * Math.max(0.0, Math.min(1.0, unlin(v))) + 0.5).toInt()
            return (0xFF shl 24) or (to8(r) shl 16) or (to8(g) shl 8) or to8(bl)
        }

        private fun labToArgb(L: Double, a: Double, b: Double): Int {
            var aa = a
            var bb = b
            for (i in 0 until 32) {
                val v = labRaw(L, aa, bb)
                if (v != null) return v
                aa *= 0.95
                bb *= 0.95
            }
            return labRaw(L, 0.0, 0.0) ?: (0xFF shl 24)
        }

        private fun toneOf(base: Int, tone: Int): Int {
            val lab = rgbToLab(base)
            return labToArgb(tone.toDouble(), lab[1], lab[2])
        }
    }
}
