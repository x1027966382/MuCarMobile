package com.mucar.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 首页推荐聚合 + 继续播放会话解析的纯逻辑测试（无 Android 依赖）。 */
class HomeLogicTest {

    private fun song(id: Long, artist: String = "歌手${id % 7}", durationMs: Long = 180_000L, dateAdded: Long = id) =
        Song(
            id = id,
            uri = "content://media/$id",
            title = "歌$id",
            artist = artist,
            album = "专辑${id % 5}",
            albumId = id % 5,
            durationMs = durationMs,
            dateAdded = dateAdded,
        )

    private val library = (1L..100L).map { song(it) }

    @Test
    fun dailyAndSurpriseSaltsAreIndependent() {
        val counts = mapOf(1L to 9, 2L to 5, 3L to 3)
        val base = Recommendations.computeHome(library, playCounts = counts, recentIds = listOf(1L, 2L), favorites = setOf(3L), dailySalt = 0, surpriseSalt = 0)
        val surpriseRefreshed = Recommendations.computeHome(library, playCounts = counts, recentIds = listOf(1L, 2L), favorites = setOf(3L), dailySalt = 0, surpriseSalt = 1)
        val dailyRefreshed = Recommendations.computeHome(library, playCounts = counts, recentIds = listOf(1L, 2L), favorites = setOf(3L), dailySalt = 1, surpriseSalt = 0)
        // 刷新随便听听不动今日推荐，反之亦然
        assertEquals(base.dailyMix.map { it.id }, surpriseRefreshed.dailyMix.map { it.id })
        assertEquals(base.surprise.map { it.id }, dailyRefreshed.surprise.map { it.id })
        // 被刷新的那组确实换了内容（100 首里抽 12/20，盐变化应改变顺序或构成）
        assertTrue(base.surprise.map { it.id } != surpriseRefreshed.surprise.map { it.id })
        assertTrue(base.dailyMix.map { it.id } != dailyRefreshed.dailyMix.map { it.id })
    }

    @Test
    fun computeHomeAggregatesAllSections() {
        val counts = mapOf(10L to 30, 20L to 20, 30L to 1)
        val recs = Recommendations.computeHome(
            library, playCounts = counts, recentIds = listOf(5L, 5L, 999L, 6L), favorites = setOf(10L, 20L),
        )
        assertEquals(12, recs.dailyMix.size)
        assertEquals(listOf(5L, 6L), recs.recent.map { it.id }) // 去重 + 过滤不在库
        assertEquals(listOf(10L, 20L, 30L), recs.mostPlayed.map { it.id })
        assertTrue(recs.freshlyAdded.none { (counts[it.id] ?: 0) > 0 })
        assertEquals(20, recs.surprise.size)
        assertEquals(100, recs.stats.songCount)
        assertEquals(51, recs.stats.playedCount)
        assertEquals(2, recs.stats.favoriteCount)
        // 曲库总时长 = 全部歌曲时长和（100 首 × 3 分钟），不是听歌时长
        assertEquals(300L, recs.stats.totalMinutes)
    }

    @Test
    fun computeHomeEmptyLibrary() {
        val recs = Recommendations.computeHome(emptyList(), playCounts = emptyMap(), recentIds = emptyList(), favorites = emptySet())
        assertTrue(recs.dailyMix.isEmpty() && recs.recent.isEmpty() && recs.surprise.isEmpty())
        assertEquals(0, recs.stats.songCount)
        assertEquals(0L, recs.stats.totalMinutes)
    }

    @Test
    fun sessionResolveLocatesByCurrentIdAfterDeletion() {
        // 队列里 2 号歌已被删，下标整体前移；按 currentId 仍定位到 4 号
        val lib = listOf(song(1), song(3), song(4), song(5))
        val r = SessionResume.resolve(
            savedIds = listOf(1L, 2L, 3L, 4L, 5L),
            savedIndex = 3,
            currentId = 4L,
            positionMs = 61_000L,
            library = lib,
        )!!
        assertEquals(listOf(1L, 3L, 4L, 5L), r.queue.map { it.id })
        assertEquals(2, r.index)
        assertEquals(4L, r.song.id)
        assertEquals(61_000L, r.positionMs)
    }

    @Test
    fun sessionResolveFallsBackToClampedIndexAndPosition() {
        val lib = listOf(song(1, durationMs = 100_000L), song(2, durationMs = 100_000L))
        val r = SessionResume.resolve(
            savedIds = listOf(1L, 2L),
            savedIndex = 99, // 越界下标兜底钳制
            currentId = 999L, // 当前歌已不在队列
            positionMs = 999_999L, // 进度超过时长钳制
            library = lib,
        )!!
        assertEquals(1, r.index)
        assertEquals(100_000L, r.positionMs)

        val neg = SessionResume.resolve(listOf(1L), 0, 1L, -5_000L, lib)!!
        assertEquals(0L, neg.positionMs)
    }

    @Test
    fun sessionResolveNullWhenNothingToResume() {
        assertNull(SessionResume.resolve(emptyList(), 0, 0L, 0L, library))
        assertNull(SessionResume.resolve(listOf(1L, 2L), 0, 1L, 0L, emptyList()))
        assertNull(SessionResume.resolve(listOf(900L, 901L), 0, 900L, 0L, library))
    }

    @Test
    fun sessionResolveRebuildsLegacyTruncatedQueue() {
        val bigLibrary = (1L..800L).map { song(it) }
        val truncated = (1L..600L).toList()
        val r = SessionResume.resolve(truncated, 10, 700L, 30_000L, bigLibrary)!!
        // 旧版 600 首截断快照 + 大曲库：用全量曲库重建，并按 currentId 定位
        assertEquals(800, r.queue.size)
        assertEquals(700L, r.song.id)
        // 曲库本身不超过 600 时不重建，按快照队列走
        val small = SessionResume.resolve(truncated, 0, 1L, 0L, (1L..600L).map { song(it) })!!
        assertEquals(600, small.queue.size)
    }

    @Test
    fun continueCardHiddenWhilePlaying() {
        assertTrue(SessionResume.shouldShowContinue(hasResume = true, isPlaying = false))
        assertFalse(SessionResume.shouldShowContinue(hasResume = true, isPlaying = true))
        assertFalse(SessionResume.shouldShowContinue(hasResume = false, isPlaying = false))
    }
}
