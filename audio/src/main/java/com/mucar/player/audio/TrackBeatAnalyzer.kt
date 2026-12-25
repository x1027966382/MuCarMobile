package com.mucar.player.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import com.mucar.player.data.AppLog
import java.io.File
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * 智能混音的节拍分析执行层：解码片段 → [BeatAnalysis] → 落盘缓存。
 *
 * - 只分析**本地文件**（content:// / file://）。在线流（Subsonic/直链）不分析，
 *   回退普通交叉淡化——为几秒过渡去拉整首歌的流量不划算。
 * - 当前曲分析**尾部 45 秒**、下一曲分析**头部 30 秒**：网格只需要在过渡点
 *   附近准确，整首分析既慢又会被变速段落带偏。
 * - 结果按「URI + 时长」缓存到 filesDir/beatgrid/，一首歌只分析一次。
 *   分析失败也缓存（负缓存），避免每首歌尾都重试一遍解码。
 * - 解码在调用方线程执行（CrossfadeEngine 用 IO 协程调），单段上限约 45 秒音频，
 *   手机上通常 0.3~1.5 秒；绝不能在主线程调用。
 */
object TrackBeatAnalyzer {

    private const val LOG_TAG = "AutoMix"
    private const val TARGET_RATE = 22_050
    private const val TAIL_MS = 45_000L
    private const val HEAD_MS = 30_000L
    private const val DECODE_TIMEOUT_MS = 8_000L

    /**
     * 分析当前曲尾部网格。durationMs 为曲目总时长。
     * 返回 null = 不适合智能混音（在线流/解码失败/节拍不稳），回退普通交叉。
     */
    fun analyzeTail(context: Context, uri: Uri?, durationMs: Long): BeatGrid? {
        if (uri == null || durationMs < 20_000L) {
            AppLog.d(LOG_TAG, "跳过尾部节拍分析(uri=${uri != null} dur=${durationMs}ms<20s 或无 uri)")
            return null
        }
        val startMs = max(0L, durationMs - TAIL_MS)
        return analyzeSegment(context, uri, durationMs, startMs, durationMs, "tail")
    }

    /** 分析下一曲头部网格 */
    fun analyzeHead(context: Context, uri: Uri?, durationMs: Long): BeatGrid? {
        if (uri == null || durationMs < 20_000L) {
            AppLog.d(LOG_TAG, "跳过头部节拍分析(uri=${uri != null} dur=${durationMs}ms<20s 或无 uri)")
            return null
        }
        return analyzeSegment(context, uri, durationMs, 0L, min(durationMs, HEAD_MS), "head")
    }

    private fun analyzeSegment(
        context: Context,
        uri: Uri,
        durationMs: Long,
        startMs: Long,
        endMs: Long,
        kind: String,
    ): BeatGrid? {
        val scheme = uri.scheme?.lowercase()
        if (scheme != "content" && scheme != "file") {
            AppLog.d(LOG_TAG, "跳过节拍分析(非本地文件 scheme=$scheme)")
            return null
        }
        val cacheFile = cacheFile(context, uri, durationMs, kind)
        readCache(cacheFile)?.grid?.let { grid ->
            AppLog.d(
                LOG_TAG,
                "节拍网格命中缓存($kind) bpm=${"%.1f".format(grid.bpm)} " +
                    "conf=${"%.2f".format(grid.confidence)}",
            )
            return grid
        }
        if (cacheFile.exists()) {
            AppLog.d(LOG_TAG, "节拍分析负缓存命中($kind)：上次无稳定节拍，本次不重试")
            return null
        }

        val t0 = SystemClock.elapsedRealtime()
        val samples = decodeMono(context, uri, startMs, endMs)
        // 门槛不在分析层卡：网格连同置信度一起缓存，强度档位在规划层按
        // AutoMixStrength.minConfidence 判定。否则轻柔档的负缓存会毒化强劲档。
        val grid = samples?.let { BeatAnalysis.analyze(it, TARGET_RATE, startMs, minConfidence = 0f) }
        AppLog.i(
            LOG_TAG,
            "节拍分析($kind) uri=${uri.lastPathSegment} " +
                if (grid == null) "无稳定节拍(samples=${samples?.size ?: 0}，解码失败或节拍不稳)，回退普通交叉"
                else "bpm=${"%.1f".format(grid.bpm)} conf=${"%.2f".format(grid.confidence)} " +
                    "downbeat=${grid.downbeatMs}ms",
            // 耗时单独拼，避免 format 嵌套
        )
        AppLog.d(LOG_TAG, "节拍分析耗时 ${SystemClock.elapsedRealtime() - t0}ms samples=${samples?.size ?: 0}")
        writeCache(cacheFile, grid)
        return grid
    }

    // ---------------- 解码 ----------------

    /**
     * 用 MediaExtractor + MediaCodec 解出 [startMs, endMs) 的单声道 PCM，
     * 降采样到 [TARGET_RATE]。任何异常返回 null。
     */
    private fun decodeMono(context: Context, uri: Uri, startMs: Long, endMs: Long): FloatArray? {
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        try {
            val ex = MediaExtractor()
            extractor = ex
            ex.setDataSource(context, uri, null)
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    track = i
                    format = f
                    break
                }
            }
            if (track < 0 || format == null) return null
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            ex.selectTrack(track)
            if (startMs > 0) ex.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

