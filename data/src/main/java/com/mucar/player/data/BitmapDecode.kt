package com.mucar.player.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/**
 * 限尺寸位图解码：先读 bounds 算采样率，再解码，绝不先把原图整张解进内存。
 *
 * 内嵌封面动辄 3000x3000，全尺寸解码一张就是 36MB，叠加封面 LRU 和播放器
 * 很容易把 256MB 堆顶满（2026-12-22 OOM 崩溃的帮凶之一）。
 * 所有封面/头像路径统一走这里，峰值内存由 [maxSide] 封顶。
 */
object BitmapDecode {

    /** 只读尺寸不解码像素，失败返回 null。 */
    fun dimensions(bytes: ByteArray): Pair<Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        return if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            bounds.outWidth to bounds.outHeight
        } else null
    }

    fun dimensions(file: File): Pair<Int, Int>? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        return if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            bounds.outWidth to bounds.outHeight
        } else null
    }

    fun decodeSampled(bytes: ByteArray, maxSide: Int): Bitmap? {
        val (w, h) = dimensions(bytes) ?: return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(w, h, maxSide)
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: return null
        return scaleDown(decoded, maxSide)
    }

    fun decodeSampled(file: File, maxSide: Int): Bitmap? {
        val (w, h) = dimensions(file) ?: return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(w, h, maxSide)
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, options) ?: return null
        return scaleDown(decoded, maxSide)
    }

    private fun sampleSize(width: Int, height: Int, maxSide: Int): Int {
        var sample = 1
        while (width / (sample * 2) >= maxSide && height / (sample * 2) >= maxSide) {
            sample *= 2
        }
        // 非方形图：长边仍远超上限时继续采样，避免 4000x500 这类图漏网
        while (maxOf(width, height) / sample > maxSide * 2) sample *= 2
        return sample
    }

    private fun scaleDown(bitmap: Bitmap, maxSide: Int): Bitmap {
        if (bitmap.width <= maxSide && bitmap.height <= maxSide) return bitmap
        val ratio = maxSide.toFloat() / maxOf(bitmap.width, bitmap.height)
        val w = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val h = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(bitmap, w, h, true)
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }
}
