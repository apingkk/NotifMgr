package com.eta.notifmgr

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 配色对比度守门（WCAG 2.1 相对亮度，纯 JVM）。
 * - 6 套内置预设 × 浅/深：文字类角色对底 ≥ 4.5:1（正文 AA）
 * - Tags 语义色 5 个 × 浅/深：tag 字色对「淡底叠在 surface 上」的合成色 ≥ 4.5:1
 * 改色板 / 改 tag 派生系数时这组断言是护栏；不达标就调色值，不要调阈值。
 */
class ContrastTest {
    private val AA = 4.5

    private fun lum(argb: Int): Double {
        fun ch(sh: Int): Double {
            val v = ((argb shr sh) and 0xFF) / 255.0
            return if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * ch(16) + 0.7152 * ch(8) + 0.0722 * ch(0)
    }

    private fun ratio(a: Int, b: Int): Double {
        val la = lum(a)
        val lb = lum(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun hex(v: Int) = "#%08X".format(v)

    /** 公式自检：白/黑 = 21:1；#767676 对白 ≈ 4.54（AA 临界经典值） */
    @Test fun wcagFormulaSanity() {
        val w = 0xFFFFFFFF.toInt()
        val b = 0xFF000000.toInt()
        assertTrue(Math.abs(ratio(w, b) - 21.0) < 0.01)
        assertTrue(Math.abs(ratio(0xFF767676.toInt(), w) - 4.54) < 0.03)
    }

    @Test fun presetsMeetAa() {
        val bad = StringBuilder()
        for (p in ThemePreset.values()) for (dark in listOf(false, true)) {
            val m = M3.ofPreset(p, dark)
            val tag = "${p.id}/${if (dark) "dark" else "light"}"
            fun check(name: String, fg: Int, bg: Int) {
                val r = ratio(fg, bg)
                if (r < AA) bad.append("\n  $tag $name = %.2f (${hex(fg)} on ${hex(bg)})".format(r))
            }
            check("onSurface/surface", m.onSurface, m.surface)
            check("onSurfaceVariant/surface", m.onSurfaceVariant, m.surface)
            check("onSurfaceVariant/surfaceContainerHigh", m.onSurfaceVariant, m.surfaceContainerHigh)
            check("onSurface/surfaceContainerLow", m.onSurface, m.surfaceContainerLow)
            check("primary/surface", m.primary, m.surface)
            check("onPrimary/primary", m.onPrimary, m.primary)
            check("onPrimaryContainer/primaryContainer", m.onPrimaryContainer, m.primaryContainer)
            check("onSecondaryContainer/secondaryContainer", m.onSecondaryContainer, m.secondaryContainer)
            check("onTertiaryContainer/tertiaryContainer", m.onTertiaryContainer, m.tertiaryContainer)
            check("error/surface", m.error, m.surface)
            check("onError/error", m.onError, m.error)
        }
        assertTrue("预设色板未达 AA（4.5:1）：$bad", bad.isEmpty())
    }

    @Test fun tagSemanticsMeetAa() {
        val bad = StringBuilder()
        for (p in ThemePreset.values()) for (dark in listOf(false, true)) {
            val m = M3.ofPreset(p, dark)
            for (base in Tags.ALL) {
                val fg = Tags.fg(base, dark)
                val bgOn = Tags.bgOn(m.surface, base, dark)
                val r = ratio(fg, bgOn)
                if (r < AA) {
                    bad.append("\n  ${p.id}/${if (dark) "dark" else "light"} tag ${hex(base)} = %.2f (${hex(fg)} on ${hex(bgOn)})".format(r))
                }
            }
        }
        assertTrue("Tags 语义色未达 AA（4.5:1）：$bad", bad.isEmpty())
    }

    @Test fun glassTokensAreTranslucentAndDistinct() {
        val m = M3.ofPreset(ThemePreset.PURPLE, false)
        val d = M3.ofPreset(ThemePreset.PURPLE, true)
        // 玻璃底必须半透明（不能是实色），且上亮下暗的渐变两极不同
        assertTrue(((m.glassTop ushr 24) and 0xFF) < 255)
        assertTrue(((m.glassBottom ushr 24) and 0xFF) < 255)
        assertTrue(m.glassTop != m.glassBottom)
        assertTrue(m.glassRim != d.glassRim)
        // 纯黑 copy 后玻璃跟着变（说明 token 从 surfaceContainerHigh 派生）
        val black = d.copy(surface = 0xFF000000.toInt(), surfaceContainerHigh = 0xFF1A1A1A.toInt())
        assertTrue(black.glassBottom != d.glassBottom)
    }
}
