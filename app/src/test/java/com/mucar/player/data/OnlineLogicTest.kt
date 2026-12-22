package com.mucar.player.data

import com.mucar.player.data.online.OnlineDownloader
import com.mucar.player.data.online.OnlineResolve
import com.mucar.player.data.online.OnlineSearch
import com.mucar.player.data.online.OnlineTrack
import com.mucar.player.data.online.OnlineTrackRef
import com.mucar.player.data.online.JsSourceHost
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
    ) = OnlineSearch.Result(
        source = source, sourceLabel = source, songId = songId, songmid = "mid-$songId",
        title = title, artist = artist, album = "叶惠美", durationMs = durationMs,
        coverUrl = "https://example.com/cover.jpg", alternates = alternates,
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

    private fun script(id: String, priority: Int, sources: List<String>) = JsSourceHost.Meta(
        id = id, name = id, version = "1", author = "", description = "",
        content = "// script", enabled = true, priority = priority,
        sources = sources, actions = listOf("musicUrl"),
    )

    @Test
    fun resolvePlanOrderingAndExclusion() {
        val altFar = OnlineSearch.Candidate("ne", "a", "mid-a", 200_000)
        val altNear = OnlineSearch.Candidate("kw", "b", "mid-b", 270_000)
        val main = result(alternates = listOf(altFar, altNear))
        val scripts = listOf(
            script("s1", 0, listOf("tx", "wy", "kw")),
            script("s2", 1, listOf("tx")),
        )
        val plan = OnlineResolve.plan(main, scripts)
        assertEquals("s1", plan[0].scriptId)
        assertEquals("tx", plan[0].lxSource)
        assertEquals("s2", plan[1].scriptId)
        val kwIndex = plan.indexOfFirst { it.lxSource == "kw" && !it.fallbackSearch }
        val neIndex = plan.indexOfFirst { it.lxSource == "wy" && !it.fallbackSearch }
        assertTrue(kwIndex in 0 until neIndex)
        assertTrue(plan.last().fallbackSearch)
        val excluded = OnlineResolve.plan(main, scripts, excludedKeys = setOf(plan[0].key))
        assertTrue(excluded.none { it.key == plan[0].key })
        val kgOnly = OnlineResolve.plan(result(source = "kg"), listOf(script("s3", 0, listOf("tx"))))
        assertTrue(kgOnly.all { it.fallbackSearch })
        // 1.4.12：精确已试过的平台不再排空 id 自搜兜底；无精确候选的平台保留
        val pruned = OnlineResolve.plan(
            result(alternates = listOf(OnlineSearch.Candidate("ne", "a", "", 269_000))),
            listOf(script("s4", 0, listOf("tx", "wy", "mg", "bili"))),
        )
        assertTrue(pruned.none { it.fallbackSearch && it.lxSource in setOf("tx", "wy") })
        assertEquals(
            setOf("mg", "bili"),
            pruned.filter { it.fallbackSearch }.map { it.lxSource }.toSet(),
        )
    }

    @Test
    fun resolvePlanDedupesSameNameAndCapsAttempts() {
        fun named(id: String, name: String, priority: Int) = JsSourceHost.Meta(
            id = id, name = name, version = "1", author = "", description = "",
            content = "// script", enabled = true, priority = priority,
            sources = listOf("tx", "wy", "kg", "kw", "mg", "bili"),
            actions = listOf("musicUrl"),
        )
        // 同名去重保留 priority 靠前
        val (kept, dropped) = OnlineResolve.dedupeScripts(
            listOf(
                named("a2", "长青SVIP音源", 5),
                named("a1", "长青SVIP音源", 1),
                named("b1", "万象音乐源", 2),
            ),
        )
        assertEquals(listOf("a1", "b1"), kept.map { it.id })
        assertEquals(1, dropped)

        // 24 个脚本全启用：尝试截断到 48，精确在前
        val many = (1..24).map { named("s$it", "脚本$it", it) }
        val main = result(
            alternates = listOf(
                OnlineSearch.Candidate("ne", "a", "", 269_000),
                OnlineSearch.Candidate("kg", "b", "hash", 269_000),
                OnlineSearch.Candidate("kw", "c", "cover.jpg", 269_000),
            ),
        )
        val plan = OnlineResolve.planDetailed(main, many)
        assertEquals(OnlineResolve.MAX_ATTEMPTS, plan.attempts.size)
        assertTrue(plan.totalBeforeCap > OnlineResolve.MAX_ATTEMPTS)
        assertTrue(plan.attempts.none { it.fallbackSearch })
        assertEquals(0, plan.dedupedScripts)
    }

    @Test
    fun resolvePlanUsesPlatformNativeId() {
        // Candidate.songmid 装的是 SourceHit.extra：QQ=songmid、酷狗=FileHash、
        // 网易为空、酷我是封面路径。给脚本的必须是各平台原生 ID。
        val main = result(
            source = "qq", songId = "qq-id",
            alternates = listOf(
                OnlineSearch.Candidate("ne", "wy-id", "", 269_000),
                OnlineSearch.Candidate("kg", "kg-id", "file-hash", 269_000),
                OnlineSearch.Candidate("kw", "kw-rid", "cover/path.jpg", 269_000),
            ),
        )
        val plan = OnlineResolve.plan(
            main, listOf(script("s1", 0, listOf("tx", "wy", "kg", "kw"))),
        ).filter { !it.fallbackSearch }
        val bySource = plan.associate { it.lxSource to it.songmid }
        assertEquals("mid-qq-id", bySource["tx"])
        assertEquals("wy-id", bySource["wy"])
        assertEquals("file-hash", bySource["kg"])
        assertEquals("kw-rid", bySource["kw"])
    }

    @Test
    fun raceFirstSuccessWins() = runBlocking {
        fun attempt(id: String) = ResolveAttempt(id, id, "//", "kw", id, "酷我")
        val attempts = listOf(attempt("a"), attempt("b"), attempt("c"), attempt("d"))
        val winner = OnlineResolve.race(attempts, window = 2, timeoutMs = 1_000) { a ->
            if (a.scriptId == "c") {
                ResolvedOnline("https://example.com/c.mp3", "酷我", "s", a.key)
            } else null
        }
        assertEquals("c", winner?.first?.scriptId)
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
