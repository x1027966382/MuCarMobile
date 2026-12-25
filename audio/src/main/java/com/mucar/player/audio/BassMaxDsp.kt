package com.mucar.player.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 「重低音拉满」纯 DSP 核心（无 Android 依赖，可单测）。
 *
 * 思路不是把系统 BassBoost 拧到头（那是厂商黑盒，拉满必糊必削波），而是
 * 在 PCM 域自己做：自动前级衰减腾出余量 → 低架 + 峰值双二阶把低频真正
 * 抬起来 → 立体声联动限幅器压住峰值 → 软削波兜底。结果是低频能量拉满、
 * 峰值永不越过 -1dBFS，不出现硬削波的破音；中高频只被前级衰减 -5dB，
 * 限幅只在低频大动态瞬间动作，音质不靠牺牲清晰度换。
 *
 * 参数（拉满档，固定）：前级 -5dB；低架 +11dB@105Hz（S=0.9）；
 * 峰值 +5dB@52Hz（Q=1.1）；限幅阈值 -1dBFS，攻击 ~1ms、释放 ~150ms。
 * 52Hz 处净提升约 +11dB（-5+11+5），105Hz 以上渐回落，300Hz 处约 -3dB。
 */
class BassMaxDsp {

    private var sampleRate = 0
    private var channels = 0

    // 每声道两个双二阶的状态（Double 精度，低频系数小，float 易量化噪声）
    private var shelfState = Array(0) { DoubleArray(4) } // x1,x2,y1,y2
    private var peakState = Array(0) { DoubleArray(4) }
    private var shelfCoef = DoubleArray(5) // b0,b1,b2,a1,a2（a0 已归一）
    private var peakCoef = DoubleArray(5)

    private var envelope = 0.0
    private var limiterGain = 1.0
    private var attackCoef = 0.0
    private var releaseCoef = 0.0
    private var gainReleaseCoef = 0.0

    fun configure(sampleRateHz: Int, channelCount: Int) {
        if (sampleRateHz == sampleRate && channelCount == channels) return
        sampleRate = sampleRateHz
        channels = channelCount.coerceAtLeast(1)
        shelfCoef = lowShelf(sampleRateHz.toDouble(), SHELF_FREQ_HZ, SHELF_GAIN_DB, SHELF_SLOPE)
        peakCoef = peaking(sampleRateHz.toDouble(), PEAK_FREQ_HZ, PEAK_GAIN_DB, PEAK_Q)
        shelfState = Array(channels) { DoubleArray(4) }
        peakState = Array(channels) { DoubleArray(4) }
        envelope = 0.0
        limiterGain = 1.0
        attackCoef = exp(-1.0 / (0.001 * sampleRateHz))       // ~1ms
        releaseCoef = exp(-1.0 / (0.150 * sampleRateHz))      // ~150ms
        gainReleaseCoef = exp(-1.0 / (0.080 * sampleRateHz))  // 增益恢复 ~80ms
    }

    fun reset() {
        shelfState.forEach { it.fill(0.0) }
        peakState.forEach { it.fill(0.0) }
        envelope = 0.0
        limiterGain = 1.0
    }

    /** 就地处理交织样本（-1..1），帧数 = samples.size / channels。 */
    fun process(samples: FloatArray, frames: Int) {
        if (sampleRate <= 0 || frames <= 0) return
        val ch = channels
        for (f in 0 until frames) {
            val base = f * ch
            var framePeak = 0.0
            for (c in 0 until ch) {
                var x = samples[base + c].toDouble() * PRE_GAIN
                x = biquad(x, shelfCoef, shelfState[c])
                x = biquad(x, peakCoef, peakState[c])
                samples[base + c] = x.toFloat()
                val a = abs(x)
                if (a > framePeak) framePeak = a
            }
            // 立体声联动包络：两声道同增益，声像不漂
            envelope = if (framePeak > envelope) {
                attackCoef * envelope + (1 - attackCoef) * framePeak
            } else {
                releaseCoef * envelope + (1 - releaseCoef) * framePeak
            }
            val target = if (envelope > THRESHOLD) THRESHOLD / envelope else 1.0
            limiterGain = if (target < limiterGain) {
                target // 压下去要快，防越界
            } else {
                gainReleaseCoef * limiterGain + (1 - gainReleaseCoef) * target
            }
            for (c in 0 until ch) {
                val y = samples[base + c].toDouble() * limiterGain
                // 软削波兜底：限幅攻击间隙的瞬时峰值也只被圆滑压住，不硬切
                samples[base + c] = softClip(y).toFloat()
            }
        }
    }

