package com.mucar.player.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

/**
 * 降采样处理器：把超过 maxSampleRate 的音频降下来（192kHz → 96kHz），
 * 并且降采样时统一转成 PCM_16BIT 输出（16bit 是所有设备 AudioTrack 都支持的最稳格式）。
 *
 * 背景：ExoPlayer 不做重采样，24bit/192kHz 的 FLAC 会原样交给 AudioTrack，
 * 而手机内置音频通道建不出 192k 通道，表现为永久 BUFFERING / 静默无声音。
 *
 * 注意（media3 1.5.1 链路）：sink 的完整链是
 *   [ToFloat/ToInt16] → [用户处理器（本类）] → [SilenceSkipping] → [Sonic]
 * 所以本类收到的可能是 16/24/32bit 或 float，输出统一 16bit，下游全部兼容。
 *
 * 普通文件（≤maxSampleRate）完全直通，编码不变，不影响 Hi-Res float 输出。
 */
@UnstableApi
class DownsampleAudioProcessor(
    private val maxSampleRate: Int = 96_000,
) : BaseAudioProcessor() {

    // ---------- 诊断统计（播放线程写，主线程读） ----------
    val statCalls = AtomicLong()
    val statBytesIn = AtomicLong()
    val statBytesOut = AtomicLong()
    val statConfigured = AtomicLong()
    val statDroppedBytes = AtomicLong()
    @Volatile var lastConfigInfo: String = "未配置"
    @Volatile var lastQueueAtMs: Long = 0L

    private var factor = 1
    private var inBytesPerSample = 2
    private var channels = 2
    private var leftover = ByteArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        channels = inputAudioFormat.channelCount
        val sr = inputAudioFormat.sampleRate
        inBytesPerSample = when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> 0
        }

        factor = 1
        if (inBytesPerSample > 0 && sr > maxSampleRate) {
            var f = (sr + maxSampleRate - 1) / maxSampleRate
            while (f < sr && sr % f != 0) f++
            factor = if (f > 0) f else 1
        }
        leftover = ByteArray(0)

        val outSr = sr / factor
        val outEncoding = if (factor > 1) C.ENCODING_PCM_16BIT else inputAudioFormat.encoding
        lastConfigInfo = "输入 ${sr}Hz " +
            when (inputAudioFormat.encoding) {
                C.ENCODING_PCM_16BIT -> "16bit"
                C.ENCODING_PCM_24BIT -> "24bit"
                C.ENCODING_PCM_32BIT -> "32bit"
                C.ENCODING_PCM_FLOAT -> "float"
                else -> "enc=${inputAudioFormat.encoding}"
            } +
            " ${channels}ch -> 输出 ${outSr}Hz " +
            (if (factor > 1) "16bit(降采样x$factor)" else "直通")

        statConfigured.incrementAndGet()
        return AudioProcessor.AudioFormat(outSr, channels, outEncoding)
    }

    override fun onFlush() {
        leftover = ByteArray(0)
    }

    override fun onReset() {
        leftover = ByteArray(0)
        factor = 1
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        statCalls.incrementAndGet()
        lastQueueAtMs = android.os.SystemClock.elapsedRealtime()
        val remaining = inputBuffer.remaining()
        statBytesIn.addAndGet(remaining.toLong())

        val data: ByteArray
        if (leftover.isNotEmpty()) {
            data = ByteArray(leftover.size + remaining)
            System.arraycopy(leftover, 0, data, 0, leftover.size)
            if (remaining > 0) inputBuffer.get(data, leftover.size, remaining)
        } else {
            data = ByteArray(remaining)
            if (remaining > 0) inputBuffer.get(data, 0, remaining)
        }
        leftover = ByteArray(0)

        // 直通：不降采样，原样输出（保持原编码，普通文件零影响）
        if (factor <= 1 || inBytesPerSample == 0) {
            if (data.isEmpty()) return
            val out = replaceOutputBuffer(data.size)
            out.put(data)
            out.flip()
            statBytesOut.addAndGet(data.size.toLong())
            return
        }

        val frameSize = inBytesPerSample * channels
        val groupSize = frameSize * factor
        val groups = data.size / groupSize
        if (groups == 0) {
            // 攒到下一批凑满一组
            leftover = data
            return
        }
        val consumed = groups * groupSize
        if (consumed < data.size) {
            leftover = data.copyOfRange(consumed, data.size)
            statDroppedBytes.set(leftover.size.toLong())
        }

        val out = replaceOutputBuffer(groups * frameSize * 2)
        for (g in 0 until groups) {
            val base = g * groupSize
            for (ch in 0 until channels) {
                // 盒式平均：对 factor 个样本求平均后转 int16
                when (inBytesPerSample) {
                    2 -> {
                        var sum = 0L
                        for (f in 0 until factor) {
                            val i = base + f * frameSize + ch * 2
                            val v = ((data[i].toInt() and 0xFF) or (data[i + 1].toInt() shl 8)).toShort()
                            sum += v.toInt()
                        }
                        out.putShort((sum / factor).toInt().toShort())
                    }

                    3 -> {
                        var sum = 0L
                        for (f in 0 until factor) {
                            val i = base + f * frameSize + ch * 3
                            var v = (data[i].toInt() and 0xFF) or
                                ((data[i + 1].toInt() and 0xFF) shl 8) or
                                ((data[i + 2].toInt() and 0xFF) shl 16)
                            if (v and 0x800000 != 0) v = v or (-0x1000000) // 24bit 符号扩展
                            sum += v
                        }
                        val avg = (sum / factor) shr 8 // 24bit 均值转 16bit：高 16 位
                        out.putShort(avg.toShort())
                    }

                    else -> {
                        // 32bit int 或 float：统一转 float 均值再转 int16
                        var sum = 0.0
                        for (f in 0 until factor) {
                            val i = base + f * frameSize + ch * 4
                            val bits = (data[i].toInt() and 0xFF) or
                                ((data[i + 1].toInt() and 0xFF) shl 8) or
                                ((data[i + 2].toInt() and 0xFF) shl 16) or
                                ((data[i + 3].toInt() and 0xFF) shl 24)
                            val v: Double = if (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) {
                                java.lang.Float.intBitsToFloat(bits).toDouble()
                            } else {
                                bits.toDouble() / 2147483648.0 // int32 归一化到 [-1,1)
                            }
                            sum += v
                        }
                        val avgF = (sum / factor).toFloat()
                        val s = (avgF * 32767f).toInt().coerceIn(-32768, 32767)
                        out.putShort(s.toShort())
                    }
                }
            }
        }
        out.flip()
        statBytesOut.addAndGet(groups * frameSize * 2L)
    }

    @Override
    override fun onQueueEndOfStream() {
        // 流结束，剩余凑不满一组的尾部样本直接丢弃（最多几毫秒）
        leftover = ByteArray(0)
    }
}
