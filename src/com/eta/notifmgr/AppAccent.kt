package com.eta.notifmgr

import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import java.util.HashMap

/**
 * 应用图标主色（消息页应用头的小面积 accent 用）。
 *
 * 做法：把图标缩成 24×24 取出像素 → 丢掉透明 / 近白 / 近黑 / 近灰 → 按色相 12 档分桶，
 * 取权重（S×V）最高的那档平均色 → 归一化（S≥0.55、V 夹 0.62–0.86，浅色底不脏、深色底不刺眼）。
 *
 * 结果只当 accent 用（左侧色条 / 图标圆底 / 描边），不拿它铺整块卡片底。
 * 取不到颜色（纯白 / 纯黑 / 纯灰图标）返回 0，调用方退回主题色。
 * 进程内按包名缓存：主空间和分身同包同图标，共用一份。
 */
object AppAccent {
    private const val SIZE = 24
    private val cache = HashMap<String, Int>()

    /** 归一化后的图标主色；取不到返回 0（调用方用 c.primary） */
    fun of(pm: PackageManager, pkg: String): Int {
        synchronized(cache) { cache[pkg]?.let { return it } }
        val col = try {
            val d = pm.getApplicationIcon(pkg)
            val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            d.setBounds(0, 0, SIZE, SIZE)
            d.draw(cv)
            val px = IntArray(SIZE * SIZE)
            bmp.getPixels(px, 0, SIZE, 0, 0, SIZE, SIZE)
            bmp.recycle()
            dominant(px)?.let { normalize(it) } ?: 0
        } catch (_: Throwable) { 0 }
        synchronized(cache) { cache[pkg] = col }
        return col
    }

    /** 主色（未归一化）：丢掉低透明 / 近白 / 近黑 / 近灰像素，按色相 12 档取加权最多的那档平均色 */
    internal fun dominant(px: IntArray): Int? {
        val w = FloatArray(12)
        val sr = LongArray(12); val sg = LongArray(12); val sb = LongArray(12); val n = IntArray(12)
        val hsv = FloatArray(3)
        for (p in px) {
            if (Color.alpha(p) < 128) continue
            Color.colorToHSV(p, hsv)
            if (hsv[1] < 0.15f || hsv[2] < 0.12f || hsv[2] > 0.94f) continue
            val i = (hsv[0] / 30f).toInt().coerceIn(0, 11)
            w[i] += hsv[1] * hsv[2]
            sr[i] += Color.red(p); sg[i] += Color.green(p); sb[i] += Color.blue(p); n[i]++
        }
        var best = -1; var bw = 0f
        for (i in 0..11) if (n[i] > 0 && w[i] > bw) { bw = w[i]; best = i }
        if (best < 0) return null
        return Color.rgb((sr[best] / n[best]).toInt(), (sg[best] / n[best]).toInt(), (sb[best] / n[best]).toInt())
    }

    /** 归一化：S ≥ 0.55，V 夹在 0.62–0.86 */
    internal fun normalize(color: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[1] = hsv[1].coerceAtLeast(0.55f)
        hsv[2] = hsv[2].coerceIn(0.62f, 0.86f)
        return Color.HSVToColor(hsv)
    }
}
