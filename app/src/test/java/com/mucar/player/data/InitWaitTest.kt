package com.mucar.player.data

import com.mucar.player.data.online.InitWait
import org.junit.Assert.assertEquals
import org.junit.Test

class InitWaitTest {

    @Test
    fun initedReturnsImmediatelyEvenIfEvalStillRunning() {
        assertEquals(
            InitWait.Outcome.READY,
            InitWait.outcome(inited = true, evalDone = false, timedOut = false),
        )
    }

    @Test
    fun initedWinsOverTimeout() {
        assertEquals(
            InitWait.Outcome.READY,
            InitWait.outcome(inited = true, evalDone = false, timedOut = true),
        )
    }

    @Test
    fun evalDoneWithoutInitedFails() {
        assertEquals(
            InitWait.Outcome.FAILED,
            InitWait.outcome(inited = false, evalDone = true, timedOut = false),
        )
    }

    @Test
    fun timeoutWithoutInitedTimesOut() {
        assertEquals(
            InitWait.Outcome.TIMEOUT,
            InitWait.outcome(inited = false, evalDone = false, timedOut = true),
        )
    }

    @Test
    fun otherwiseKeepsWaiting() {
        assertEquals(
            InitWait.Outcome.WAITING,
            InitWait.outcome(inited = false, evalDone = false, timedOut = false),
        )
    }
}
