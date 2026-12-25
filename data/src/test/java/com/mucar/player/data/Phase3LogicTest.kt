package com.mucar.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase3 纯逻辑：曲库健康计数、睡眠/倍速默认值钳制。 */
class Phase3LogicTest {

    private fun health(id: Long, cover: Boolean, lyrics: Boolean, detail: Boolean) =
        LibraryHealth.SongHealth(id, cover, lyrics, detail)

    @Test
    fun healthCountsMissingPerKind() {
        val report = LibraryHealth.count(
            listOf(
                health(1, cover = true, lyrics = true, detail = true),
                health(2, cover = false, lyrics = true, detail = true),
                health(3, cover = true, lyrics = false, detail = false),
                health(4, cover = false, lyrics = false, detail = false),
            ),
        )
        assertEquals(4, report.total)
        assertEquals(1, report.healthy)
        assertEquals(listOf(2L, 4L), report.missingCoverIds)
        assertEquals(listOf(3L, 4L), report.missingLyricsIds)
        assertEquals(listOf(3L, 4L), report.missingDetailIds)
        // 批量补全目标：任一缺失、去重、保持顺序
        assertEquals(listOf(2L, 3L, 4L), report.missingAnyIds)
        assertEquals(2, report.missingCover)
        assertEquals(2, report.missingLyrics)
        assertEquals(2, report.missingDetail)
    }

    @Test
    fun healthEmptyAndDuplicateProbes() {
        val empty = LibraryHealth.count(emptyList())
        assertEquals(0, empty.total)
        assertEquals(0, empty.healthy)
        assertTrue(empty.missingAnyIds.isEmpty())
        // 重复探测同一首：后一次覆盖，不重复计数
        val dup = LibraryHealth.count(
            listOf(
                health(1, cover = false, lyrics = false, detail = false),
                health(1, cover = true, lyrics = true, detail = true),
            ),
        )
        assertEquals(1, dup.total)
        assertEquals(1, dup.healthy)
        assertTrue(dup.missingAnyIds.isEmpty())
    }

    @Test
    fun sleepDefaultNormalizesToOptions() {
        assertEquals(0, PlaybackDefaults.normalizeSleepMinutes(0))
        assertEquals(30, PlaybackDefaults.normalizeSleepMinutes(30))
        assertEquals(30, PlaybackDefaults.normalizeSleepMinutes(37)) // 最近档
        assertEquals(45, PlaybackDefaults.normalizeSleepMinutes(38))
        assertEquals(0, PlaybackDefaults.normalizeSleepMinutes(-10))
        assertEquals(90, PlaybackDefaults.normalizeSleepMinutes(999))
    }

    @Test
    fun speedDefaultNormalizesToOptions() {
        assertEquals(1.0f, PlaybackDefaults.normalizeSpeed(1.0f), 0.0001f)
        assertEquals(1.25f, PlaybackDefaults.normalizeSpeed(1.2f), 0.0001f)
        assertEquals(0.75f, PlaybackDefaults.normalizeSpeed(0.5f), 0.0001f)
        assertEquals(2.0f, PlaybackDefaults.normalizeSpeed(3.0f), 0.0001f)
        assertEquals(1.0f, PlaybackDefaults.normalizeSpeed(Float.NaN), 0.0001f)
        assertEquals("1.0x", PlaybackDefaults.speedLabel(1.0f))
        assertEquals("1.25x", PlaybackDefaults.speedLabel(1.25f))
        assertEquals("2.0x", PlaybackDefaults.speedLabel(2.0f))
    }
}
