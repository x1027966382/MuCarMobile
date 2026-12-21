package com.mucar.player.ui.hig

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import kotlin.math.max
import kotlin.math.min

/**
 * 轻量封面取色器：不引入 Palette 依赖，直接从 Bitmap 采样出主色。
 *
 * 算法：把封面缩到小图，逐像素转 HSV，按 24 个色相桶聚类，
 * 忽略太暗/太亮/太灰的像素，选出占比与饱和度综合最高的桶，
 * 产出明艳强调色与深色光晕色。
 * 结果驱动「流光沉浸」背景与全局强调色，让主题色跟随当前专辑封面变化。
 */
object CoverPalette {

    data class Swatch(
        val accent: Color,      // 明艳强调色（按钮/进度/高亮）
        val glow: Color,        // 光晕色（背景流光，通常更深更柔）
        val isDark: Boolean,    // 封面整体是否偏暗
    )

    /** 默认色：无封面或取色失败时的兜底（温暖珊瑚，车载强光下辨识度高） */
    val Default = Swatch(
        accent = Color(0xFFFA2D48),
        glow = Color(0xFF4A1420),
        isDark = true,
    )

    fun extract(bitmap: Bitmap?): Swatch {
        if (bitmap == null || bitmap.isRecycled) return Default
        return try {
            val small = Bitmap.createScaledBitmap(bitmap, 48, 48, false)
            val pixels = IntArray(small.width * small.height)
            small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
            small.recycle()

            val buckets = IntArray(24)          // 24 个色相桶，每桶 15°
            val saturationSum = FloatArray(24)
            var considered = 0
            var valueSum = 0f
            var sampled = 0

            for (c in pixels) {
                val a = c ushr 24
                if (a < 200) continue
                val r = ((c shr 16) and 0xFF) / 255f
                val g = ((c shr 8) and 0xFF) / 255f
                val b = (c and 0xFF) / 255f
                val hsv = rgbToHsv(r, g, b)     // [h(0..360), s, v]
                val hue = hsv[0]
                val sat = hsv[1]
                val value = hsv[2]
                sampled++
                valueSum += value
                if (value < 0.18f || value > 0.96f || sat < 0.22f) continue
                val idx = min(23, (hue / 15f).toInt())
                buckets[idx]++
                saturationSum[idx] += sat
                considered++
            }

            if (considered < 6) return Default

            var bestIdx = 0
            var bestScore = -1f
            for (i in buckets.indices) {
                if (buckets[i] == 0) continue
                val avgSat = saturationSum[i] / buckets[i]
                val score = buckets[i] * (0.6f + avgSat)
                if (score > bestScore) {
                    bestScore = score
                    bestIdx = i
                }
            }

            val baseHue = bestIdx * 15f + 7.5f
            val accent = Color(hsvToRgb(baseHue, 0.58f, 0.97f))
            val glow = Color(hsvToRgb(baseHue, 0.66f, 0.36f))
            val isDark = (valueSum / max(1, sampled)) < 0.42f
            Swatch(accent, glow, isDark)
        } catch (_: Throwable) {
            Default
        }
    }

    /** [h 0..360, s 0..1, v 0..1] */
    private fun rgbToHsv(r: Float, g: Float, b: Float): FloatArray {
        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val d = maxC - minC
        val h = when {
            d == 0f -> 0f
            maxC == r -> (60f * ((g - b) / d) + 360f) % 360f
            maxC == g -> 60f * ((b - r) / d) + 120f
            else -> 60f * ((r - g) / d) + 240f
        }
        val s = if (maxC == 0f) 0f else d / maxC
        return floatArrayOf(h, s, maxC)
    }

    private fun hsvToRgb(h: Float, s: Float, v: Float): Int {
        val c = v * s
        val x = c * (1f - kotlin.math.abs((h / 60f) % 2f - 1f))
        val m = v - c
        val (rp, gp, bp) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((rp + m) * 255).toInt().coerceIn(0, 255)
        val g = ((gp + m) * 255).toInt().coerceIn(0, 255)
        val b = ((bp + m) * 255).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
