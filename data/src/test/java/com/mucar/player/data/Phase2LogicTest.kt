package com.mucar.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase2 纯逻辑：场景推荐打分、fresh 权重、最近专辑、常听艺人、缓存统计。 */
class Phase2LogicTest {

    private fun song(
        id: Long,
        artist: String = "歌手$id",
        album: String = "专辑$id",
        albumId: Long = id,
        title: String = "歌$id",
        durationMs: Long = 210_000L,
        dateAdded: Long = 0L,
    ) = Song(id, "content://media/$id", title, artist, album, albumId, durationMs, dateAdded = dateAdded)

    @Test
    fun freshScoreDecaysWithAge() {
        val now = 1_800_000_000L
        assertEquals(1f, Recommendations.freshScore(now, now), 0.001f)
        // 14 天约半衰
        assertEquals(0.5f, Recommendations.freshScore(now - 14L * 86_400L, now), 0.01f)
        assertTrue(Recommendations.freshScore(now - 365L * 86_400L, now) < 0.05f)
        // 脏数据：未知入库时间不给分，未来时间钳到 1
        assertEquals(0f, Recommendations.freshScore(0L, now), 0.001f)
        assertEquals(1f, Recommendations.freshScore(now + 86_400L, now), 0.001f)
    }

    @Test
    fun sceneTimeAndWeatherBuckets() {
        assertEquals(Recommendations.SceneTime.LATE_NIGHT, Recommendations.sceneTime(2))
        assertEquals(Recommendations.SceneTime.MORNING, Recommendations.sceneTime(8))
        assertEquals(Recommendations.SceneTime.NOON, Recommendations.sceneTime(12))
        assertEquals(Recommendations.SceneTime.AFTERNOON, Recommendations.sceneTime(16))
        assertEquals(Recommendations.SceneTime.EVENING, Recommendations.sceneTime(20))
        assertEquals(Recommendations.SceneTime.NIGHT, Recommendations.sceneTime(23))
        assertEquals(Recommendations.SceneWeather.RAIN, Recommendations.sceneWeather(61))
        assertEquals(Recommendations.SceneWeather.SNOW, Recommendations.sceneWeather(73))
        assertEquals(Recommendations.SceneWeather.STORM, Recommendations.sceneWeather(95))
        assertEquals(Recommendations.SceneWeather.CLEAR, Recommendations.sceneWeather(0))
        assertEquals(Recommendations.SceneWeather.UNKNOWN, Recommendations.sceneWeather(null))
    }

    @Test
    fun sceneTitleWeatherFirstThenTime() {
        val (rainTitle, rainSub) = Recommendations.sceneTitle(22, 61, 18)
        assertEquals("雨天夜晚", rainTitle)
        assertTrue(rainSub.contains("18°"))
        val (morningTitle, _) = Recommendations.sceneTitle(8, null, null)
        assertEquals("清晨歌单", morningTitle)
    }

    @Test
    fun sceneBonusCalmPrefersLongFamiliarKeyword() {
        val longRain = song(1, title = "雨夜钢琴", durationMs = 360_000L)
        val shortPop = song(2, title = "快歌", durationMs = 150_000L)
        val calmLong = Recommendations.sceneBonus(longRain, 23, 61, isFavorite = true)
        val calmShort = Recommendations.sceneBonus(shortPop, 23, 61, isFavorite = false)
        assertTrue("雨夜长曲收藏应明显高于短曲: $calmLong vs $calmShort", calmLong > calmShort + 0.5f)
        // 白天反过来：利落短曲占优
        val dayLong = Recommendations.sceneBonus(longRain, 9, 0, isFavorite = false)
        val dayShort = Recommendations.sceneBonus(song(3, durationMs = 210_000L), 9, 0, isFavorite = false)
        assertTrue(dayShort > dayLong)
    }

    @Test
    fun scenePlaylistStableAndDiverse() {
        val now = 1_800_000_000L
        val library = (1L..60L).map {
            song(it, artist = "歌手${it % 10}", dateAdded = now - it * 86_400L)
        }
        val counts = mapOf(1L to 20, 2L to 10)
        val a = Recommendations.scenePlaylist(library, counts, listOf(1L), setOf(2L), 22, 61, 18, nowSec = now)
        val b = Recommendations.scenePlaylist(library, counts, listOf(1L), setOf(2L), 22, 61, 18, nowSec = now)
        assertEquals(a.songs.map { it.id }, b.songs.map { it.id })
        assertEquals(12, a.songs.size)
        assertTrue(a.songs.groupBy { it.artist }.values.all { it.size <= 2 })
        assertEquals("雨天夜晚", a.title)
        // 空库不崩，标题仍在
        val empty = Recommendations.scenePlaylist(emptyList(), emptyMap(), emptyList(), emptySet(), 8, null)
        assertTrue(empty.songs.isEmpty() && empty.title.isNotBlank())
    }

    @Test
    fun recentAlbumsByNewestSongInAlbum() {
        val songs = listOf(
            song(1, album = "旧专辑", albumId = 10, dateAdded = 100),
            song(2, album = "旧专辑", albumId = 10, dateAdded = 500), // 旧专辑有新歌
            song(3, album = "新专辑", albumId = 20, dateAdded = 300),
            song(4, album = "最新专辑", albumId = 30, dateAdded = 900),
        )
        val albums = Recommendations.recentAlbums(songs)
        assertEquals(listOf(30L, 10L, 20L), albums.map { it.albumId })
        // 封面取专辑内最新那首
        assertEquals(2L, albums[1].coverSong.id)
        assertEquals(2, albums[1].songs.size)
    }

    @Test
    fun topArtistsByTotalPlaysWithColdStartFallback() {
        val songs = listOf(
            song(1, artist = "甲"), song(2, artist = "甲"), song(3, artist = "乙"),
            song(4, artist = "丙"), song(5, artist = "丙"), song(6, artist = "丙"),
        )
        val top = Recommendations.topArtists(songs, mapOf(1L to 5, 2L to 7, 3L to 20))
        assertEquals(listOf("乙", "甲", "丙"), top.map { it.name })
        assertEquals(12, top[1].playCount)
        assertEquals(2L, top[1].coverSong.id) // 甲播放最多的一首做封面
        // 冷启动：按歌曲数
        val cold = Recommendations.topArtists(songs, emptyMap())
        assertEquals("丙", cold.first().name)
        assertEquals(0, cold.first().playCount)
    }

    @Test
    fun cacheSummarizeAndFormat() {
        val stats = CacheStats.summarize(
            listOf(
                CacheStats.Kind.COVER to 1000L,
                CacheStats.Kind.COVER to 24L,
                CacheStats.Kind.LYRICS to 2048L,
                CacheStats.Kind.WEATHER to -5L, // 负数钳 0
            ),
        )
        assertEquals(4, stats.size)
        assertEquals(1024L, stats.first { it.kind == CacheStats.Kind.COVER }.bytes)
        assertEquals(2, stats.first { it.kind == CacheStats.Kind.COVER }.count)
        assertEquals(0L, stats.first { it.kind == CacheStats.Kind.BEATGRID }.bytes)
        assertEquals(3072L, CacheStats.totalBytes(stats))
        assertEquals("0 B", CacheStats.formatBytes(0))
        assertEquals("512 B", CacheStats.formatBytes(512))
        assertEquals("1 KB", CacheStats.formatBytes(1024))
        assertEquals("1.5 KB", CacheStats.formatBytes(1536))
        assertEquals("2 MB", CacheStats.formatBytes(2L * 1024 * 1024))
        assertEquals("1.2 GB", CacheStats.formatBytes(1288490189L))
    }
}
