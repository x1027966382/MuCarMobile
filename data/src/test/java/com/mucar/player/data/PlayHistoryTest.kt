package com.mucar.player.data

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

/** 播放历史：置顶去重、上限、单删、迁移种子、合并、编解码、时刻文案。 */
class PlayHistoryTest {

    @Test
    fun pushDedupesAndMovesToFront() {
        var h = emptyList<PlayHistoryEntry>()
        h = PlayHistoryLogic.push(h, 1L, 100L)
        h = PlayHistoryLogic.push(h, 2L, 200L)
        h = PlayHistoryLogic.push(h, 1L, 300L)
        assertEquals(
            listOf(PlayHistoryEntry(1L, 300L), PlayHistoryEntry(2L, 200L)),
            h,
        )
        assertEquals(h, PlayHistoryLogic.push(h, 0L, 400L))
    }

    @Test
    fun capsAndRemoveSingle() {
        var h = emptyList<PlayHistoryEntry>()
        repeat(250) { h = PlayHistoryLogic.push(h, it.toLong() + 1, it.toLong()) }
        assertEquals(PlayHistoryLogic.MAX_ENTRIES, h.size)
        assertEquals(250L, h.first().songId)
        val removed = PlayHistoryLogic.remove(h, 250L)
        assertEquals(PlayHistoryLogic.MAX_ENTRIES - 1, removed.size)
        assertEquals(249L, removed.first().songId)
    }

    @Test
    fun seedFromRecentKeepsOrderWithoutTime() {
        assertEquals(
            listOf(
                PlayHistoryEntry(3L, 0L),
                PlayHistoryEntry(1L, 0L),
                PlayHistoryEntry(2L, 0L),
            ),
            PlayHistoryLogic.seedFromRecent(listOf(3L, 1L, 3L, 0L, 2L)),
        )
    }

    @Test
    fun mergeKeepsNewestTimePerSong() {
        val merged = PlayHistoryLogic.merge(
            listOf(PlayHistoryEntry(1L, 100L), PlayHistoryEntry(2L, 0L)),
            listOf(PlayHistoryEntry(1L, 500L), PlayHistoryEntry(3L, 300L)),
        )
        assertEquals(
            listOf(
                PlayHistoryEntry(1L, 500L),
                PlayHistoryEntry(3L, 300L),
                PlayHistoryEntry(2L, 0L),
            ),
            merged,
        )
    }

    @Test
    fun encodeDecodeRoundTripAndGarbage() {
        val h = listOf(PlayHistoryEntry(-5L, 123L), PlayHistoryEntry(7L, 0L))
        assertEquals(h, PlayHistoryLogic.decode(PlayHistoryLogic.encode(h)))
        assertEquals(emptyList<PlayHistoryEntry>(), PlayHistoryLogic.decode("junk"))
        assertEquals(
            listOf(PlayHistoryEntry(7L, 9L)),
            PlayHistoryLogic.decode("[{\"id\":7,\"at\":9},{\"id\":0},42,{\"id\":7,\"at\":1}]"),
        )
    }

    @Test
    fun timeLabels() {
        val zone = ZoneId.of("Asia/Shanghai")
        fun ms(y: Int, mo: Int, d: Int, hh: Int, mm: Int): Long =
            ZonedDateTime.of(y, mo, d, hh, mm, 0, 0, zone).toInstant().toEpochMilli()
        val now = ms(2026, 12, 24, 15, 0)
        assertEquals("以前播放", PlayHistoryLogic.timeLabel(0L, now, zone))
        assertEquals(
            "今天 09:05",
            PlayHistoryLogic.timeLabel(ms(2026, 12, 24, 9, 5), now, zone),
        )
        assertEquals(
            "昨天 23:59",
            PlayHistoryLogic.timeLabel(ms(2026, 12, 23, 23, 59), now, zone),
        )
        assertEquals(
            "12月1日 08:00",
            PlayHistoryLogic.timeLabel(ms(2026, 12, 1, 8, 0), now, zone),
        )
        assertEquals(
            "2025年12月31日 08:00",
            PlayHistoryLogic.timeLabel(ms(2025, 12, 31, 8, 0), now, zone),
        )
    }
}
