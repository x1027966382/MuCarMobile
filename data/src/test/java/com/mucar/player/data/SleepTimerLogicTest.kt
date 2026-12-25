package com.mucar.player.data

import com.mucar.player.data.SleepTimerLogic.ExpireAction
import com.mucar.player.data.SleepTimerLogic.TransitionAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 睡眠定时等曲终：到点判定、待停期切歌、关开关立即停。 */
class SleepTimerLogicTest {

    @Test
    fun expireWaitsOnlyWhenEnabledAndPlaying() {
        assertEquals(ExpireAction.WAIT_TRACK_END, SleepTimerLogic.onExpire(true, true))
        assertEquals(ExpireAction.PAUSE_NOW, SleepTimerLogic.onExpire(true, false))
        assertEquals(ExpireAction.PAUSE_NOW, SleepTimerLogic.onExpire(false, true))
        assertEquals(ExpireAction.PAUSE_NOW, SleepTimerLogic.onExpire(false, false))
    }

    @Test
    fun transitionWhilePending() {
        assertEquals(
            TransitionAction.PAUSE_AND_CLEAR,
            SleepTimerLogic.onTransition(pending = true, autoOrRepeat = true),
        )
        assertEquals(
            TransitionAction.CLEAR_ONLY,
            SleepTimerLogic.onTransition(pending = true, autoOrRepeat = false),
        )
        assertEquals(
            TransitionAction.IGNORE,
            SleepTimerLogic.onTransition(pending = false, autoOrRepeat = true),
        )
    }

    @Test
    fun disablingWaitWhilePendingPausesNow() {
        assertTrue(SleepTimerLogic.shouldPauseWhenWaitDisabled(true, false))
        assertFalse(SleepTimerLogic.shouldPauseWhenWaitDisabled(true, true))
        assertFalse(SleepTimerLogic.shouldPauseWhenWaitDisabled(false, false))
    }
}
