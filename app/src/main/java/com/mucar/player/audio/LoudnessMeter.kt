package com.mucar.player.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import com.mucar.player.data.AppLog
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.ceil

/**
 * BS.1770 响度测量（纯端侧，无登录）：MediaCodec 流式解码 -> [LoudnessAccumulator]。
 *
 * 铁律：**绝不把整首歌的 PCM 留在内存里**。旧实现用 `ArrayList<Short>` 收集全曲样本，
 * 装箱对象把 256MB 堆吃满后整进程 OOM（2026-12-22 真机崩溃）。现在逐个输出缓冲
 * 喂给累加器，内存占用与歌曲长度无关（几十 KB）。
 *
 * - 最多分析前 5 分钟，足够代表整曲响度，也给解码成本封顶；
 * - 采样率高于 48k 时先按帧平均降采样，K-weighting 不必在 192k 上空转；
 * - [shouldContinue] 为 false 时立即停（快速切歌后旧分析作废，不再抢 CPU）；
 * - 解码按约 50~100 倍速节流让步，避免和播放/切歌抢 CPU 造成欠载。
 */
object LoudnessMeter {

    private const val TAG = "响度"
    private const val MAX_SECONDS = 300L
    private const val TARGET_RATE = 48_000
    private const val NO_PROGRESS_TIMEOUT_MS = 10_000L

    data class Loudness(
        val integratedLufs: Double,
        val truePeakDbfs: Double,
        val lra: Double,
        val sampleRate: Int,
        val channels: Int,
        val analyzedSeconds: Double,
    )

    /**
     * 测某文件响度。失败/被取消返回 null。
     * 只吞普通异常；OutOfMemoryError 不吞——真到那一步让崩溃栈指向肇事分配，
     * 而不是像旧版那样拖到 binder 线程才以 40 字节分配失败的形式爆掉。
     */
    fun measure(
        context: Context,
        uri: String,
        shouldContinue: () -> Boolean = { true },
    ): Loudness? = try {
        decodeStreaming(context, uri, shouldContinue)
    } catch (e: Exception) {
        AppLog.w(TAG, "响度测量失败: ${e.javaClass.simpleName} ${e.message}")
        null
    }

