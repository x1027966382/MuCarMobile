package com.mucar.player.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 「重低音拉满」PCM 处理器：挂在处理器链尾（增益之后、AudioTrack 之前），
 * 是全链最后一个能保证生效的位置——系统/厂商音效在输出混音层再怎么叠，
 * 送进去的信号已经是低频拉满且峰值受控的，不会被系统 EQ 的默认曲线压回去。
 *
 * 关闭时整段拷贝直通（省电快路径）；开启时 int16/float 逐帧走 [BassMaxDsp]，
 * 其它编码原样放行绝不改字节。开关切换不重建播放器，下一 buffer 即生效；
 * DSP 状态在关闭期间保留，重新开启无爆音（限幅包络会自然跟上）。
 */
@UnstableApi
class BassMaxAudioProcessor : BaseAudioProcessor() {

    @Volatile
    var enabled: Boolean = false

    private val dsp = BassMaxDsp()
    private var encoding = C.ENCODING_INVALID
    private var channelCount = 0
    private var scratch = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        encoding = inputAudioFormat.encoding
        channelCount = inputAudioFormat.channelCount
        dsp.configure(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        return AudioProcessor.AudioFormat(
            inputAudioFormat.sampleRate,
            inputAudioFormat.channelCount,
            inputAudioFormat.encoding,
        )
    }

    override fun onFlush() {
        // seek/换轨清状态，避免上一首的低频尾巴串到下一首开头
        dsp.reset()
    }

    override fun onReset() {
        dsp.reset()
        encoding = C.ENCODING_INVALID
        channelCount = 0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        val out = replaceOutputBuffer(remaining)
        val bytesPerSample = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_FLOAT -> 4
            else -> 0
        }
        if (!enabled || bytesPerSample == 0 || channelCount <= 0) {
            out.put(inputBuffer)
            out.flip()
            return
        }
        inputBuffer.order(ByteOrder.nativeOrder())
        val samples = remaining / bytesPerSample
        if (scratch.size < samples) scratch = FloatArray(samples)
        when (encoding) {
            C.ENCODING_PCM_16BIT -> for (i in 0 until samples) {
                scratch[i] = inputBuffer.short / 32768f
            }
            else -> for (i in 0 until samples) {
                scratch[i] = inputBuffer.float
            }
        }
        dsp.process(scratch, samples / channelCount)
        when (encoding) {
            C.ENCODING_PCM_16BIT -> for (i in 0 until samples) {
                out.putShort(
                    (scratch[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                )
            }
            else -> for (i in 0 until samples) out.putFloat(scratch[i])
        }
        val tail = remaining - samples * bytesPerSample
        for (i in 0 until tail) out.put(inputBuffer.get())
        out.flip()
    }
}
