package com.mucar.player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 智能混音强度三档映射：时长/曲线指数/节拍门槛单调一致。 */
class AutoMixStrengthTest {

    @Test
    fun threeLevelsMapDurationCurveThreshold() {
        val gentle = AutoMixStrength.params(AutoMixStrength.GENTLE)
        val standard = AutoMixStrength.params(AutoMixStrength.STANDARD)
        val strong = AutoMixStrength.params(AutoMixStrength.STRONG)
        assertEquals("轻柔", gentle.label)
        assertEquals("标准", standard.label)
        assertEquals("强劲", strong.label)
        // 时长递增
        assertTrue(gentle.crossfadeSeconds < standard.crossfadeSeconds)
        assertTrue(standard.crossfadeSeconds < strong.crossfadeSeconds)
        // 淡出指数递增（上一首退得更快）、淡入指数递减（下一首顶得更果断）
        assertTrue(gentle.outExponent < standard.outExponent)
        assertTrue(standard.outExponent < strong.outExponent)
        assertTrue(gentle.inExponent > standard.inExponent)
        assertTrue(standard.inExponent > strong.inExponent)
        // 节拍门槛递减（强劲更愿意对拍，轻柔把握不大就回退）
        assertTrue(gentle.minConfidence > standard.minConfidence)
        assertTrue(standard.minConfidence > strong.minConfidence)
        // 标准档门槛与历史默认一致，老用户行为不跳变
        assertEquals(BeatAnalysis.MIN_CONFIDENCE, standard.minConfidence, 0.0001f)
        assertEquals(6, standard.crossfadeSeconds)
    }

    @Test
    fun outOfRangeLevelClampsToStandardBounds() {
        assertEquals(AutoMixStrength.GENTLE, AutoMixStrength.params(-3).level)
        assertEquals(AutoMixStrength.STRONG, AutoMixStrength.params(99).level)
    }

    @Test
    fun customizedDurationDetection() {
        assertFalse(AutoMixStrength.isDurationCustomized(AutoMixStrength.STANDARD, 6))
        assertTrue(AutoMixStrength.isDurationCustomized(AutoMixStrength.STANDARD, 9))
        assertFalse(AutoMixStrength.isDurationCustomized(AutoMixStrength.GENTLE, 4))
    }

    @Test
    fun planTransitionRespectsStrengthThreshold() {
        val cur = BeatGrid(bpm = 120.0, beatIntervalMs = 500.0, downbeatMs = 0L, confidence = 0.25f)
        val next = BeatGrid(bpm = 122.0, beatIntervalMs = 492.0, downbeatMs = 0L, confidence = 0.25f)
        // 置信 0.25：轻柔门槛 0.30 不对拍，强劲门槛 0.15 允许规划
        val gentle = BeatAnalysis.planTransition(
            cur, next, currentDurationMs = 240_000L, fadeMs = 4_000L, leadMs = 300L,
            minConfidence = AutoMixStrength.params(AutoMixStrength.GENTLE).minConfidence,
        )
        val strong = BeatAnalysis.planTransition(
            cur, next, currentDurationMs = 240_000L, fadeMs = 8_000L, leadMs = 300L,
            minConfidence = AutoMixStrength.params(AutoMixStrength.STRONG).minConfidence,
        )
        assertEquals(null, gentle)
        assertTrue(strong != null)
    }
}