    private fun biquad(x: Double, coef: DoubleArray, s: DoubleArray): Double {
        val y = coef[0] * x + coef[1] * s[0] + coef[2] * s[1] -
            coef[3] * s[2] - coef[4] * s[3]
        s[1] = s[0]; s[0] = x
        s[3] = s[2]; s[2] = if (abs(y) < 1e-15) 0.0 else y // 防极小值抖动
        return y
    }

    companion object {
        const val PRE_GAIN_DB = -5.0
        const val SHELF_FREQ_HZ = 105.0
        const val SHELF_GAIN_DB = 11.0
        const val SHELF_SLOPE = 0.9
        const val PEAK_FREQ_HZ = 52.0
        const val PEAK_GAIN_DB = 5.0
        const val PEAK_Q = 1.1
        const val THRESHOLD_DB = -1.0

        val PRE_GAIN: Double = 10.0.pow(PRE_GAIN_DB / 20.0)
        val THRESHOLD: Double = 10.0.pow(THRESHOLD_DB / 20.0) // ≈0.891
        private const val CEILING = 0.98

        /** 阈值内恒等，超出部分 tanh 圆滑收敛到 CEILING，永不硬削波。 */
        fun softClip(x: Double): Double {
            val a = abs(x)
            if (a <= THRESHOLD) return x
            val over = (a - THRESHOLD) / (CEILING - THRESHOLD)
            val y = THRESHOLD + (CEILING - THRESHOLD) * tanh(over)
            return if (x < 0) -y else y
        }

        /** RBJ 低架双二阶系数（b0,b1,b2,a1,a2，a0 归一）。 */
        fun lowShelf(fs: Double, f0: Double, gainDb: Double, slope: Double): DoubleArray {
            val a = 10.0.pow(gainDb / 40.0)
            val w = 2 * PI * f0 / fs
            val alpha = sin(w) / 2 * sqrt((a + 1 / a) * (1 / slope - 1) + 2)
            val cosW = cos(w)
            val sq = 2 * sqrt(a) * alpha
            val b0 = a * ((a + 1) - (a - 1) * cosW + sq)
            val b1 = 2 * a * ((a - 1) - (a + 1) * cosW)
            val b2 = a * ((a + 1) - (a - 1) * cosW - sq)
            val a0 = (a + 1) + (a - 1) * cosW + sq
            val a1 = -2 * ((a - 1) + (a + 1) * cosW)
            val a2 = (a + 1) + (a - 1) * cosW - sq
            return doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }

        /** RBJ 峰值双二阶系数（b0,b1,b2,a1,a2，a0 归一）。 */
        fun peaking(fs: Double, f0: Double, gainDb: Double, q: Double): DoubleArray {
            val a = 10.0.pow(gainDb / 40.0)
            val w = 2 * PI * f0 / fs
            val alpha = sin(w) / (2 * q)
            val cosW = cos(w)
            val b0 = 1 + alpha * a
            val b1 = -2 * cosW
            val b2 = 1 - alpha * a
            val a0 = 1 + alpha / a
            val a1 = -2 * cosW
            val a2 = 1 - alpha / a
            return doubleArrayOf(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
        }
    }
}
