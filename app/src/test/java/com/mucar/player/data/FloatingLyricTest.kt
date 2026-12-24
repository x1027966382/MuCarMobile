package com.mucar.player.data

import com.mucar.player.widget.FloatingLyricLogic
import org.junit.Assert.assertEquals
import org.junit.Test

class FloatingLyricTest {
    @Test fun `参数归一`() {
        assertEquals(0, FloatingLyricLogic.normalizeMode(7))
        assertEquals(1, FloatingLyricLogic.normalizeMode(1))
        assertEquals(11, FloatingLyricLogic.normalizeFontSp(5))
        assertEquals(26, FloatingLyricLogic.normalizeFontSp(99))
        assertEquals(160, FloatingLyricLogic.normalizeTopOffsetDp(999))
        assertEquals(2, FloatingLyricLogic.normalizeAlign(9))
    }

    @Test fun `底色透明度与文字色`() {
        assertEquals(0, FloatingLyricLogic.backgroundArgb(2, 80))
        val dark = FloatingLyricLogic.backgroundArgb(0, 100)
        assertEquals(0xFF, dark ushr 24)
        val half = FloatingLyricLogic.backgroundArgb(0, 50)
        assertEquals(127, half ushr 24)
        assertEquals(0xFF1C1C1E.toInt(), FloatingLyricLogic.textArgb(1))
        assertEquals(0xFFEDEAF6.toInt(), FloatingLyricLogic.textArgb(0))
        assertEquals(0xFFEDEAF6.toInt(), FloatingLyricLogic.textArgb(2))
    }

    @Test fun `拖动位置钳制屏内`() {
        assertEquals(0 to 0, FloatingLyricLogic.clampPosition(-50, -10, 1080, 2400))
        assertEquals(1000 to 2320,
            FloatingLyricLogic.clampPosition(5000, 9000, 1080, 2400))
        assertEquals(48 to 240,
            FloatingLyricLogic.clampPosition(48, 240, 1080, 2400))
    }
}
