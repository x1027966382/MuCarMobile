package com.mucar.player.data

import com.mucar.player.data.online.JsSourceHost
import com.mucar.player.data.online.OnlineResolve
import com.mucar.player.data.online.OnlineSearch
import com.mucar.player.data.online.ResolveAttempt
import com.mucar.player.data.online.ResolvedOnline
import com.mucar.player.data.online.ScriptHealth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptHealthTest {

    private val now = 1_700_000_000_000L
    private val day = 24L * 60 * 60 * 1000

    private fun script(name: String, priority: Int) = JsSourceHost.Meta(
        id = name, name = name, version = "1", author = "", description = "",
        content = "// script", enabled = true, priority = priority,
        sources = listOf("tx"), actions = listOf("musicUrl"),
    )

    @Test
    fun tierRecentSuccessFirstConsecFailLast() {
        // 无记录中性
        assertEquals(1, ScriptHealth.tier(null, now))
        // 近期成功 -> 0；成功后连败 1 次仍 0，连败 3 次降到 2
        val ok = ScriptHealth.Record(okCount = 3, lastOkMs = now - day)
        assertEquals(0, ScriptHealth.tier(ok, now))
        assertEquals(0, ScriptHealth.tier(ok.copy(consecFail = 1, lastFailMs = now), now))
        assertEquals(2, ScriptHealth.tier(ok.copy(consecFail = 3, lastFailMs = now), now))
        // 成功太久以前 -> 中性
        assertEquals(1, ScriptHealth.tier(ok.copy(lastOkMs = now - 30 * day), now))
        // 从未成功连败 2 次 -> 2，连败 1 次中性
        assertEquals(2, ScriptHealth.tier(ScriptHealth.Record(failCount = 2, consecFail = 2), now))
        assertEquals(1, ScriptHealth.tier(ScriptHealth.Record(failCount = 1, consecFail = 1), now))
    }

    @Test
    fun updatedResetsConsecOnSuccess() {
        var r = ScriptHealth.updated(null, ScriptHealth.Outcome.TIMEOUT, now)
        r = ScriptHealth.updated(r, ScriptHealth.Outcome.PROBE_FAIL, now + 1)
        assertEquals(2, r.consecFail)
        assertEquals(2, r.failCount)
        r = ScriptHealth.updated(r, ScriptHealth.Outcome.SUCCESS, now + 2)
        assertEquals(0, r.consecFail)
        assertEquals(1, r.okCount)
        assertEquals(now + 2, r.lastOkMs)
    }

    @Test
    fun sortScriptsHealthThenPriority() {
        val scripts = listOf(
            script("bad", 0), script("neutral", 1),
            script("good", 2), script("good2", 3),
        )
        val records = mapOf(
            "bad" to ScriptHealth.Record(failCount = 5, consecFail = 5, lastFailMs = now),
            "good" to ScriptHealth.Record(okCount = 1, lastOkMs = now - day),
            "good2" to ScriptHealth.Record(okCount = 1, lastOkMs = now - day),
        )
        val sorted = ScriptHealth.sortScripts(scripts, records, now).map { it.name }
        // 近期成功在前（同档按 priority），中性居中，连续失败最后
        assertEquals(listOf("good", "good2", "neutral", "bad"), sorted)
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val records = mapOf(
            "长青SVIP音源" to ScriptHealth.Record(3, 5, 2, now, now + 1),
            "a|b\tc" to ScriptHealth.Record(0, 1, 1, 0L, now),
        )
        assertEquals(records, ScriptHealth.decode(ScriptHealth.encode(records)))
        assertTrue(ScriptHealth.decode(null).isEmpty())
        assertTrue(ScriptHealth.decode("garbage").isEmpty())
    }

    @Test
    fun planOrdersByHealth() {
        val result = OnlineSearch.Result(
            source = "qq", sourceLabel = "qq", songId = "1", songmid = "mid-1",
            title = "晴天", artist = "周杰伦", album = "", durationMs = 269_000,
            coverUrl = null,
        )
        val scripts = listOf(script("bad", 0), script("good", 1))
        val records = mapOf(
            "bad" to ScriptHealth.Record(failCount = 9, consecFail = 9, lastFailMs = now),
            "good" to ScriptHealth.Record(okCount = 2, lastOkMs = now - day),
        )
        val plan = OnlineResolve.planDetailed(
            result, scripts, healthRecords = records, nowMs = now,
        )
        assertEquals("good", plan.attempts.first().scriptName)
        assertEquals("bad", plan.attempts.last().scriptName)
    }

    @Test
    fun raceHardTimeoutSkipsBlockingAttempt() = runBlocking {
        fun attempt(id: String) = ResolveAttempt(id, id, "//", "tx", id, "QQ")
        val attempts = listOf(attempt("slow"), attempt("fast"))
        val timedOut = mutableListOf<String>()
        val started = System.currentTimeMillis()
        // window=1：slow 同步阻塞 5s（协程取消打不断），硬超时 300ms 应跳过它
        val winner = OnlineResolve.race(
            attempts, window = 1, timeoutMs = 300, budgetMs = 5_000,
            onAttemptTimeout = { timedOut += it.scriptId },
        ) { a ->
            if (a.scriptId == "slow") {
                Thread.sleep(5_000)
                null
            } else {
                ResolvedOnline("https://example.com/f.mp3", "QQ", "fast", a.key)
            }
        }
        val elapsed = System.currentTimeMillis() - started
        assertEquals("fast", winner?.first?.scriptId)
        assertEquals(listOf("slow"), timedOut)
        assertTrue("硬超时不应等阻塞结束 elapsed=${elapsed}ms", elapsed < 3_000)
    }

    @Test
    fun raceBudgetHardCap() = runBlocking {
        fun attempt(id: String) = ResolveAttempt(id, id, "//", "tx", id, "QQ")
        val attempts = (1..10).map { attempt("s$it") }
        var budgetHit = false
        val started = System.currentTimeMillis()
        val winner = OnlineResolve.race(
            attempts, window = 1, timeoutMs = 10_000, budgetMs = 600,
            onBudgetExceeded = { budgetHit = true },
        ) {
            Thread.sleep(5_000)
            null
        }
        val elapsed = System.currentTimeMillis() - started
        assertNull(winner)
        assertTrue(budgetHit)
        assertTrue("总预算应封顶 elapsed=${elapsed}ms", elapsed < 3_000)
    }
}
