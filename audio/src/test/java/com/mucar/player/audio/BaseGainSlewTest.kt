package com.mucar.player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.log10

class BaseGainSlewTest {
    private fun db(g: Float) = 20.0 * log10(g.toDouble())

    @Test fun analysisResultDoesNotStep() {
        // 分析完成下发 -6dB：单个 50ms buffer 最多走 0.1dB，不再骤降
        val target = Math.pow(10.0, -6.0 / 20.0).toFloat()
        val next = BaseGainSlew.advance(1f, target, 0.05)
        assertEquals(-0.1, db(next), 0.01)
    }

    @Test fun reachesTargetInAboutThreeSeconds() {
        val target = Math.pow(10.0, -6.0 / 20.0).toFloat()
        var g = 1f
        repeat(60) { g = BaseGainSlew.advance(g, target, 0.05) } // 3 秒
        assertEquals(target.toDouble(), g.toDouble(), 0.001)
    }

    @Test fun rampsUpSymmetricallyAndClamps() {
        val next = BaseGainSlew.advance(0.5f, 1f, 0.1)
        assertTrue(db(next) > db(0.5f))
        assertEquals(1.0, BaseGainSlew.advance(0.99f, 1f, 1.0).toDouble(), 0.001)
        assertEquals(0.5f, BaseGainSlew.advance(0.5f, 0.5f, 0.05))
    }
}
