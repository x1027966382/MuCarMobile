package com.mucar.player.data

import com.mucar.player.data.subsonic.ScrobbleLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrobbleLogicTest {
    @Test fun halfCounts() {
        assertFalse(ScrobbleLogic.shouldSubmit(49_000, 100_000, ended = false))
        assertTrue(ScrobbleLogic.shouldSubmit(50_000, 100_000, ended = false))
        assertTrue(ScrobbleLogic.shouldSubmit(99_000, 100_000, ended = false))
    }

    @Test fun endedNeedsHalfOrNearEnd() {
        assertFalse(ScrobbleLogic.shouldSubmit(10_000, 100_000, ended = true))
        assertTrue(ScrobbleLogic.shouldSubmit(96_000, 100_000, ended = true))
        assertFalse(ScrobbleLogic.shouldSubmit(0, 0, ended = true))
        assertFalse(ScrobbleLogic.shouldSubmit(60_000, 0, ended = false))
    }

    @Test fun parsePath() {
        assertEquals(123L to "abc", ScrobbleLogic.parsePath("subsonic://123/abc"))
        assertEquals(123L to "a/b", ScrobbleLogic.parsePath("subsonic://123/a/b"))
        assertNull(ScrobbleLogic.parsePath("/storage/emulated/0/a.flac"))
        assertNull(ScrobbleLogic.parsePath("subsonic://123/"))
        assertNull(ScrobbleLogic.parsePath("subsonic://x/abc"))
        assertNull(ScrobbleLogic.parsePath(""))
    }
}
