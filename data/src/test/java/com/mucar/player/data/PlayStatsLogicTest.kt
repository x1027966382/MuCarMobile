package com.mucar.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayStatsLogicTest {
    @Test fun threshold() {
        assertEquals(30_000L, PlayStatsLogic.thresholdMs(240_000L))
        assertEquals(10_000L, PlayStatsLogic.thresholdMs(20_000L))
        assertEquals(5_000L, PlayStatsLogic.thresholdMs(8_000L))
        assertEquals(30_000L, PlayStatsLogic.thresholdMs(0L))
    }
    @Test fun countOnlyAfterRealListening() {
        assertFalse(PlayStatsLogic.shouldCount(3_000L, 240_000L, false))
        assertTrue(PlayStatsLogic.shouldCount(30_000L, 240_000L, false))
        assertTrue(PlayStatsLogic.shouldCount(19_000L, 20_000L, true))
        assertFalse(PlayStatsLogic.shouldCount(9_000L, 20_000L, true))
    }
    @Test fun translationMergedByTimestamp() {
        val lrc = "[00:01.00]hello\n[00:05.00]world"
        val merged = mergeLyricTranslation(lrc, "[00:01.20]你好\n[00:05.00]世界")
        val lines = LrcParser.parse(merged)!!
        assertEquals(2, lines.size)
        assertEquals("你好", lines[0].translation)
        assertEquals("世界", lines[1].translation)
    }
    @Test fun langLinesBecomeTranslationNotRows() {
        val lines = LrcParser.parse("[00:01.00]hello\n[00:01.00][lang:zh]你好")!!
        assertEquals(1, lines.size)
        assertEquals("你好", lines[0].translation)
    }
}
