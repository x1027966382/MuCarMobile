package com.mucar.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FrameRatePolicyTest {

    @Test
    fun highRefreshVotesMax() {
        assertEquals(120f, FrameRatePolicy.targetHz(listOf(60f, 90f, 120f), true))
    }

    @Test
    fun staticPageVotes60() {
        assertEquals(60f, FrameRatePolicy.targetHz(listOf(1f, 10f, 60f, 120f), false))
    }

    @Test
    fun sixtyHzScreenNoVote() {
        assertNull(FrameRatePolicy.targetHz(listOf(60f), true))
        assertNull(FrameRatePolicy.targetHz(listOf(60f), false))
    }

    @Test
    fun emptyOrInvalidNoVote() {
        assertNull(FrameRatePolicy.targetHz(emptyList(), true))
        assertNull(FrameRatePolicy.targetHz(listOf(0f, -1f), false))
    }

    @Test
    fun noSixtyTierPicksClosestAbove() {
        assertEquals(90f, FrameRatePolicy.targetHz(listOf(90f, 120f), false))
    }
}
