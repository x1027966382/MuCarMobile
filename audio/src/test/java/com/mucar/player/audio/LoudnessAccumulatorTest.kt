package com.mucar.player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class LoudnessAccumulatorTest {

    private fun feedSine(
        acc: LoudnessAccumulator,
        sampleRate: Int,
        seconds: Double,
        amplitude: Double,
        freq: Double = 1000.0,
        startFrame: Long = 0L,
    ) {
        val frames = (sampleRate * seconds).toInt()
        for (i in 0 until frames) {
            val v = amplitude * sin(2.0 * PI * freq * (startFrame + i) / sampleRate)
            acc.addFrame(v, v)
        }
    }

    @Test
    fun stereoSineLoudnessAndPeak() {
        val sr = 48_000
        val acc = LoudnessAccumulator(sr, 2)
        feedSine(acc, sr, 2.0, 0.5)
        val r = acc.finish()
        assertNotNull(r)
        // 1kHz 双声道 0.5 幅度正弦：均方和约 -6dB，K-weighting 在 1kHz 附近略有提升
        assertTrue("lufs=${r!!.integratedLufs}", r.integratedLufs in -8.0..-4.0)
        assertEquals(-6.02, r.truePeakDbfs, 0.1)
        // 2 秒 = 20 个 100ms 子块，400ms 块从第 4 个子块起共 17 个
        assertEquals(17, r.blockCount)
        assertEquals(96_000L, r.frames)
    }

    @Test
    fun monoIsThreeDbBelowStereo() {
        val sr = 48_000
        val stereo = LoudnessAccumulator(sr, 2).also { feedSine(it, sr, 2.0, 0.5) }
        val mono = LoudnessAccumulator(sr, 1).also { feedSine(it, sr, 2.0, 0.5) }
        val diff = stereo.finish()!!.integratedLufs - mono.finish()!!.integratedLufs
        // 单声道复制成双声道会虚高 3dB，旧实现正是这么算的
        assertEquals(3.01, diff, 0.05)
    }

    @Test
    fun silenceAndTooShortReturnNull() {
        val sr = 48_000
        val silent = LoudnessAccumulator(sr, 2)
        repeat(sr * 2) { silent.addFrame(0.0, 0.0) }
        assertNull(silent.finish())

        val short = LoudnessAccumulator(sr, 2)
        feedSine(short, sr, 0.2, 0.5) // 不满一个 400ms 门限块
        assertNull(short.finish())
    }

    @Test
    fun relativeGateIgnoresLongQuietTail() {
        val sr = 8_000
        val loudOnly = LoudnessAccumulator(sr, 2).also { feedSine(it, sr, 2.0, 0.5) }
        val withTail = LoudnessAccumulator(sr, 2).also {
            feedSine(it, sr, 2.0, 0.5)
            // 8 秒 -40dB 的安静尾巴：相对门应把它排除，综合响度接近纯大声段
            feedSine(it, sr, 8.0, 0.005, startFrame = sr * 2L)
        }
        val diff = loudOnly.finish()!!.integratedLufs - withTail.finish()!!.integratedLufs
        assertTrue("diff=$diff", diff in -0.5..1.5)
    }

    @Test
    fun longTrackStaysBounded() {
        // 5 分钟只产生约 3000 个门限块（每个 Double），不再随样本数膨胀
        val sr = 8_000
        val acc = LoudnessAccumulator(sr, 2)
        feedSine(acc, sr, 300.0, 0.25)
        val r = acc.finish()!!
        assertEquals(2_997, r.blockCount)
        assertEquals(sr * 300L, r.frames)
    }
}
