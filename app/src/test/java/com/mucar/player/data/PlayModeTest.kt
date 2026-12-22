package com.mucar.player.data

import org.junit.Assert.assertEquals
import org.junit.Test

/** 1.4.16 播放模式保存-恢复：列表循环(2) 不得被钳成单曲循环(1)。 */
class PlayModeTest {

    @Test
    fun saveRestoreRoundTripKeepsAllModes() {
        // 保存的是 Player.REPEAT_MODE_* 原值，恢复必须原样回来
        for (mode in listOf(PlayMode.OFF, PlayMode.ONE, PlayMode.ALL)) {
            assertEquals(mode, PlayMode.normalize(mode))
        }
        // 回归：旧恢复代码 coerceIn(0, 1) 把 ALL 压成 ONE
        assertEquals(PlayMode.ALL, PlayMode.normalize(2))
    }

    @Test
    fun legacyAndInvalidValuesFallBackToOff() {
        assertEquals(PlayMode.OFF, PlayMode.normalize(-1))
        assertEquals(PlayMode.OFF, PlayMode.normalize(3))
        assertEquals(PlayMode.OFF, PlayMode.normalize(Int.MAX_VALUE))
    }

    @Test
    fun cycleOrderOffAllOneOff() {
        assertEquals(PlayMode.ALL, PlayMode.next(PlayMode.OFF))
        assertEquals(PlayMode.ONE, PlayMode.next(PlayMode.ALL))
        assertEquals(PlayMode.OFF, PlayMode.next(PlayMode.ONE))
        // 异常当前值先归一再轮换，不卡死
        assertEquals(PlayMode.ALL, PlayMode.next(99))
    }
}
