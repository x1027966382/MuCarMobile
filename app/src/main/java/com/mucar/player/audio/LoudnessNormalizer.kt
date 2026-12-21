package com.mucar.player.audio

import android.content.Context
import android.net.Uri
import com.mucar.player.data.AppLog
import java.io.File
import java.util.concurrent.Executors

/**
 * 逐曲响度归一化：后台分析 LUFS + 峰值，结果落盘缓存。
 *
 * 铁律：绝不阻塞切歌。分析在单线程低优先级执行器上跑，
 * 没算完先 0dB 播放；算完通过回调把基础增益平滑下发（GainAudioProcessor 块内过渡）。
 * 在线流不分析（直链会过期且解码成本高），直接回调 1f。
 */
object LoudnessNormalizer {

    private const val TAG = "响度均衡"

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "loudness-norm").apply {
            priority = Thread.MIN_PRIORITY + 1
            isDaemon = true
        }
    }
    private val inFlight = mutableSetOf<String>()
    private val memoryCache = mutableMapOf<String, Float>()

    /**
     * 请求某首歌的基础增益（线性）。缓存命中同步回调；
     * 未命中先回调 1f，后台算完再回调真实值（调用方需校验仍是同一首）。
     */
    fun requestGain(context: Context, uri: String, onGain: (Float) -> Unit) {
        if (!isLocal(uri)) {
            onGain(1f)
            return
        }
        val ctx = context.applicationContext
        val key = cacheKeyFor(uri)
        synchronized(memoryCache) { memoryCache[key] }?.let {
            onGain(it)
            return
        }
        // 磁盘缓存
        val cached = readDiskCache(ctx, key)
        if (cached != null) {
            synchronized(memoryCache) { memoryCache[key] = cached }
            onGain(cached)
            return
        }
        onGain(1f)
        synchronized(inFlight) {
            if (!inFlight.add(key)) return
        }
        executor.execute {
            try {
                val measured = LoudnessMeter.measure(ctx, uri)
                val gain = if (measured != null) {
                    LoudnessNormalization.gainLinear(
                        measured.integratedLufs, measured.truePeakDbfs)
                } else 1f
                synchronized(memoryCache) { memoryCache[key] = gain }
                writeDiskCache(ctx, key, gain)
                AppLog.i(TAG, "分析完成 lufs=${measured?.integratedLufs} gain=$gain")
                onGain(gain)
            } catch (t: Throwable) {
                AppLog.w(TAG, "响度分析失败: ${t.javaClass.simpleName}")
            } finally {
                synchronized(inFlight) { inFlight.remove(key) }
            }
        }
    }

    fun isLocal(uri: String): Boolean {
        val scheme = runCatching { Uri.parse(uri).scheme }.getOrNull()
        return scheme == "content" || scheme == "file" || scheme == null
    }

    private fun cacheKeyFor(uri: String): String {
        var size = 0L
        var mtime = 0L
        runCatching {
            val parsed = Uri.parse(uri)
            val path = if (parsed.scheme == "file") parsed.path else uri
            if (path != null) {
                val f = File(path)
                if (f.exists()) {
                    size = f.length()
                    mtime = f.lastModified()
                }
            }
        }
        return LoudnessNormalization.cacheKey(uri, size, mtime)
    }

    private fun cacheFile(ctx: Context, key: String): File =
        File(File(ctx.filesDir, "loudness").apply { mkdirs() }, "$key.txt")

    private fun readDiskCache(ctx: Context, key: String): Float? = runCatching {
        val f = cacheFile(ctx, key)
        if (!f.exists()) return null
        f.readText().trim().toFloatOrNull()?.coerceIn(0.1f, 2.5f)
    }.getOrNull()

    private fun writeDiskCache(ctx: Context, key: String, gain: Float) {
        runCatching { cacheFile(ctx, key).writeText(gain.toString()) }
    }
}