            val c = MediaCodec.createDecoderByType(mime)
            codec = c
            c.configure(format, null, null, 0)
            c.start()

            val maxSamples = ((endMs - startMs) * TARGET_RATE / 1000).toInt() + TARGET_RATE
            val collected = FloatArray(maxSamples)
            var collectedCount = 0
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 2
            var pcmEncoding = if (format.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                format.getInteger(MediaFormat.KEY_PCM_ENCODING)
            } else android.media.AudioFormat.ENCODING_PCM_16BIT

            // 降采样累加器：按比例把源帧平均成目标帧（简单抗混叠）
            var accum = 0.0
            var accumCount = 0
            fun pushMono(x: Float) {
                val ratio = sampleRate.toDouble() / TARGET_RATE
                accum += x
                accumCount++
                if (accumCount >= ratio) {
                    if (collectedCount < collected.size) {
                        collected[collectedCount++] = (accum / accumCount).toFloat()
                    }
                    accum = 0.0
                    accumCount = 0
                }
            }

            val info = MediaCodec.BufferInfo()
            val deadline = SystemClock.elapsedRealtime() + DECODE_TIMEOUT_MS
            var eosSent = false
            var done = false
            while (!done && SystemClock.elapsedRealtime() < deadline) {
                if (!eosSent) {
                    val inIdx = c.dequeueInputBuffer(2_000)
                    if (inIdx >= 0) {
                        val buf = c.getInputBuffer(inIdx)
                        val size = if (buf == null) -1 else ex.readSampleData(buf, 0)
                        val sampleTimeMs = ex.sampleTime / 1000
                        if (size < 0 || sampleTimeMs > endMs + 2_000) {
                            c.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eosSent = true
                        } else {
                            c.queueInputBuffer(inIdx, 0, size, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                when (val outIdx = c.dequeueOutputBuffer(info, 2_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = c.outputFormat
                        if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> if (eosSent) done = true
                    else -> if (outIdx >= 0) {
                        val buf = c.getOutputBuffer(outIdx)
                        if (buf != null && info.size > 0) {
                            buf.order(ByteOrder.nativeOrder())
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            val frameBytes = when (pcmEncoding) {
                                android.media.AudioFormat.ENCODING_PCM_FLOAT -> 4 * channels
                                android.media.AudioFormat.ENCODING_PCM_8BIT -> channels
                                else -> 2 * channels
                            }
                            while (buf.remaining() >= frameBytes &&
                                collectedCount < collected.size
                            ) {
                                var sum = 0f
                                for (ch in 0 until channels) {
                                    sum += when (pcmEncoding) {
                                        android.media.AudioFormat.ENCODING_PCM_FLOAT -> buf.float
                                        android.media.AudioFormat.ENCODING_PCM_8BIT ->
                                            ((buf.get().toInt() and 0xFF) - 128) / 128f
                                        else -> buf.short / 32768f
                                    }
                                }
                                pushMono(sum / channels)
                            }
                        }
                        c.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
                        if (collectedCount >= collected.size - TARGET_RATE) done = true
                    }
                }
            }
            if (collectedCount < TARGET_RATE * 6) return null
            return collected.copyOf(collectedCount)
        } catch (t: Throwable) {
            AppLog.w(LOG_TAG, "节拍分析解码失败 uri=${uri.lastPathSegment}: ${t.javaClass.simpleName} ${t.message}")
            return null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor?.release() }
        }
    }

    // ---------------- 缓存 ----------------

    private class Cached(val grid: BeatGrid?)

    private fun cacheFile(context: Context, uri: Uri, durationMs: Long, kind: String): File {
        val dir = File(context.applicationContext.filesDir, "beatgrid")
        if (!dir.exists()) dir.mkdirs()
        val key = (uri.toString() + "|" + durationMs + "|" + kind + "|v2").hashCode() // v2: 旧负缓存含门槛判定，作废重析一次.toUInt().toString(16)
        return File(dir, "$key.txt")
    }

    private fun readCache(file: File): Cached? {
        if (!file.exists()) return null
        return runCatching {
            val parts = file.readText().trim().split(",")
            if (parts.size < 5 || parts[0] != "v1") return Cached(null)
            Cached(
                BeatGrid(
                    bpm = parts[1].toDouble(),
                    beatIntervalMs = parts[2].toDouble(),
                    downbeatMs = parts[3].toLong(),
                    beatsPerBar = 4,
                    confidence = parts[4].toFloat(),
                )
            )
        }.getOrNull()
    }

    private fun writeCache(file: File, grid: BeatGrid?) {
        runCatching {
            if (grid == null) {
                file.writeText("none")
            } else {
                file.writeText(
                    "v1,${grid.bpm},${grid.beatIntervalMs},${grid.downbeatMs},${grid.confidence}"
                )
            }
        }
    }
}
