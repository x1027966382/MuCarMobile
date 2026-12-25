package com.mucar.player.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong

/**
 * PCM 增益处理器：直接在音频样本上做音量渐变。
 *
 * ## 为什么不用 ExoPlayer.setVolume
 * setVolume 最终落到 AudioTrack.setVolume，属于「输出后增益」。在 audio offload、
 * 32-bit float 输出、以及部分国产 ROM（后台音轨策略）上这条链路可能不生效或被 HAL
 * 忽略 —— 表现正是「混音时两首歌全音量叠加、完全没有渐变」。
 * 这里把增益放进 AudioProcessor 链（AudioTrack 之前），对 PCM 样本逐帧缩放，
 * 与设备 HAL / offload / 音频焦点完全解耦，是唯一能保证生效的位置。
 *
 * ## 前提
 * DefaultAudioSink 的链顺序是 [格式转换] → [用户处理器] → [SilenceSkipping] → [Sonic]，
 * 且 offload 模式会整条绕过，所以调用方必须显式关闭 offload（见 PlayerHolder /
 * CrossfadeEngine 的 setAudioOffloadSupportProvider）。
 *
 * ## 增益平滑
 * 淡化 gain 由主线程每 16ms 更新，块内线性过渡、块尾到位（交接要跟手）。
 * 响度 baseGain 不能这么干：未缓存曲先以 1f 播放、后台分析几秒后才下发增益
 * （常见 -4~-8dB），块内到位等于几十毫秒内音量骤降，听感就是「播几秒突然变小」。
 * 所以 baseGain 单独按 [BaseGainSlew] 限速（dB/秒）在多个 buffer 间渐变到目标，
 * 分析完成只是开始缓慢靠拢，不再突变。切歌/seek 的 flush 仍直接对齐目标
 * （新曲从正确音量起播，不从上一首的增益慢慢爬）。
 */
@UnstableApi
class GainAudioProcessor : BaseAudioProcessor() {

    /** 交叉淡化增益，主线程写：0f 静音 / 1f 原音量 */
    @Volatile
    var gain: Float = 1f

    /**
     * 响度归一化基础增益（与淡化增益相乘）：1f 不调整，最高约 +6dB。
     * 主、次播放器各一份，分别对应当前曲与下一曲，交接前后音量一致。
     */
    @Volatile
    var baseGain: Float = 1f
        set(value) { field = value.coerceIn(0.1f, 2.5f) }

    /** 当前有效增益 = 淡化 × 基础 */
    val effectiveGain: Float get() = (gain * baseGain).coerceIn(0f, 2.5f)

    /** 诊断用：最近一次配置的输入格式描述 */
    @Volatile
    var lastConfig: String = "未配置"
        private set

    /** 诊断用：累计处理样本数（音频线程写，主线程读） */
    val statFrames = AtomicLong()

    /** 诊断用：配置次数 */
    val statConfigured = AtomicLong()

    /** 诊断用：最近一次实际处理音频样本的时刻（交接时判断主播放器是否真的出声） */
    @Volatile
    var lastQueueAtMs: Long = 0L
        private set

    /** 音频线程私有：上一帧实际应用的淡化增益 */
    private var appliedFadeGain = 1f

    /** 音频线程私有：上一帧实际应用的响度基础增益（限速渐变中） */
    private var appliedBaseGain = 1f

    private var sampleRate = 0
    private var channelCount = 0
    private var encoding = C.ENCODING_INVALID

    /** 立即生效（静音 / 复位 / 启动前调用），跳过块内平滑 */
    fun snapTo(value: Float) {
        gain = value.coerceIn(0f, 1f)
        appliedFadeGain = gain
        appliedBaseGain = baseGain
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        encoding = inputAudioFormat.encoding
        lastConfig = inputAudioFormat.sampleRate.toString() + "Hz " +
            inputAudioFormat.channelCount + "ch " + encodingName(encoding)
        statConfigured.incrementAndGet()
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        // 新格式开始时就对齐到当前目标，避免配置后第一帧沿用旧增益。
        appliedFadeGain = gain
        appliedBaseGain = baseGain
        // 必须返回「新对象」：isActive() 判定的是
        // pendingOutputAudioFormat != AudioFormat.NOT_SET，返回同值新对象才会被
        // 判定为活跃；值保持不变表示只改数据、不改音频格式。
        return AudioProcessor.AudioFormat(
            inputAudioFormat.sampleRate,
            inputAudioFormat.channelCount,
            inputAudioFormat.encoding,
        )
    }

    override fun onFlush() {
        // seek / 换轨会触发 flush。这里必须同步到当前目标，不能回到 1f，
        // 否则静音中的次级会漏出约一个 buffer 的声音。响度增益也直接对齐：
        // 新曲/新位置从目标音量起播，限速渐变只用于曲中分析完成那一次下发。
        appliedFadeGain = gain
        appliedBaseGain = baseGain
    }

    override fun onReset() {
        appliedFadeGain = gain
        appliedBaseGain = baseGain
        encoding = C.ENCODING_INVALID
        lastConfig = "未配置"
        statFrames.set(0)
        statConfigured.set(0)
    }

