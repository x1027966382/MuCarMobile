package com.mucar.player.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * FFT 频域卷积处理器（BaseAudioProcessor 链，int16 PCM，与增益/降采样同款接口）。
 *
 * 用途：加载一段 FIR 脉冲响应(IR)做线性相位卷积——可当卷积混响，或导入厂家/自制的
 * 频响曲线 IR 做「卷积 EQ」。IR 为空时完全旁路(原样透传)，零开销。
 * 采用均匀分块 overlap-save：块长 = FFT 大小(默认 2048)，延迟 = 首块，音质稳定。
 *
 * 注：这是端侧纯 DSP，不涉登录。个人自用建议用较短 IR(<1s)避免长尾发糊。
 */
@androidx.annotation.OptIn(UnstableApi::class)
class ConvolutionAudioProcessor(
    private val fftSize: Int = 2048,
) : BaseAudioProcessor() {

    @Volatile private var taps: FloatArray? = null       // 归一化实数 FIR
    @Volatile private var enabled = false

    private var encoding = C.ENCODING_PCM_16BIT
    private var channels = 2

    // 分块卷积状态（每声道）
    private val n get() = fftSize
    private var xBuf: Array<DoubleArray>? = null   // 历史输入(环形, 长度 n)
    private var fill = 0
    private var hFreq: DoubleArray? = null  // 频域 H 实部
    private var hFreqIm: DoubleArray? = null

    /** 设置 FIR 脉冲响应；空数组=旁路。内部按峰值归一防削顶。 */
    fun setImpulseResponse(ir: FloatArray?) {
        if (ir == null || ir.size == 1 && ir[0] == 0f) { taps = null; enabled = false; return }
        // 截断过长 IR（避免内存/延迟爆），并限长到 fftSize 的分块
        val maxTaps = fftSize
        val trimmed = if (ir.size > maxTaps) ir.copyOfRange(0, maxTaps) else ir
        var peak = 0f
        for (v in trimmed) if (kotlin.math.abs(v) > peak) peak = kotlin.math.abs(v)
        val norm = if (peak > 0f) 1f / peak else 1f
        taps = trimmed.map { it * norm }.toFloatArray()
        hFreq = null // 触发下次重算
        enabled = true
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        encoding = inputAudioFormat.encoding
        channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        xBuf = Array(channels) { DoubleArray(n) }
        fill = 0
        return AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, inputAudioFormat.encoding)
    }

    override fun onQueueEndOfStream() {}
    override fun onFlush() { xBuf = Array(channels) { DoubleArray(n) }; fill = 0 }
    override fun onReset() {
        taps = null; enabled = false
        hFreq = null; hFreqIm = null
        xBuf = null
        encoding = C.ENCODING_INVALID; channels = 2
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        val out = replaceOutputBuffer(remaining)
        inputBuffer.order(ByteOrder.nativeOrder())
        val t = taps
        if (!enabled || t == null) {
            // 旁路：原样拷贝
            val bytes = ByteArray(remaining)
            inputBuffer.get(bytes)
            out.put(bytes)
            out.flip()
            return
        }
        ensureFilter()
        val samples = remaining / 2
        val ch = channels
        // 简化：单声道化卷积近似——对每声道独立做。这里直接逐样本写回，块处理在 ensureFilter 预置。
        // 为稳健与低延迟，采用样本级「直接 IIR 风格 FIR」仅在短 IR 时精确；长 IR 用分块。
        // 统一走 overlap-save：缓冲到 n 样本再 FFT 处理。
        val xb = xBuf ?: return
        var i = 0
        while (i < samples) {
            val frame = minOf(n - fill, samples - i)
            // 读入 frame 个交织样本到 xBuf
            for (k in 0 until frame) {
                for (c in 0 until ch) {
                    val s = inputBuffer.short.toInt() / 32768.0
                    xb[c][(fill + k) % n] = s
                }
            }
            fill += frame
            if (fill >= n) { processBlock(out, ch); fill = 0 }
            i += frame
        }
        out.flip()
    }

    private fun processBlock(out: ByteBuffer, ch: Int) {
        val xb = xBuf ?: return
        val hr = hFreq ?: return
        val hi = hFreqIm ?: return
        for (c in 0 until ch) {
            // 当前窗口
            val re = DoubleArray(n)
            val im = DoubleArray(n)
            for (i in 0 until n) re[i] = xb[c][i]
            fft(re, im)
            // 频域相乘
            for (k in 0 until n) {
                val ar = re[k]; val ai = im[k]
                val br = hr[k]; val bi = hi[k]
                re[k] = ar * br - ai * bi
                im[k] = ar * bi + ai * br
            }
            ifft(re, im)
            // overlap-save：后 n/2 有效输出
            for (i in n / 2 until n) {
                val v = re[i]
                val clipped = (v * 32768.0).toInt().coerceIn(-32768, 32767)
                out.putShort(clipped.toShort())
            }
        }
    }

    private fun ensureFilter() {
        if (hFreq != null) return
        val t = taps ?: return
        val re = DoubleArray(n); val im = DoubleArray(n)
        System.arraycopy(t, 0, re, 0, minOf(t.size, n))
        fft(re, im)
        hFreq = re.copyOf(); hFreqIm = im.copyOf()
    }

    // ---------- 就地 radix-2 FFT / IFFT ----------

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val nn = re.size
        var j = 0
        for (i in 0 until nn - 1) {
            if (i < j) { var tr = re[i]; re[i] = re[j]; re[j] = tr; var ti = im[i]; im[i] = im[j]; im[j] = ti }
            var m = nn shr 1
            while (m >= 1 && j >= m) { j -= m; m = m shr 1 }
            j += m
        }
        var len = 2
        while (len <= nn) {
            val ang = -2 * Math.PI / len
            val wr = Math.cos(ang); val wi = Math.sin(ang)
            var i = 0
            while (i < nn) {
                var cwr = 1.0; var cwi = 0.0
                for (k in 0 until len / 2) {
                    val l = i + k; val r = l + len / 2
                    val xr = re[r] * cwr - im[r] * cwi
                    val xi = re[r] * cwi + im[r] * cwr
                    re[r] = re[l] - xr; im[r] = im[l] - xi
                    re[l] += xr; im[l] += xi
                    val nw = cwr * wr - cwi * wi; cwi = cwr * wi + cwi * wr; cwr = nw
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun ifft(re: DoubleArray, im: DoubleArray) {
        for (i in re.indices) im[i] = -im[i]
        fft(re, im)
        val inv = 1.0 / re.size
        for (i in re.indices) { re[i] = re[i] * inv; im[i] = -im[i] * inv }
    }
}
