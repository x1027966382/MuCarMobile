package com.mucar.player.data

import com.mucar.player.data.online.DirectLinkProbe
import com.mucar.player.data.online.OnlineResolve
import com.mucar.player.data.online.PlayQuality
import com.mucar.player.data.online.ResolveAttempt
import com.mucar.player.data.online.ResolvedOnline
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayQualityTest {

    @Test
    fun `档位高低排序`() {
        assertTrue(PlayQuality.rank("flac24bit") > PlayQuality.rank("flac"))
        assertTrue(PlayQuality.rank("flac") > PlayQuality.rank("320k"))
        assertTrue(PlayQuality.rank("320k") > PlayQuality.rank("192k"))
        assertTrue(PlayQuality.rank("192k") > PlayQuality.rank("128k"))
    }

    @Test
    fun `声明最高档取最高未声明为null`() {
        assertEquals("flac", PlayQuality.declaredMax(listOf("128k", "flac", "320k")))
        assertEquals("320k", PlayQuality.declaredMax(listOf("320K", "ape")))
        assertNull(PlayQuality.declaredMax(emptyList()))
        assertNull(PlayQuality.declaredMax(null))
    }

    @Test
    fun `flac按格式判无损档`() {
        val e = PlayQuality.estimate(
            "https://x.com/a.flac?token=1", null, 30_000_000, 240_000,
        )
        assertEquals("flac", e.tier)
        assertEquals("FLAC", e.format)
        val e2 = PlayQuality.estimate(
            "https://x.com/stream?id=1", "audio/flac", -1, 240_000,
        )
        assertEquals("flac", e2.tier)
    }

    @Test
    fun `有损按平均码率落档`() {
        // 4 分钟：320kbps≈9.6MB，128kbps≈3.84MB
        assertEquals(
            "320k",
            PlayQuality.estimate("https://x.com/a.mp3", "audio/mpeg", 9_600_000, 240_000).tier,
        )
        assertEquals(
            "128k",
            PlayQuality.estimate("https://x.com/a.mp3", "audio/mpeg", 3_840_000, 240_000).tier,
        )
        assertEquals(
            "192k",
            PlayQuality.estimate("https://x.com/a.m4a", null, 5_760_000, 240_000).tier,
        )
    }

    @Test
    fun `高码率无后缀判无损不标320k`() {
        // 真机日志：842/1018/2427/2735kbps 曾误标 320k
        fun tier(kbps: Int): String? {
            val bytes = kbps * 1000L * 240 / 8
            return PlayQuality.estimate("https://x.com/stream?id=1", null, bytes, 240_000).tier
        }
        assertEquals("flac", tier(842))
        assertEquals("flac", tier(1018))
        assertEquals("flac24bit", tier(2427))
        assertEquals("flac24bit", tier(2735))
        assertEquals("320k", tier(320))
    }

    @Test
    fun `估不出返回null不误判`() {
        assertNull(PlayQuality.estimate("https://x.com/a", null, -1, 240_000).tier)
        assertNull(PlayQuality.estimate("https://x.com/a.mp3", null, 9_600_000, 0).tier)
    }

    @Test
    fun `短等判定`() {
        // 当前 128k、所选 320k、还有声明 flac 的未完成尝试 -> 等
        assertTrue(PlayQuality.shouldHold("320k", "128k", listOf("flac")))
        // 未声明按可能支持所选档 -> 等
        assertTrue(PlayQuality.shouldHold("320k", "128k", listOf(null)))
        // 未完成尝试最高也只有 128k -> 不等
        assertFalse(PlayQuality.shouldHold("320k", "128k", listOf("128k")))
        // 已达所选档 -> 不等
        assertFalse(PlayQuality.shouldHold("320k", "320k", listOf("flac")))
        assertFalse(PlayQuality.shouldHold("320k", "flac", listOf("flac24bit")))
        // 估不出实际档 -> 不等，避免拖慢首播
        assertFalse(PlayQuality.shouldHold("320k", null, listOf("flac")))
        // 没有未完成尝试 -> 不等
        assertFalse(PlayQuality.shouldHold("320k", "128k", emptyList()))
    }

    @Test
    fun `探活总长解析`() {
        assertEquals(9_600_000L, DirectLinkProbe.totalLength(206, "bytes 0-1/9600000", 2))
        assertEquals(9_600_000L, DirectLinkProbe.totalLength(200, null, 9_600_000))
        // 206 的 Content-Length 是分片长，不能当总长
        assertEquals(-1L, DirectLinkProbe.totalLength(206, null, 2))
        assertEquals(-1L, DirectLinkProbe.totalLength(206, "bytes 0-1/*", 2))
    }

    @Test
    fun `实际音质文案`() {
        val e = PlayQuality.estimate("https://x.com/a.mp3", null, 9_600_000, 240_000)
        assertTrue(PlayQuality.actualLabel(e, "320k").contains("320k"))
        val unknown = PlayQuality.Estimate(null)
        assertTrue(PlayQuality.actualLabel(unknown, "flac").contains("实际未知"))
    }

    private fun attempt(id: String, declared: String?) =
        ResolveAttempt(id, id, "//", "kw", id, "酷我", declaredMaxQuality = declared)

    private fun resolved(id: String, tier: String?) = ResolvedOnline(
        url = "https://example.com/$id", platformLabel = "酷我",
        scriptName = id, attemptKey = id, quality = "320k", actualQuality = tier,
    )

    @Test
    fun `竞速低档先到短等高档`() = runBlocking {
        val attempts = listOf(attempt("low", "128k"), attempt("high", "flac"))
        val winner = OnlineResolve.race(
            attempts, window = 2, timeoutMs = 5_000,
            holdWindowMs = 1_500,
            scoreOf = { PlayQuality.rank(it.actualQuality ?: "320k") },
            shouldHold = { r, pending ->
                PlayQuality.shouldHold("320k", r.actualQuality, pending.map { it.declaredMaxQuality })
            },
        ) { a ->
            if (a.scriptId == "high") delay(300)
            resolved(a.scriptId, if (a.scriptId == "high") "flac" else "128k")
        }
        assertEquals("high", winner?.first?.scriptId)
    }

    @Test
    fun `竞速短等超时用已有低档`() = runBlocking {
        val attempts = listOf(attempt("low", "128k"), attempt("slow", "flac"))
        val started = System.currentTimeMillis()
        val winner = OnlineResolve.race(
            attempts, window = 2, timeoutMs = 10_000,
            holdWindowMs = 400,
            scoreOf = { PlayQuality.rank(it.actualQuality ?: "320k") },
            shouldHold = { r, pending ->
                PlayQuality.shouldHold("320k", r.actualQuality, pending.map { it.declaredMaxQuality })
            },
        ) { a ->
            if (a.scriptId == "slow") delay(5_000)
            resolved(a.scriptId, if (a.scriptId == "slow") "flac" else "128k")
        }
        assertEquals("low", winner?.first?.scriptId)
        // 短等窗口封顶，不等慢脚本跑完
        assertTrue(System.currentTimeMillis() - started < 3_000)
    }

    @Test
    fun `竞速已达所选档不等待`() = runBlocking {
        val attempts = listOf(attempt("ok", "320k"), attempt("slow", "flac"))
        val started = System.currentTimeMillis()
        val winner = OnlineResolve.race(
            attempts, window = 2, timeoutMs = 10_000,
            holdWindowMs = 5_000,
            scoreOf = { PlayQuality.rank(it.actualQuality ?: "320k") },
            shouldHold = { r, pending ->
                PlayQuality.shouldHold("320k", r.actualQuality, pending.map { it.declaredMaxQuality })
            },
        ) { a ->
            if (a.scriptId == "slow") delay(5_000)
            resolved(a.scriptId, if (a.scriptId == "slow") "flac" else "320k")
        }
        assertEquals("ok", winner?.first?.scriptId)
        assertTrue(System.currentTimeMillis() - started < 2_000)
    }
}
