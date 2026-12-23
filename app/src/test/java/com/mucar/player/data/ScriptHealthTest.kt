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

    private fun script(
        name: String,
        priority: Int,
        sources: List<String> = listOf("tx"),
    ) = JsSourceHost.Meta(
        id = name, name = name, version = "1", author = "", description = "",
        content = "// script", enabled = true, priority = priority,
        sources = sources, actions = listOf("musicUrl"),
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
            "bad|tx" to ScriptHealth.Record(failCount = 9, consecFail = 9, lastFailMs = now),
            "good|tx" to ScriptHealth.Record(okCount = 2, lastOkMs = now - day),
        )
        val plan = OnlineResolve.planDetailed(
            result, scripts, healthRecords = records, nowMs = now,
        )
        assertEquals("good", plan.attempts.first().scriptName)
        assertEquals("bad", plan.attempts.last().scriptName)
    }

    @Test
    fun platformHealthPutsSuccessfulComboInFirstBatch() {
        // 复刻 1.4.14 日志：主候选 QQ，一堆脚本 tx 全死，安妮[kw]/杰翔[wy]
        // 是证明能播的组合。健康细化+跨平台交错后两者必须进第一批（前 4）。
        val result = OnlineSearch.Result(
            source = "qq", sourceLabel = "qq", songId = "1", songmid = "mid-1",
            title = "快乐崇拜", artist = "潘玮柏", album = "", durationMs = 262_000,
            coverUrl = null,
            alternates = listOf(
                OnlineSearch.Candidate("kw", "kw-1", "", 262_000),
                OnlineSearch.Candidate("ne", "wy-1", "", 262_000),
            ),
        )
        val scripts = (0..7).map { script("txDead$it", it) } + listOf(
            script("安妮", 20, listOf("tx", "kw")),
            script("杰翔", 21, listOf("tx", "wy")),
        )
        val records = mapOf(
            "安妮|kw" to ScriptHealth.Record(okCount = 3, lastOkMs = now - day),
            "安妮|tx" to ScriptHealth.Record(failCount = 4, consecFail = 4, lastFailMs = now),
            "杰翔|wy" to ScriptHealth.Record(okCount = 2, lastOkMs = now - day),
        )
        val plan = OnlineResolve.planDetailed(
            result, scripts, healthRecords = records, nowMs = now,
        )
        val firstBatch = plan.attempts.take(OnlineResolve.RACE_WINDOW)
            .map { "${it.scriptName}[${it.lxSource}]" }
        assertTrue("安妮[kw] 应进第一批: $firstBatch", "安妮[kw]" in firstBatch)
        assertTrue("杰翔[wy] 应进第一批: $firstBatch", "杰翔[wy]" in firstBatch)
        // 安妮[tx] 连败组合应排到中性 tx 之后
        val names = plan.attempts.map { "${it.scriptName}[${it.lxSource}]" }
        assertTrue(names.indexOf("安妮[tx]") > names.indexOf("txDead0[tx]"))
    }

    @Test
    fun exactAttemptsInterleavePlatformsWithinTier() {
        // 无健康记录（全中性档）：前几批必须覆盖不同平台，不再平台分块
        val result = OnlineSearch.Result(
            source = "qq", sourceLabel = "qq", songId = "1", songmid = "mid-1",
            title = "晴天", artist = "周杰伦", album = "", durationMs = 269_000,
            coverUrl = null,
            alternates = listOf(
                OnlineSearch.Candidate("kw", "kw-1", "", 269_000),
                OnlineSearch.Candidate("ne", "wy-1", "", 269_000),
            ),
        )
        val scripts = (0..5).map { script("s$it", it, listOf("tx", "kw", "wy")) }
        val plan = OnlineResolve.planDetailed(
            result, scripts, healthRecords = emptyMap(), nowMs = now,
        )
        val firstBatchPlatforms = plan.attempts.take(OnlineResolve.RACE_WINDOW)
            .map { it.lxSource }.toSet()
        assertEquals(setOf("tx", "kw", "wy"), firstBatchPlatforms)
        // 同平台内保持 priority 顺序
        val txOrder = plan.attempts.filter { it.lxSource == "tx" }.map { it.scriptName }
        assertEquals((0..5).map { "s$it" }, txOrder)
    }

    @Test
    fun legacyScriptLevelRecordStillApplies() {
        // 旧数据 key 只有脚本名：组合无记录时回退旧记录定档
        val records = mapOf(
            "安妮" to ScriptHealth.Record(okCount = 5, lastOkMs = now - day),
            "长青" to ScriptHealth.Record(failCount = 9, consecFail = 9, lastFailMs = now),
        )
        assertEquals(0, ScriptHealth.tierFor(records, "安妮", "kw", now))
        assertEquals(2, ScriptHealth.tierFor(records, "长青", "tx", now))
        // 组合记录优先于旧脚本级记录
        val mixed = records + ("安妮|tx" to
            ScriptHealth.Record(failCount = 4, consecFail = 4, lastFailMs = now))
        assertEquals(2, ScriptHealth.tierFor(mixed, "安妮", "tx", now))
        assertEquals(0, ScriptHealth.tierFor(mixed, "安妮", "kw", now))
        // 编解码往返保留组合 key
        val combo = mapOf("安妮|kw" to ScriptHealth.Record(3, 1, 0, now, now))
        assertEquals(combo, ScriptHealth.decode(ScriptHealth.encode(combo)))
    }

    @Test
    fun raceSimulatedTxSlowFailKwFastWin() = runBlocking {
        // 模拟一轮竞速：tx 全慢失败（阻塞 3s），kw 快成功。
        // 交错计划下 kw 在第一批，应快速命中，不等 tx 阻塞结束。
        val result = OnlineSearch.Result(
            source = "qq", sourceLabel = "qq", songId = "1", songmid = "mid-1",
            title = "快乐崇拜", artist = "潘玮柏", album = "", durationMs = 262_000,
            coverUrl = null,
            alternates = listOf(OnlineSearch.Candidate("kw", "kw-1", "", 262_000)),
        )
        val scripts = (0..5).map { script("txDead$it", it) } +
            script("安妮", 20, listOf("tx", "kw"))
        val records = mapOf(
            "安妮|kw" to ScriptHealth.Record(okCount = 3, lastOkMs = now - day),
        )
        val plan = OnlineResolve.planDetailed(
            result, scripts, healthRecords = records, nowMs = now,
        )
        val started = System.currentTimeMillis()
        val winner = OnlineResolve.race(
            plan.attempts, window = OnlineResolve.RACE_WINDOW,
            timeoutMs = 2_000, budgetMs = 10_000,
        ) { a ->
            if (a.lxSource == "kw") {
                ResolvedOnline("https://example.com/kw.mp3", "酷我", a.scriptName, a.key)
            } else {
                Thread.sleep(3_000)
                null
            }
        }
        val elapsed = System.currentTimeMillis() - started
        assertEquals("安妮", winner?.first?.scriptName)
        assertEquals("kw", winner?.first?.lxSource)
        assertTrue("kw 快成功不应等 tx 阻塞 elapsed=${elapsed}ms", elapsed < 2_000)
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

    @Test
    fun slowSuccessDemotedAndLatencyRoundTrips() {
        val slow = ScriptHealth.updated(
            null, ScriptHealth.Outcome.SUCCESS, now, latencyMs = 9_000,
        )
        assertEquals(9_000L, slow.avgLatencyMs)
        // 近期成功但平均 9s：降到中性档，快音源先进窗口
        assertEquals(1, ScriptHealth.tier(slow, now))
        val fast = ScriptHealth.updated(slow, ScriptHealth.Outcome.SUCCESS, now, 300)
        assertTrue(fast.avgLatencyMs < 9_000L)
        val combo = mapOf("慢源|kw" to slow)
        assertEquals(combo, ScriptHealth.decode(ScriptHealth.encode(combo)))
        // 旧 6 字段格式兼容
        val b64 = java.util.Base64.getEncoder()
            .encodeToString("旧源|kw".toByteArray(Charsets.UTF_8))
        val legacy = ScriptHealth.decode("$b64\t3\t1\t0\t$now\t$now")
        assertEquals(0L, legacy["旧源|kw"]!!.avgLatencyMs)
    }

    @Test
    fun raceSlidingWindowReplenishesOnFastFailure() = runBlocking {
        fun attempt(id: String) = ResolveAttempt(id, id, "//", "tx", id, "QQ")
        // window=2：一路慢阻塞、一路快失败，第三路应立即补位成功，
        // 不等整批（旧分批要等慢路 12s 超时才开下一批）
        val attempts = listOf(attempt("slow"), attempt("busy"), attempt("winner"))
        val started = System.currentTimeMillis()
        val winner = OnlineResolve.race(
            attempts, window = 2, timeoutMs = 10_000, budgetMs = 20_000,
        ) { a ->
            when (a.scriptId) {
                "slow" -> { Thread.sleep(5_000); null }
                "busy" -> null // 闸门繁忙快速跳过
                else -> ResolvedOnline("https://example.com/w.mp3", "QQ", "winner", a.key)
            }
        }
        val elapsed = System.currentTimeMillis() - started
        assertEquals("winner", winner?.first?.scriptId)
        assertTrue("补位不应等慢路 elapsed=${elapsed}ms", elapsed < 3_000)
    }
}