    private fun decodeStreaming(
        context: Context,
        uri: String,
        shouldContinue: () -> Boolean,
    ): Loudness? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var codecStarted = false
        try {
            extractor.setDataSource(context, Uri.parse(uri), null)
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    track = i
                    format = f
                    break
                }
            }
            val trackFormat = format ?: return null
            val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: return null
            extractor.selectTrack(track)

            var sampleRate = trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = if (trackFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 2
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            if (sampleRate <= 0 || channels <= 0) return null

            val decimator = Decimator(sampleRate, channels)
            var accumulator = LoudnessAccumulator(decimator.outputRate, channels)
            val maxFrames = sampleRate * MAX_SECONDS
            var framesRead = 0L

            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(trackFormat, null, null, 0)
            decoder.start()
            codecStarted = true

            val info = MediaCodec.BufferInfo()
            var eosSent = false
            var done = false
            var lastProgressAt = SystemClock.elapsedRealtime()
            var pacingAudioMs = 0L

            while (!done) {
                if (!shouldContinue()) {
                    AppLog.d(TAG, "响度分析取消（已切歌）frames=$framesRead")
                    return null
                }
                if (SystemClock.elapsedRealtime() - lastProgressAt > NO_PROGRESS_TIMEOUT_MS) {
                    AppLog.w(TAG, "响度分析解码无进展，放弃 frames=$framesRead")
                    return null
                }

                if (!eosSent) {
                    val inIdx = decoder.dequeueInputBuffer(2_000)
                    if (inIdx >= 0) {
                        val inBuf = decoder.getInputBuffer(inIdx)
                        val size = if (inBuf == null) -1 else extractor.readSampleData(inBuf, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(
                                inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eosSent = true
                        } else {
                            decoder.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                        lastProgressAt = SystemClock.elapsedRealtime()
                    }
                }

                when (val outIdx = decoder.dequeueOutputBuffer(info, 2_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = decoder.outputFormat
                        val newRate = if (f.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        } else sampleRate
                        val newChannels = if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        } else channels
                        if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = f.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                        if (newRate != sampleRate || newChannels != channels) {
                            if (framesRead > 0) {
                                // 中途变采样率/声道数极罕见，宁可放弃也不算错响度
                                AppLog.w(TAG, "解码格式中途变化 ${sampleRate}Hz/${channels}ch -> ${newRate}Hz/${newChannels}ch，放弃")
                                return null
                            }
                            sampleRate = newRate
                            channels = newChannels
                            decimator.reset(sampleRate, channels)
                            accumulator = LoudnessAccumulator(decimator.outputRate, channels)
                        }
                        lastProgressAt = SystemClock.elapsedRealtime()
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (outIdx >= 0) {
                        try {
                            if (info.size > 0) {
                                val buf = decoder.getOutputBuffer(outIdx)
                                if (buf != null) {
                                    buf.order(ByteOrder.LITTLE_ENDIAN)
                                    buf.position(info.offset)
                                    buf.limit(info.offset + info.size)
                                    val consumed = feedBuffer(
                                        buf, channels, pcmEncoding, decimator, accumulator,
                                        maxFrames - framesRead,
                                    )
                                    framesRead += consumed
                                    pacingAudioMs += consumed * 1000 / sampleRate
                                }
                            }
                        } finally {
                            decoder.releaseOutputBuffer(outIdx, false)
                        }
                        lastProgressAt = SystemClock.elapsedRealtime()
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) done = true
                        if (framesRead >= maxFrames) done = true
                        // 节流：每解出约 1 秒音频让步 10ms，分析保持在几十倍速，
                        // 不和播放解码/切歌加载抢满 CPU。
                        if (pacingAudioMs >= 1_000L) {
                            pacingAudioMs = 0L
                            try {
                                Thread.sleep(10L)
                            } catch (_: InterruptedException) {
                                Thread.currentThread().interrupt()
                                return null
                            }
                        }
                    }
                }
            }

            decimator.flushInto(accumulator)
            val result = accumulator.finish() ?: return null
            return Loudness(
                integratedLufs = result.integratedLufs,
                truePeakDbfs = result.truePeakDbfs,
                lra = result.lra,
                sampleRate = sampleRate,
                channels = channels,
                analyzedSeconds = framesRead.toDouble() / sampleRate,
            )
        } finally {
            if (codecStarted) runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /** 把一个解码输出缓冲逐帧喂给降采样器/累加器，返回消费的帧数。 */
    private fun feedBuffer(
        buf: ByteBuffer,
        channels: Int,
        pcmEncoding: Int,
        decimator: Decimator,
        accumulator: LoudnessAccumulator,
        maxFrames: Long,
    ): Long {
        val bytesPerSample = when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_8BIT -> 1
            AudioFormat.ENCODING_PCM_FLOAT,
            AudioFormat.ENCODING_PCM_32BIT -> 4
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
            else -> 2 // PCM_16BIT 及未知编码按 16bit 处理
        }
        val frameBytes = bytesPerSample * channels
        if (frameBytes <= 0) return 0L
        var frames = 0L
        while (buf.remaining() >= frameBytes && frames < maxFrames) {
            var left = 0.0
            var right = 0.0
            for (ch in 0 until channels) {
                val sample = readSample(buf, pcmEncoding)
                if (ch == 0) left = sample else if (ch == 1) right = sample
            }
            if (channels == 1) right = left
            accumulator.observePeak(maxOf(abs(left), abs(right)))
            decimator.push(left, right, accumulator)
            frames++
        }
        return frames
    }

    private fun readSample(buf: ByteBuffer, pcmEncoding: Int): Double = when (pcmEncoding) {
        AudioFormat.ENCODING_PCM_8BIT -> ((buf.get().toInt() and 0xFF) - 128) / 128.0
        AudioFormat.ENCODING_PCM_FLOAT -> buf.float.toDouble()
        AudioFormat.ENCODING_PCM_32BIT -> buf.int / 2147483648.0
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> {
            val b0 = buf.get().toInt() and 0xFF
            val b1 = buf.get().toInt() and 0xFF
            val b2 = buf.get().toInt() // 符号位在最高字节，左移后自然符号扩展
            ((b2 shl 16) or (b1 shl 8) or b0) / 8388608.0
        }
        else -> buf.short / 32768.0
    }

    /**
     * 高采样率先按帧平均降到 <=48k 再测响度：192k 直接跑 K-weighting
     * 是 48k 的四倍 CPU，响度结论几乎不变。峰值由解码层逐帧单独记录，不受平均影响。
     */
    private class Decimator(sampleRate: Int, channels: Int) {
        var outputRate: Int = sampleRate
            private set
        private var factor: Int = 1
        private var sumLeft = 0.0
        private var sumRight = 0.0
        private var count = 0

        init {
            reset(sampleRate, channels)
        }

        fun reset(sampleRate: Int, @Suppress("UNUSED_PARAMETER") channels: Int) {
            factor = ceil(sampleRate.toDouble() / TARGET_RATE).toInt().coerceAtLeast(1)
            outputRate = sampleRate / factor
            sumLeft = 0.0
            sumRight = 0.0
            count = 0
        }

        fun push(left: Double, right: Double, accumulator: LoudnessAccumulator) {
            if (factor == 1) {
                accumulator.addFrame(left, right)
                return
            }
            sumLeft += left
            sumRight += right
            if (++count >= factor) flushInto(accumulator)
        }

        fun flushInto(accumulator: LoudnessAccumulator) {
            if (count == 0) return
            accumulator.addFrame(sumLeft / count, sumRight / count)
            sumLeft = 0.0
            sumRight = 0.0
            count = 0
        }
    }
}
