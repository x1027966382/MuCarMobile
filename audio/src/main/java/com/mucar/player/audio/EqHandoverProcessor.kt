package com.mucar.player.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp

/**
 * EQ 交接处理器：智能混音时低频与高频分开渐变（低频先换、高频后换）。
 *
 * 分频用最简的一阶低通（截止约 180Hz）：
 * ```
 * low  = onePole(x)
 * high = x - low
 * out  = low * lowGain + high * highGain
 * ```
 * 一阶分频的相位特性在 lowGain == highGain 时严格互补（out == x），
 * 所以非混音期间（两增益都为 1）对音质零影响，可以常驻链路。
 * 混音期间两路播放器各挂一个：当前曲 lowGain 先降、highGain 后降，
 * 下一首反之，避免两首歌的底鼓/贝斯同时响造成浑浊。
 *
 * 只处理 PCM16 / float（本 App 输出链强制 int16，float 为保险）；
 * 其它编码原样放行，绝不改动字节。增益在 buffer 内线性平滑，防咔哒声。
 */
@UnstableApi
class EqHandoverProcessor : BaseAudioProcessor() {

    @Volatile
    var lowGain: Float = 1f

    @Volatile
    var highGain: Float = 1f

    /** 立即复位到直通（混音结束 / 取消 / 启动前） */
    fun snapToBypass() {
        lowGain = 1f
        highGain = 1f
        appliedLow = 1f
        appliedHigh = 1f
    }

    private var encoding = C.ENCODING_INVALID
    private var channelCount = 2
    private var alpha = 0.02

    // 音频线程私有：每声道低通状态 + 上一帧实际增益
    private var lpState = DoubleArray(2)
    private var appliedLow = 1f
    private var appliedHigh = 1f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        encoding = inputAudioFormat.encoding
        channelCount = inputAudioFormat.channelCount.coerceAtLeast(1)
        if (lpState.size < channelCount) lpState = DoubleArray(channelCount)
        alpha = 1.0 - exp(-2.0 * Math.PI * CUTOFF_HZ / inputAudioFormat.sampleRate)
        appliedLow = lowGain
        appliedHigh = highGain
        return AudioProcessor.AudioFormat(
            inputAudioFormat.sampleRate,
            inputAudioFormat.channelCount,
            inputAudioFormat.encoding,
        )
    }

    override fun onFlush() {
        // seek/换轨后低通状态清零，避免上一首的低频残响串进来
        lpState.fill(0.0)
        appliedLow = lowGain
        appliedHigh = highGain
    }

    override fun onReset() {
        lpState.fill(0.0)
        encoding = C.ENCODING_INVALID
        appliedLow = lowGain
        appliedHigh = highGain
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        val out = replaceOutputBuffer(remaining)
        inputBuffer.order(ByteOrder.nativeOrder())

        val targetLow = lowGain.coerceIn(0f, 1f)
        val targetHigh = highGain.coerceIn(0f, 1f)
        // 直通快路径：增益都为 1 且已到位，原样拷贝（常驻零开销）
        if (targetLow == 1f && targetHigh == 1f && appliedLow == 1f && appliedHigh == 1f) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        when (encoding) {
            C.ENCODING_PCM_16BIT -> process16(inputBuffer, out, targetLow, targetHigh)
            C.ENCODING_PCM_FLOAT -> processFloat(inputBuffer, out, targetLow, targetHigh)
            else -> out.put(inputBuffer) // 未知编码原样放行
        }
        appliedLow = targetLow
        appliedHigh = targetHigh
        out.flip()
    }

    private fun process16(input: ByteBuffer, out: ByteBuffer, tLow: Float, tHigh: Float) {
        val frames = input.remaining() / (2 * channelCount)
        val denom = if (frames > 1) (frames - 1).toFloat() else 1f
        for (f in 0 until frames) {
            val k = if (frames > 1) f / denom else 1f
            val gl = appliedLow + (tLow - appliedLow) * k
            val gh = appliedHigh + (tHigh - appliedHigh) * k
            for (ch in 0 until channelCount) {
                val x = input.short.toDouble() / 32768.0
                lpState[ch] += alpha * (x - lpState[ch])
                val low = lpState[ch]
                val y = low * gl + (x - low) * gh
                out.putShort((y * 32767.0).toInt().coerceIn(-32768, 32767).toShort())
            }
        }
        // 尾部不足一帧的字节原样带走
        while (input.hasRemaining()) out.put(input.get())
    }

    private fun processFloat(input: ByteBuffer, out: ByteBuffer, tLow: Float, tHigh: Float) {
        val frames = input.remaining() / (4 * channelCount)
        val denom = if (frames > 1) (frames - 1).toFloat() else 1f
        for (f in 0 until frames) {
            val k = if (frames > 1) f / denom else 1f
            val gl = appliedLow + (tLow - appliedLow) * k
            val gh = appliedHigh + (tHigh - appliedHigh) * k
            for (ch in 0 until channelCount) {
                val x = input.float.toDouble()
                lpState[ch] += alpha * (x - lpState[ch])
                val low = lpState[ch]
                out.putFloat((low * gl + (x - low) * gh).toFloat())
            }
        }
        while (input.hasRemaining()) out.put(input.get())
    }

    companion object {
        private const val CUTOFF_HZ = 180.0
    }
}