    override fun onQueueEndOfStream() {
        // 没有需要凑整的残留样本
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val fadeTarget = gain
        val baseTarget = baseGain
        val out = replaceOutputBuffer(remaining)
        // 直通快路径（1.4.30 省电）：增益恒 1 且已到位时原样拷贝，
        // 不逐样本缩放。多数时间（无淡化、响度归一化未调增益）走这里，
        // 音频线程少一轮全样本浮点运算。
        if (fadeTarget == 1f && baseTarget == 1f && appliedFadeGain == 1f && appliedBaseGain == 1f) {
            out.put(inputBuffer)
            out.flip()
            statFrames.addAndGet((remaining / 2).toLong())
            lastQueueAtMs = android.os.SystemClock.elapsedRealtime()
            return
        }
        // 输入/输出 buffer 均为 nativeOrder（Android 上是 little-endian）
        inputBuffer.order(ByteOrder.nativeOrder())

        val bytesPerSample = when (encoding) {
            C.ENCODING_PCM_8BIT -> 1
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> 0
        }

        if (bytesPerSample == 0) {
            // 压缩码流 / 大端 PCM / 未知编码：原样放行，绝不改动字节，避免破音。
            out.put(inputBuffer)
            out.flip()
            lastQueueAtMs = android.os.SystemClock.elapsedRealtime()
            return
        }

        val samples = remaining / bytesPerSample
        // 本块时长决定响度增益最多能走多少 dB；淡化增益仍块内到位。
        val frames = if (channelCount > 0) samples / channelCount else samples
        val bufferSeconds = if (sampleRate > 0) frames.toDouble() / sampleRate else 0.0
        val startFade = appliedFadeGain
        val startBase = appliedBaseGain
        val endBase = BaseGainSlew.advance(startBase, baseTarget, bufferSeconds)
        val fadeDelta = fadeTarget - startFade
        val baseDelta = endBase - startBase
        val denom = if (samples > 1) (samples - 1).toFloat() else 1f

        for (i in 0 until samples) {
            val t = if (samples > 1) i.toFloat() / denom else 1f
            val g = ((startFade + fadeDelta * t) * (startBase + baseDelta * t)).coerceIn(0f, 2.5f)
            when (encoding) {
                C.ENCODING_PCM_8BIT -> {
                    val v = inputBuffer.get().toInt() and 0xFF
                    val scaled = 128 + ((v - 128) * g).toInt()
                    out.put(scaled.coerceIn(0, 255).toByte())
                }
                C.ENCODING_PCM_16BIT -> {
                    val v = inputBuffer.short.toInt()
                    out.putShort((v * g).toInt().coerceIn(-32768, 32767).toShort())
                }
                C.ENCODING_PCM_24BIT -> {
                    val b0 = inputBuffer.get().toInt() and 0xFF
                    val b1 = inputBuffer.get().toInt() and 0xFF
                    val b2 = inputBuffer.get().toInt() and 0xFF
                    var v = b0 or (b1 shl 8) or (b2 shl 16)
                    if (v and 0x800000 != 0) v = v or (-0x1000000) // 24bit 符号扩展
                    val s = (v * g).toInt().coerceIn(-8388608, 8388607)
                    out.put((s and 0xFF).toByte())
                    out.put(((s shr 8) and 0xFF).toByte())
                    out.put(((s shr 16) and 0xFF).toByte())
                }
                C.ENCODING_PCM_32BIT -> {
                    val v = inputBuffer.int.toDouble()
                    val scaled = (v * g).toLong()
                        .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
                    out.putInt(scaled.toInt())
                }
                C.ENCODING_PCM_FLOAT -> {
                    out.putFloat(inputBuffer.float * g)
                }
            }
        }
        // 尾部不足一个样本的字节原样带走（正常链路不会出现，保险起见）
        val tail = remaining - samples * bytesPerSample
        for (i in 0 until tail) out.put(inputBuffer.get())
        appliedFadeGain = fadeTarget
        appliedBaseGain = endBase
        out.flip()
        statFrames.addAndGet(samples.toLong())
        lastQueueAtMs = android.os.SystemClock.elapsedRealtime()
    }

    private fun encodingName(e: Int): String = when (e) {
        C.ENCODING_PCM_8BIT -> "8bit"
        C.ENCODING_PCM_16BIT -> "16bit"
        C.ENCODING_PCM_24BIT -> "24bit"
        C.ENCODING_PCM_32BIT -> "32bit"
        C.ENCODING_PCM_FLOAT -> "float"
        C.ENCODING_PCM_16BIT_BIG_ENDIAN -> "16bit-be(直通)"
        C.ENCODING_PCM_24BIT_BIG_ENDIAN -> "24bit-be(直通)"
        C.ENCODING_PCM_32BIT_BIG_ENDIAN -> "32bit-be(直通)"
        else -> "enc=$e(直通)"
    }
}

/**
 * 响度基础增益限速渐变（纯逻辑，可单测）：在 dB 域按固定速率靠拢目标。
 * 2dB/秒：-6dB 的分析结果约 3 秒平滑到位，听不出台阶；
 * 淡化增益不走这里，交接仍块内到位。
 */
object BaseGainSlew {
    const val MAX_DB_PER_SECOND = 2.0

    fun advance(current: Float, target: Float, bufferSeconds: Double): Float {
        if (current == target || bufferSeconds <= 0.0) return if (bufferSeconds <= 0.0) current else target
        val curDb = 20.0 * kotlin.math.log10(current.coerceAtLeast(1e-4f).toDouble())
        val tgtDb = 20.0 * kotlin.math.log10(target.coerceAtLeast(1e-4f).toDouble())
        val maxStep = MAX_DB_PER_SECOND * bufferSeconds
        val nextDb = when {
            tgtDb > curDb + maxStep -> curDb + maxStep
            tgtDb < curDb - maxStep -> curDb - maxStep
            else -> tgtDb
        }
        return Math.pow(10.0, nextDb / 20.0).toFloat()
    }
}
