package com.mucar.player.data

import com.mucar.player.data.online.OnlineDownloader
import com.mucar.player.data.online.OnlineResolve
import com.mucar.player.data.online.OnlineSearch
import com.mucar.player.data.online.OnlineTrack
import com.mucar.player.data.online.OnlineTrackRef
import com.mucar.player.data.online.PluginStore
import com.mucar.player.data.online.OnlineTrackStore
import com.mucar.player.data.online.ResolveAttempt
import com.mucar.player.data.online.ResolvedOnline
import com.mucar.player.player.LyricHolder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineLogicTest {

    private fun result(
        source: String = "qq",
        songId: String = "123",
        title: String = "晴天",
        artist: String = "周杰伦",
        durationMs: Long = 269_000,
        alternates: List<OnlineSearch.Candidate> = emptyList(),
        mfScriptId: String = "",
        mfItemJson: String = "",
    ) = OnlineSearch.Result(
        source = source, sourceLabel = source, songId = songId, songmid = "mid-$songId",
        title = title, artist = artist, album = "叶惠美", durationMs = durationMs,
        coverUrl = "https://example.com/cover.jpg", alternates = alternates,
        mfScriptId = mfScriptId, mfItemJson = mfItemJson,
    )

    @Test
    fun onlineTrackRoundTrip() {
        val ref = OnlineTrackRef.fromResult(
            result(alternates = listOf(OnlineSearch.Candidate("ne", "456", "mid-456", 269_000)))
        )
        val song = ref.toSong()
        assertTrue(song.id < -4_000_000_000_000L)
        assertTrue(OnlineTrack.isOnline(song))
        val decoded = OnlineTrack.decode(song.uri)!!
        assertEquals(ref.title, decoded.title)
        assertEquals(ref.songmid, decoded.songmid)
        assertEquals(1, decoded.alternates.size)
        assertEquals("ne", decoded.alternates[0].source)
        assertEquals(song.id, decoded.toSong().id)
    }

    @Test
    fun stableIdIgnoresTitleFormat() {
        val a = OnlineTrackRef.fromResult(result(title = "晴天")).toSong()
        val b = OnlineTrackRef.fromResult(result(title = "晴天 (Live)")).toSong()
        assertEquals(a.id, b.id)
        val c = OnlineTrackRef.fromResult(result(songId = "999")).toSong()
        assertNotEquals(a.id, c.id)
    }

    @Test
    fun catalogSerializeParse() {
        val songs = listOf(
            OnlineTrackRef.fromResult(result()).toSong(),
            OnlineTrackRef.fromResult(result(source = "kg", songId = "7")).toSong(),
        )
        val parsed = OnlineTrackStore.parse(OnlineTrackStore.serialize(songs))
        assertEquals(songs.map { it.id }, parsed.map { it.id })
        assertEquals(songs.map { it.title }, parsed.map { it.title })
        assertTrue(OnlineTrackStore.parse(null).isEmpty())
        assertTrue(OnlineTrackStore.parse("garbage").isEmpty())
    }

    private fun plugin(
        id: String,
        priority: Int,
        protocol: String = "musicfree",
        disabled: List<String> = emptyList(),
    ) = PluginStore.Meta(
        id = id, name = id, version = "1", author = "", description = "",
        content = "// plugin", enabled = true, priority = priority,
        sources = listOf("mf:$id"), actions = listOf("search", "musicUrl"),
        disabledPlatforms = disabled, protocol = protocol,
    )

    private fun mfCandidate(pluginId: String, durationMs: Long = 269_000) =
        OnlineSearch.Candidate(
            source = "mf:$pluginId", songId = "item-$pluginId", songmid = "",
            durationMs = durationMs, mfScriptId = pluginId,
            mfItemJson = "{\"id\":\"item-$pluginId\"}", label = pluginId,
        )

    @Test
    fun resolvePlanOrderingAndExclusion() {
        // 主候选 s1 精确，备选按时长接近度 s2 先于 s3；无精确的 s4 自搜兜底最后
        val main = result(
            mfScriptId = "s1", mfItemJson = "{\"id\":\"1\"}",
            alternates = listOf(mfCandidate("s3", 200_000), mfCandidate("s2", 270_000)),
        )
        val plugins = listOf(plugin("s1", 0), plugin("s2", 1), plugin("s3", 2), plugin("s4", 3))
        val plan = OnlineResolve.plan(main, plugins)
        assertEquals(listOf("s1", "s2", "s3", "s4"), plan.map { it.pluginId })
        assertEquals("mf:s1", plan[0].sourceKey)
        assertTrue(plan.dropLast(1).none { it.fallbackSearch })
        assertTrue(plan.last().fallbackSearch)
        val excluded = OnlineResolve.plan(main, plugins, excludedKeys = setOf(plan[0].key))
        assertTrue(excluded.none { it.key == plan[0].key })
        // 旧队列四源候选（无 mfScriptId）：全部走插件自搜兜底
        val legacy = OnlineResolve.plan(result(source = "kg"), plugins)
        assertTrue(legacy.isNotEmpty() && legacy.all { it.fallbackSearch })
        // 精确已试过的插件不再排自搜兜底
        assertTrue(plan.none { it.fallbackSearch && it.pluginId in setOf("s1", "s2", "s3") })
    }

    @Test
    fun resolvePlanDedupesSameNameAndCapsAttempts() {
        fun named(id: String, name: String, priority: Int) = PluginStore.Meta(
            id = id, name = name, version = "1", author = "", description = "",
            content = "// plugin", enabled = true, priority = priority,
            sources = listOf("mf:$name"), actions = listOf("musicUrl"),
        )
        val (kept, dropped) = OnlineResolve.dedupePlugins(
            listOf(
                named("a2", "长青插件", 5),
                named("a1", "长青插件", 1),
                named("b1", "万象插件", 2),
            ),
        )
        assertEquals(listOf("a1", "b1"), kept.map { it.id })
        assertEquals(1, dropped)

        // 尝试上限截断（纯函数）
        val attempts = (1..60).map {
            ResolveAttempt("s$it", "s$it", "mf:s$it", "", "s$it", fallbackSearch = true)
        }
        val capped = OnlineResolve.capAttempts(attempts)
        assertEquals(OnlineResolve.MAX_ATTEMPTS, capped.size)
        assertEquals("s1", capped.first().pluginId)
    }

    @Test
    fun resolvePlanExcludesLegacyLxAndDisabled() {
        val main = result(mfScriptId = "lx1", mfItemJson = "{}")
        val plugins = listOf(
            plugin("lx1", 0, protocol = "lx"),
            plugin("off", 1, disabled = listOf("mf:off")),
            plugin("ok", 2),
        )
        val plan = OnlineResolve.plan(main, plugins)
        // 旧 LX 记录不进计划；来源被关的插件不进；只剩 ok 自搜兜底
        assertEquals(listOf("ok"), plan.map { it.pluginId })
        assertTrue(plan.single().fallbackSearch)
    }

    @Test
    fun raceFirstSuccessWins() = runBlocking {
        fun attempt(id: String) = ResolveAttempt(id, id, "mf:$id", id, id)
        val attempts = listOf(attempt("a"), attempt("b"), attempt("c"), attempt("d"))
        val winner = OnlineResolve.race(attempts, window = 2, timeoutMs = 1_000) { a ->
            if (a.pluginId == "c") {
                ResolvedOnline("https://example.com/c.mp3", "c", "s", a.key)
            } else null
        }
        assertEquals("c", winner?.first?.pluginId)
        assertEquals("https://example.com/c.mp3", winner?.second?.url)
        val none = OnlineResolve.race(attempts, window = 2, timeoutMs = 100) { null }
        assertNull(none)
    }

    @Test
    fun lyricWordProgress() {
        val lyrics = Lyrics(
            lines = listOf(
                LrcLine(
                    timeMs = 1_000, text = "你好世界",
                    words = listOf(
                        LyricWord("你", 1_000, 1_500),
                        LyricWord("好", 1_500, 2_000),
                        LyricWord("世界", 2_000, 3_000),
                    ),
                ),
                LrcLine(timeMs = 3_000, text = "下一句"),
            ),
            synced = true, source = "test",
        )
        LyricHolder.lyrics = lyrics
        LyricHolder.songId = 1L
        LyricHolder.offsetMs = 0L
        val mid = LyricHolder.stateAt(2_000)!!
        assertEquals("你好世界", mid.line)
        assertEquals("下一句", mid.nextLine)
        assertEquals(2, mid.sungChars)
        assertTrue(mid.progress in 0.49f..0.51f)
        assertTrue(mid.wordLevel)
        val plain = LyricHolder.stateAt(4_000)!!
        assertEquals(-1, plain.sungChars)
        assertTrue(plain.progress in 0.19f..0.21f)
        assertNull(LyricHolder.stateAt(500))
        LyricHolder.clear()
    }

    @Test
    fun downloaderNaming() {
        assertEquals("a_b_c", OnlineDownloader.sanitize("a/b:c"))
        assertEquals("flac", OnlineDownloader.guessExt("https://x.com/a.flac?token=1", null))
        assertEquals("m4a", OnlineDownloader.guessExt("https://x.com/a", "audio/mp4"))
        assertEquals("mp3", OnlineDownloader.guessExt("https://x.com/a", null))
        assertTrue(OnlineDownloader.downloadedId("/tmp/a.mp3") < -5_000_000_000_000L)
        assertEquals(
            OnlineDownloader.downloadedId("/tmp/a.mp3"),
            OnlineDownloader.downloadedId("/tmp/a.mp3"),
        )
    }
}
