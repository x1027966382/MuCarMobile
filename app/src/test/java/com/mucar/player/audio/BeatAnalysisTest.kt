package com.mucar.player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

class BeatAnalysisTest {

    /** 合成一段四四拍：每拍底鼓（60Hz 衰减正弦），强拍更响，反拍加踩镲噪声 */
    private fun syntheticBeat(bpm: Double, seconds: Int, sampleRate: Int = 22050): FloatArray {
        val out = FloatArray(sampleRate * seconds)
        val beatSec = 60.0 / bpm
        var beat = 0
        while (true) {
            val t0 = beat * beatSec
            if (t0 >= seconds) break
            val amp = if (beat % 4 == 0) 0.95 else 0.65
            val start = (t0 * sampleRate).toInt()
            for (i in 0 until sampleRate / 4) {
                val idx = start + i
                if (idx >= out.size) break
                val t = i.toDouble() / sampleRate
                out[idx] += (amp * sin(2 * PI * 60 * t) * exp(-t * 18)).toFloat()
            }
            // 反拍踩镲：高频短噪声，幅度小，不应带偏 BPM
            val hatStart = ((t0 + beatSec / 2) * sampleRate).toInt()
            var seed = beat * 7919 + 13
            for (i in 0 until sampleRate / 20) {
                val idx = hatStart + i
                if (idx >= out.size) break
                seed = seed * 1103515245 + 12345
                val noise = ((seed shr 16) and 0x7fff) / 16384.0 - 1.0
                val t = i.toDouble() / sampleRate
                out[idx] += (0.12 * noise * exp(-t * 90)).toFloat()
            }
            beat++
        }
        return out
    }

    @Test
    fun detectsBpm120() {
        val grid = BeatAnalysis.analyze(syntheticBeat(120.0, 30), 22050, 0L)
        assertNotNull(grid)
        assertEquals(120.0, grid!!.bpm, 3.0)
        assertTrue(grid.confidence >= BeatAnalysis.MIN_CONFIDENCE)
    }

    @Test
    fun detectsBpm90() {
        val grid = BeatAnalysis.analyze(syntheticBeat(90.0, 30), 22050, 60_000L)
        assertNotNull(grid)
        // 允许倍频（180）——对拍网格包含全部拍点，仍可用
        val bpm = grid!!.bpm
        assertTrue("bpm=$bpm", kotlin.math.abs(bpm - 90.0) < 3.0 || kotlin.math.abs(bpm - 180.0) < 5.0)
        // downbeat 已换算回曲目时间轴
        assertTrue(grid.downbeatMs >= 60_000L - 1_000L) // 相位归一允许强拍落在段首前几毫秒
    }

    @Test
    fun silenceReturnsNull() {
        assertNull(BeatAnalysis.analyze(FloatArray(22050 * 20), 22050, 0L))
    }

    @Test
    fun barBoundaryMath() {
        val grid = BeatGrid(bpm = 120.0, beatIntervalMs = 500.0, downbeatMs = 1000L, confidence = 0.9f)
        assertEquals(1000L, grid.nextBarBoundaryMs(1000L))
        assertEquals(3000L, grid.nextBarBoundaryMs(1001L))
        assertEquals(1000L, grid.prevBarBoundaryMs(2999L))
        assertEquals(-1000L, grid.prevBarBoundaryMs(999L))
    }

    @Test
    fun planAlignsDownbeats() {
        val cur = BeatGrid(120.0, 500.0, downbeatMs = 0L, confidence = 0.9f)
        val next = BeatGrid(120.0, 500.0, downbeatMs = 2000L, confidence = 0.9f)
        val plan = BeatAnalysis.planTransition(
            current = cur, next = next,
            currentDurationMs = 200_000L, fadeMs = 6_000L, leadMs = 2_400L,
        )
        assertNotNull(plan)
        plan!!
        // 对齐点必须是当前曲小节边界（2000ms 网格）
        assertEquals(0L, plan.alignAtPosMs % 2000L)
        // 下一首强拍到达时刻 == 对齐点
        val nextDownbeat = BeatAnalysis.firstDownbeatAtOrAfter(next, next.barIntervalMs.toLong())
        assertEquals(plan.alignAtPosMs, plan.startAtPosMs + (nextDownbeat - plan.nextStartPosMs))
        assertTrue(plan.nextStartPosMs >= 0L)
        assertTrue(plan.fadeMs in 3_000L..10_000L)
    }

    @Test
    fun lowConfidenceFallsBack() {
        val cur = BeatGrid(120.0, 500.0, 0L, confidence = 0.1f)
        val next = BeatGrid(120.0, 500.0, 0L, confidence = 0.9f)
        assertNull(
            BeatAnalysis.planTransition(cur, next, 200_000L, 6_000L, 2_400L)
        )
    }

    @Test
    fun eqLowSwitchesBeforeHigh() {
        val at30 = BeatAnalysis.eqGains(0.30f)
        // p=0.3：低频已交接过半，高频还没开始
        assertTrue(at30[2] > 0.5f) // next low
        assertTrue(at30[3] < 0.1f) // next high
        val at0 = BeatAnalysis.eqGains(0f)
        assertEquals(1f, at0[0], 0.01f)
        assertEquals(0f, at0[2], 0.01f)
        val at1 = BeatAnalysis.eqGains(1f)
        assertEquals(0f, at1[0], 0.01f)
        assertEquals(1f, at1[3], 0.01f)
    }
}
