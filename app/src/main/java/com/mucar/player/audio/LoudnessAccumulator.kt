package com.mucar.player.audio

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.tan

/**
 * BS.1770 响度的流式累加器（纯 Kotlin，可单测）。
 *
 * 旧实现把整首歌解码进两个 `ArrayList<Short>`：每个样本都要装箱成 Short 对象，
 * 4 分钟立体声就是上千万个对象 + 两条引用数组，直接把 256MB 堆吃满，
 * 最后连 binder 线程分配 40 字节都失败、整进程 OOM 崩溃（2026-12-22 真机日志）。
 *
 * 这里逐帧喂入、只保留 100ms 子块的平方和：
 * - K-weighting 滤波器状态每声道 8 个 Double；
 * - 400ms 门限块（75% 重叠）与 3s 短时块各存一个 Double，
 *   5 分钟约 3000 + 3000 个 Double，内存占用恒定在几十 KB，与歌曲长度无关。
 */
class LoudnessAccumulator(
    val sampleRate: Int,
    channels: Int,
) {
    data class Result(
        val integratedLufs: Double,
        val truePeakDbfs: Double,
        val lra: Double,
        val frames: Long,
        val blockCount: Int,
    )

    /** 实际参与测量的声道数：单声道 1、其余取前两声道（L/R）。 */
    val channels: Int = channels.coerceIn(1, 2)

    private val hopFrames: Int = (sampleRate / 10).coerceAtLeast(1) // 100ms
    private val filters = Array(this.channels) { KWeighting(sampleRate) }

    private var subblockSum = 0.0
    private var subblockFrames = 0
    private var subblocksDone = 0L

    // 最近 4 个 100ms 子块 -> 400ms 门限块；最近 30 个 -> 3s 短时块（LRA 用）
    private val ring400 = DoubleArray(4)
    private val ring3s = DoubleArray(30)
    private var ring3sSum = 0.0

    private var blocks = DoubleArray(1024)
    private var blockCount = 0
    private var shortTerm = DoubleArray(1024)
    private var shortTermCount = 0

    private var peak = 0.0

    var frames: Long = 0L
        private set

    /** 记录原始样本峰值（降采样平均会压低峰值，解码层逐帧调用这个）。 */
    fun observePeak(normalizedAbs: Double) {
        if (normalizedAbs > peak) peak = normalizedAbs
    }

    /**
     * 喂入一帧归一化样本（-1..1）。单声道只看 [left]；
     * 单声道不能复制成双声道，否则响度虚高 3dB。
     */
    fun addFrame(left: Double, right: Double) {
        observePeak(abs(left))
        var z = filters[0].process(left).let { it * it }
        if (channels > 1) {
            observePeak(abs(right))
            z += filters[1].process(right).let { it * it }
        }
        subblockSum += z
        frames++
        if (++subblockFrames >= hopFrames) finishSubblock()
    }

    private fun finishSubblock() {
        val idx = (subblocksDone % 4).toInt()
        ring400[idx] = subblockSum
        val idx3 = (subblocksDone % 30).toInt()
        ring3sSum += subblockSum - ring3s[idx3]
        ring3s[idx3] = subblockSum
        subblocksDone++
        subblockSum = 0.0
        subblockFrames = 0

        if (subblocksDone >= 4) {
            var sum = 0.0
            for (v in ring400) sum += v
            blocks = append(blocks, blockCount, sum / (hopFrames * 4.0))
            blockCount++
        }
        if (subblocksDone >= 30) {
            shortTerm = append(shortTerm, shortTermCount, ring3sSum / (hopFrames * 30.0))
            shortTermCount++
        }
    }

    private fun append(array: DoubleArray, count: Int, value: Double): DoubleArray {
        val out = if (count >= array.size) array.copyOf(array.size * 2) else array
        out[count] = value
        return out
    }

    /** 收尾：绝对门 -70 LUFS -> 相对门 -10 LU -> 综合响度。无有效块返回 null。 */
    fun finish(): Result? {
        if (blockCount == 0) return null
        val absThreshold = dbToZ(-70.0)
        var absSum = 0.0
        var absCount = 0
        for (i in 0 until blockCount) {
            val z = blocks[i]
            if (z > absThreshold) {
                absSum += z
                absCount++
            }
        }
        if (absCount == 0) return null

        val ungated = zToLufs(absSum / absCount)
        val relThreshold = dbToZ(ungated - 10.0)
        var relSum = 0.0
        var relCount = 0
        for (i in 0 until blockCount) {
            val z = blocks[i]
            if (z > absThreshold && z > relThreshold) {
                relSum += z
                relCount++
            }
        }
        val integrated = if (relCount > 0) zToLufs(relSum / relCount) else ungated
        val peakDb = 20.0 * log10(max(peak, 1e-9))
        return Result(integrated, peakDb, loudnessRange(), frames, blockCount)
    }

    /** LRA：3s 短时响度过绝对门 -70 与相对门 -20 后，10/95 百分位差。 */
    private fun loudnessRange(): Double {
        if (shortTermCount < 20) return 0.0
        val absThreshold = dbToZ(-70.0)
        var sum = 0.0
        var count = 0
        for (i in 0 until shortTermCount) {
            val z = shortTerm[i]
            if (z > absThreshold) {
                sum += z
                count++
            }
        }
        if (count < 20) return 0.0
        val relThreshold = dbToZ(zToLufs(sum / count) - 20.0)
        val gated = DoubleArray(count)
        var n = 0
        for (i in 0 until shortTermCount) {
            val z = shortTerm[i]
            if (z > absThreshold && z > relThreshold) gated[n++] = z
        }
        if (n < 20) return 0.0
        val sorted = gated.copyOf(n).sortedArray()
        val lo = sorted[(n * 0.10).toInt().coerceIn(0, n - 1)]
        val hi = sorted[(n * 0.95).toInt().coerceIn(0, n - 1)]
        return max(0.0, 10.0 * log10(max(hi, 1e-12)) - 10.0 * log10(max(lo, 1e-12)))
    }

    private fun dbToZ(db: Double): Double = 10.0.pow((db + 0.691) / 10.0)
    private fun zToLufs(z: Double): Double = -0.691 + 10.0 * log10(max(z, 1e-12))

    /**
     * K-weighting 两级 biquad（ITU-R BS.1770-4）：
     * Stage1 高频搁架预滤波 + Stage2 RLB 高通，系数按采样率双线性变换。
     */
    private class KWeighting(sampleRate: Int) {
        private val b0s1: Double
        private val b1s1: Double
        private val b2s1: Double
        private val a1s1: Double
        private val a2s1: Double
        private val b0s2: Double
        private val b1s2: Double
        private val b2s2: Double
        private val a1s2: Double
        private val a2s2: Double

        private var x1a = 0.0
        private var x2a = 0.0
        private var y1a = 0.0
        private var y2a = 0.0
        private var x1b = 0.0
        private var x2b = 0.0
        private var y1b = 0.0
        private var y2b = 0.0

        init {
            val fs = sampleRate.toDouble()
            // Stage1 shelf: f0=1681.97Hz, G=+3.9998dB, Q=0.70718
            val k1 = tan(Math.PI * 1681.974450955533 / fs)
            val vh = 10.0.pow(3.999843853973347 / 20.0)
            val vb = vh.pow(0.4996667741545416)
            val q1 = 0.7071752369554196
            val a01 = 1.0 + k1 / q1 + k1 * k1
            b0s1 = (vh + vb * k1 / q1 + k1 * k1) / a01
            b1s1 = 2.0 * (k1 * k1 - vh) / a01
            b2s1 = (vh - vb * k1 / q1 + k1 * k1) / a01
            a1s1 = 2.0 * (k1 * k1 - 1.0) / a01
            a2s1 = (1.0 - k1 / q1 + k1 * k1) / a01
            // Stage2 RLB high-pass: f0=38.135Hz, Q=0.50033
            val k2 = tan(Math.PI * 38.13547087602444 / fs)
            val q2 = 0.5003270373238773
            val a02 = 1.0 + k2 / q2 + k2 * k2
            b0s2 = 1.0 / a02
            b1s2 = -2.0 / a02
            b2s2 = 1.0 / a02
            a1s2 = 2.0 * (k2 * k2 - 1.0) / a02
            a2s2 = (1.0 - k2 / q2 + k2 * k2) / a02
        }

        fun process(x: Double): Double {
            val y = b0s1 * x + b1s1 * x1a + b2s1 * x2a - a1s1 * y1a - a2s1 * y2a
            x2a = x1a
            x1a = x
            y2a = y1a
            y1a = y
            val out = b0s2 * y + b1s2 * x1b + b2s2 * x2b - a1s2 * y1b - a2s2 * y2b
            x2b = x1b
            x1b = y
            y2b = y1b
            y1b = out
            return out
        }
    }
}
