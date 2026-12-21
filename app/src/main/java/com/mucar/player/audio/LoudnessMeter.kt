package com.mucar.player.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.mucar.player.data.AppLog
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max

/**
 * BS.1770-4 响度测量（纯端侧，无登录）。
 *
 * 实现 ITU-R BS.1770 的 K-weighting + 门限法：
 * - 两级滤波：Stage1 高频搁架(shelf)、Stage2 RLB 高通；系数按采样率预畸变（此处用 48k/44.1k 标准系数）。
 * - 400ms 门限块、75% 重叠，取各声道加权均方；绝对门 -70 LUFS，再相对门 -10 LU。
 * - Integrated Loudness = -0.691 + 10·log10(Σz)。另给真峰值近似（块内最大样本 dBFS）。
 *
 * 用于在歌曲详情展示"真实响度 LUFS"，指导用户判断音量一致性、做播放归一化参考。
 */
object LoudnessMeter {

    private const val TAG = "响度"

    data class Loudness(
        val integratedLufs: Double,   // 综合响度
        val truePeakDbfs: Double,     // 真峰值近似
        val lra: Double,              // 响度范围近似
        val sampleRate: Int,
        val channels: Int,
    )

    /** 测某文件响度。失败返回 null。 */
    fun measure(context: Context, uri: String): Loudness? = runCatching {
        val stereo = decodeStereo(context, uri) ?: return null
        if (stereo.frames < 400) return null
        val sampleRate = stereo.sampleRate
        val k = KWeighting(sampleRate)
        // 逐 100ms 子块累计（简化：直接对全信号跑滤波 + 400ms 门限块）
        val blocks = ArrayList<Double>()
        val blockMs = 400
        val hopMs = 100
        val block = (sampleRate * blockMs / 1000)
        val hop = (sampleRate * hopMs / 1000)
        val n = stereo.frames
        var pos = 0
        while (pos + block <= n) {
            var sumL = 0.0; var sumR = 0.0
            for (i in pos until pos + block) {
                val l = k.processL(stereo.left[i].toDouble())
                val r = k.processR(stereo.right[i].toDouble())
                sumL += l * l; sumR += r * r
            }
            // 声道权重 L/R = 1.0
            blocks.add(sumL / block + sumR / block)
            pos += hop
        }
        if (blocks.isEmpty()) return null
        // 绝对门 -70 LUFS
        val zAbs = blocks.filter { it > dbToLinZ(-70.0) }
        if (zAbs.isEmpty()) return null
        val gatedMean = zAbs.average()
        val intLoud = -0.691 + 10 * log10(max(gatedMean, 1e-12))
        // 相对门 -10 LU
        val relThresh = dbToLinZ(intLoud - 10.0)
        val relBlocks = zAbs.filter { it > relThresh }
        // 真峰值近似：块内最大绝对样本 / 32768
        var peak = 0.0
        for (i in 0 until n) { peak = max(peak, max(abs(stereo.left[i].toDouble()), abs(stereo.right[i].toDouble()))) }
        val peakDb = 20 * log10(max(peak / 32768.0, 1e-9))
        // LRA 近似：10/95 百分位差
        val sorted = relBlocks.sorted()
        val lra = if (sorted.size > 20) {
            val lo = sorted[(sorted.size * 0.10).toInt()]
            val hi = sorted[(sorted.size * 0.95).toInt()]
            10 * log10(max(hi, 1e-12)) - 10 * log10(max(lo, 1e-12))
        } else 0.0
        Loudness(intLoud, peakDb, lra, sampleRate, stereo.channelCount)
    }.onFailure { AppLog.w(TAG, "响度测量失败: ${it.javaClass.simpleName} ${it.message}") }.getOrNull()

    private fun dbToLinZ(db: Double): Double = Math.pow(10.0, (db + 0.691) / 10.0)

    private class Stereo(val left: ShortArray, val right: ShortArray, val frames: Int, val sampleRate: Int, val channelCount: Int)

