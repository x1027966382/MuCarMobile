package com.mucar.player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoMixLogTest {

    private fun grid(conf: Float) =
        BeatGrid(bpm = 120.0, beatIntervalMs = 500.0, downbeatMs = 0L, confidence = conf)

    @Test
    fun `置信度不足给出具体数值`() {
        val (plan, reason) = BeatAnalysis.planTransitionWithReason(
            grid(0.1f), grid(0.9f), 240_000L, 6_000L, 1_000L, minConfidence = 0.35f,
        )
        assertNull(plan)
        assertTrue(reason.contains("置信度不足"))
        assertTrue(reason.contains("0.10"))
    }

    @Test
    fun `衔接太短与曲目太短分别说明`() {
        val (_, r1) = BeatAnalysis.planTransitionWithReason(
            grid(0.9f), grid(0.9f), 240_000L, 500L, 1_000L,
        )
        assertTrue(r1.contains("衔接时长太短"))
        val (_, r2) = BeatAnalysis.planTransitionWithReason(
            grid(0.9f), grid(0.9f), 7_000L, 6_000L, 1_000L,
        )
        assertTrue(r2.contains("当前曲太短"))
    }

    @Test
    fun `有计划时原因为空且与旧接口一致`() {
        val cur = BeatGrid(120.0, 500.0, downbeatMs = 0L, confidence = 0.9f)
        val next = BeatGrid(120.0, 500.0, downbeatMs = 2000L, confidence = 0.9f)
        val (plan, reason) = BeatAnalysis.planTransitionWithReason(
            cur, next, 240_000L, 6_000L, 1_000L,
        )
        assertNotNull(plan)
        assertEquals("", reason)
        assertEquals(plan, BeatAnalysis.planTransition(cur, next, 240_000L, 6_000L, 1_000L))
    }

    @Test
    fun `衔接汇总一行包含各段`() {
        val s = AutoMixTiming(
            hasPlan = false, noPlanReason = "置信度不足",
            warm = true, secondaryAudibleMs = 120, curveMs = 5_800,
            stallRecoveries = 1, startupMs = 540, driftBeforeMs = 431,
            correctionMs = 565, driftAfterMs = 12, totalMs = 7_100,
            outcome = "完成",
        ).summary()
        assertTrue(s.contains("结果=完成"))
        assertTrue(s.contains("计划=无(置信度不足)"))
        assertTrue(s.contains("漂移=431->12ms"))
        assertTrue(s.contains("纠偏=565ms"))
        assertTrue(s.contains("总=7100ms"))
    }

    @Test
    fun `未达阶段显示未达`() {
        val s = AutoMixTiming(outcome = "保持次级").summary()
        assertTrue(s.contains("次级出声=未达"))
        assertTrue(s.contains("纠偏=无"))
    }
}
