package com.mucar.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ShuffleStartTest {

    @Test
    fun startIndexIsNotFixedToFirst() {
        val random = Random(42)
        val picks = (1..200).map { ShuffleStart.pickIndex(100, random = random) }
        assertTrue("起始曲不应总是第一首", picks.any { it != 0 })
        assertTrue("起始分布应覆盖多个下标", picks.toSet().size > 50)
        assertTrue(picks.all { it in 0 until 100 })
    }

    @Test
    fun avoidRepeatsPreviousStart() {
        val random = Random(7)
        repeat(200) {
            val idx = ShuffleStart.pickIndex(10, avoidIndex = 3, random = random)
            assertTrue(idx != 3)
            assertTrue(idx in 0 until 10)
        }
    }

    @Test
    fun degenerateSizes() {
        assertEquals(0, ShuffleStart.pickIndex(0))
        assertEquals(0, ShuffleStart.pickIndex(1, avoidIndex = 0))
        val idx = ShuffleStart.pickIndex(2, avoidIndex = 0, random = Random(1))
        assertEquals(1, idx)
    }
}