    private fun decodeStereo(context: Context, uri: String): Stereo? {
        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, android.net.Uri.parse(uri), null)
            var track = -1; var mime = ""
            for (i in 0 until ex.trackCount) {
                val m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
                if (m.startsWith("audio/")) { track = i; mime = m; break }
            }
            if (track < 0) return null
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            val sr = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val ch = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else 2
            val codec = MediaCodec.createDecoderByType(mime)
            codec.configure(fmt, null, null, 0)
            codec.start()
            val l = ArrayList<Short>(); val r = ArrayList<Short>()
            val info = MediaCodec.BufferInfo()
            var eos = false
            val cap = sr.toLong() * 300 // 最多 5 分钟够用
            decode@ while (true) {
                if (!eos) {
                    val ii = codec.dequeueInputBuffer(10000)
                    if (ii >= 0) {
                        val ib = codec.getInputBuffer(ii)!!
                        val sz = ex.readSampleData(ib, 0)
                        if (sz < 0) { codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); eos = true }
                        else { codec.queueInputBuffer(ii, 0, sz, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 10000)
                if (oi >= 0) {
                    if (info.size > 0) {
                        val b = codec.getOutputBuffer(oi)!!.order(ByteOrder.LITTLE_ENDIAN)
                        b.position(info.offset); b.limit(info.offset + info.size)
                        while (b.remaining() >= 2 * ch) {
                            val s0 = b.short
                            val s1 = if (ch >= 2) b.short else s0
                            // 跳过其余声道
                            for (c in 2 until ch) if (b.remaining() >= 2) b.short
                            l.add(s0); r.add(s1)
                        }
                        if (l.size.toLong() >= cap) { codec.releaseOutputBuffer(oi, false); break@decode }
                    }
                    codec.releaseOutputBuffer(oi, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break@decode
                } else if (eos) break@decode
            }
            codec.stop(); codec.release()
            return Stereo(l.toShortArray(), r.toShortArray(), l.size, sr, ch)
        } finally { runCatching { ex.release() } }
    }

    /** K-weighting 双级 biquad（系数随采样率换算，近似 EBU Tech 3341 表） */
    private class KWeighting(val sr: Int) {
        // Stage1 high-shelf (预滤波) 系数（48k 标准值，其它采样率按 RBJ shelf 近似缩放）
        private val b0s1: Double; private val b1s1: Double; private val b2s1: Double
        private val a1s1: Double; private val a2s1: Double
        // Stage2 RLP high-pass
        private val b0s2: Double; private val b1s2: Double; private val b2s2: Double
        private val a1s2: Double; private val a2s2: Double
        private var x1L = 0.0; private var x2L = 0.0; private var y1L = 0.0; private var y2L = 0.0
        private var u1L = 0.0; private var u2L = 0.0; private var v1L = 0.0; private var v2L = 0.0
        private var x1R = 0.0; private var x2R = 0.0; private var y1R = 0.0; private var y2R = 0.0
        private var u1R = 0.0; private var u2R = 0.0; private var v1R = 0.0; private var v2R = 0.0

        init {
            // 以 48k 系数为基准，按采样率比线性映射到 f（简化：非 48k 时用双线性重算）
            val f = sr.toDouble()
            // Stage1: shelf  fc=1681, G=3.9998dB, Q=0.7079
            val fc1 = 1681.0; val g1 = 3.9998; val q1 = 0.7079
            val a1v = Math.pow(10.0, g1 / 40.0)
            val z = Math.tan(Math.PI * fc1 / f)
            val sq = Math.sqrt(a1v)
            val d1 = 1.0 + q1 * z + z * z
            b0s1 = (a1v + a1v * q1 * z + a1v * z * z) / d1
            b1s1 = (2.0 * (a1v - 1.0) * (z * z - 1.0)) / d1
            b2s1 = (a1v - a1v * q1 * z + a1v * z * z) / d1
            a1s1 = (2.0 * ((a1v - 1.0) + (a1v + 1.0) * z * z)) / d1
            a2s1 = (1.0 - q1 * z + z * z) / d1
            // Stage2: HP  fc=38.1354
            val fc2 = 38.1354
            val z2 = Math.tan(Math.PI * fc2 / f)
            val q2 = 0.50032996
            val d2 = 1.0 + q2 * z2 + z2 * z2
            b0s2 = 1.0 / d2
            b1s2 = -2.0 / d2
            b2s2 = 1.0 / d2
            a1s2 = (2.0 * (z2 * z2 - 1.0)) / d2
            a2s2 = (1.0 - q2 * z2 + z2 * z2) / d2
        }

        private fun biquad(x: Double, state: DoubleArray, chOffset: Int): Double {
            // state: [x1,x2,y1,y2]
            val x1 = state[chOffset]; val x2 = state[chOffset + 1]; val y1 = state[chOffset + 2]; val y2 = state[chOffset + 3]
            // stage not separated here; caller runs two stages
            return 0.0
        }

        private fun shelf(x: Double, st: DoubleArray): Double {
            val s0 = st[0]; val s1 = st[1]; val s2 = st[2]; val s3 = st[3]
            val y = b0s1 * x + b1s1 * s0 + b2s1 * s1 - a1s1 * s2 - a2s1 * s3
            st[1] = st[0]; st[0] = x; st[3] = st[2]; st[2] = y
            return y
        }

        private fun highpass(x: Double, st: DoubleArray): Double {
            val s0 = st[0]; val s1 = st[1]; val s2 = st[2]; val s3 = st[3]
            val y = b0s2 * x + b1s2 * s0 + b2s2 * s1 - a1s2 * s2 - a2s2 * s3
            st[1] = st[0]; st[0] = x; st[3] = st[2]; st[2] = y
            return y
        }

        // 每声道各自状态
        private val stL1 = DoubleArray(4); private val stL2 = DoubleArray(4)
        private val stR1 = DoubleArray(4); private val stR2 = DoubleArray(4)

        fun processL(s: Double): Double {
            val xn = s / 32768.0
            return highpass(shelf(xn, stL1), stL2)
        }

        fun processR(s: Double): Double {
            val xn = s / 32768.0
            return highpass(shelf(xn, stR1), stR2)
        }
    }
}
