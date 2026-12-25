package com.mucar.player.data

import com.mucar.player.data.online.PluginStore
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

    private fun plugin(name: String, priority: Int) = PluginStore.Meta(
        id = name, name = name, version = "1", author = "", description = "",
        content = "// plugin", enabled = true, priority = priority,
        sources = listOf("mf:$name"), actions = listOf("search", "musicUrl"),
    )

    private fun mfResult(primary: String, alternates: List<String>) =
        OnlineSearch.Result(
            source = "mf:$primary", sourceLabel = primary, songId = "1", songmid = "",
            title = "晴天", artist = "周杰伦", album = "", durationMs = 269_000,
            coverUrl = null, mfScriptId = primary, mfItemJson = "{}",
            alternates = alternates.map {
                OnlineSearch.Candidate(
                    "mf:$it", "item-$it", "", 269_000,
                    mfScriptId = it, mfItemJson = "{}", label = it,
                )
            },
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
    fun sortPluginsHealthThenPriority() {
        val plugins = listOf(
            plugin("bad", 0), plugin("neutral", 1),
            plugin("good", 2), plugin("good2", 3),
        )
        val records = mapOf(
            "bad" to ScriptHealth.Record(failCount = 5, consecFail = 5, lastFailMs = now),
            "good" to ScriptHealth.Record(okCount = 1, lastOkMs = now - day),
            "good2" to ScriptHealth.Record(okCount = 1, lastOkMs = now - day),
        )
        val sorted = ScriptHealth.sortPlugins(plugins, records, now).map { it.name }
        // 近期成功在前（同档按 priority），中性居中，连续失败最后
        assertEquals(listOf("good", "good2", "neutral", "bad"), sorted)
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val records = mapOf(
            "长青SVIP插件" to ScriptHealth.Record(3, 5, 2, now, now + 1),
            "a|b\tc" to ScriptHealth.Record(0, 1, 1, 0L, now),
        )
        assertEquals(records, ScriptHealth.decode(ScriptHealth.encode(records)))
        assertTrue(ScriptHealth.decode(null).isEmpty())
        assertTrue(ScriptHealth.decode("garbage").isEmpty())
    }

    @Test
    fun planOrdersByHealth() {
        val result = mfResult("bad", listOf("good"))
        val plugins = listOf(plugin("bad", 0), plugin("good", 1))
        val records = mapOf(
            "bad|mf:bad" to ScriptHealth.Record(failCount = 9, consecFail = 9, lastFailMs = now),
            "good|mf:good" to ScriptHealth.Record(okCount = 2, lastOkMs = now - day),
        )
        val plan = OnlineResolve.planDetailed(
            result, plugins, healthRecords = records, nowMs = now,
        )
        assertEquals("good", plan.attempts.first().pluginName)
        assertEquals("bad", plan.attempts.last().pluginName)
    }

    @Test
    fun healthPutsSuccessfulPluginInFirstBatch() {
        // 一堆连败插件排前面，近期成功的插件 priority 靠后也必须进第一批
        val dead = (0..7).map { "dead$it" }
        val result = mfResult(dead[0], dead.drop(1) + "安妮")
        val plugins = dead.mapIndexed { i, n -> plugin(n, i) } + plugin("安妮", 20)
        val records = mapOf(
            "安妮|mf:安妮" to ScriptHealth.Record(okCount = 3, lastOkMs = now - day),
        ) + dead.associate {
            "$it|mf:$it" to ScriptHealth.Record(failCount = 4, consecFail = 4, lastFailMs = now)
        }
        val plan = OnlineResolve.planDetailed(
            result, plugins, healthRecords = records, nowMs = now,
        )
        val firstBatch = plan.attempts.take(OnlineResolve.RACE_WINDOW).map { it.pluginName }
        assertTrue("安妮 应进第一批: $firstBatch", "安妮" in firstBatch)
        assertEquals("安妮", plan.attempts.first().pluginName)
    }

    @Test
    fun exactAttemptsKeepCandidateOrderWithinTier() {
        val names = (0..5).map { "s$it" }
        val result = mfResult(names[0], names.drop(1))
        val plugins = names.mapIndexed { i, n -> plugin(n, i) }
        val plan = OnlineResolve.planDetailed(
            result, plugins, healthRecords = emptyMap(), nowMs = now,
        )
        assertEquals(names, plan.attempts.map { it.pluginName })
        assertTrue(plan.attempts.none { it.fallbackSearch })
    }

    @Test
    fun legacyPluginLevelRecordStillApplies() {
        // 旧数据 key 只有插件名：组合无记录时回退旧记录定档
        val records = mapOf(
            "安妮" to ScriptHealth.Record(okCount = 5, lastOkMs = now - day),
            "长青" to ScriptHealth.Record(failCount = 9, consecFail = 9, lastFailMs = now),
        )
        assertEquals(0, ScriptHealth.tierFor(records, "安妮", "mf:安妮", now))
        assertEquals(2, ScriptHealth.tierFor(records, "长青", "mf:长青", now))
        // 组合记录优先于旧插件级记录
        val mixed = records + ("安妮|mf:安妮" to
            ScriptHealth.Record(failCount = 4, consecFail = 4, lastFailMs = now))
        assertEquals(2, ScriptHealth.tierFor(mixed, "安妮", "mf:安妮", now))
        assertEquals(0, ScriptHealth.tierFor(mixed, "安妮", "mf:other", now))
        // 编解码往返保留组合 key
        val combo = mapOf("安妮|mf:安妮" to ScriptHealth.Record(3, 1, 0, now, now))
        assertEquals(combo, ScriptHealth.decode(ScriptHealth.encode(combo)))
    }

    @Test
    fun raceSimulatedSlowFailFastWin() = runBlocking {
        // 健康排序把快插件放进第一批，竞速不等慢插件阻塞结束
        val dead = (0..5).map { "dead$it" }
        val result = mfResult(dead[0], dead.drop(1) + "安妮")
        val plugins = dead.mapIndexed { i, n -> plugin(n, i) } + plugin("安妮", 20)
        val records = mapOf(
            "安妮|mf:安妮" to ScriptHealth.Record(okCount = 3, lastOkMs = now - day),
        )
        val plan = OnlineResolve.planDetailed(
            result, plugins, healthRecords = records, nowMs = now,
        )
        val started = System.currentTimeMillis()
        val winner = OnlineResolve.race(
            plan.attempts, window = OnlineResolve.RACE_WINDOW,
            timeoutMs = 2_000, budgetMs = 10_000,
        ) { a ->
            if (a.pluginName == "安妮") {
                ResolvedOnline("https://example.com/a.mp3", "安妮", a.pluginName, a.key)
            } else {
                Thread.sleep(3_000)
                null
            }
        }
        val elapsed = System.currentTimeMillis() - started
        assertEquals("安妮", winner?.first?.pluginName)
        assertTrue("快成功不应等慢阻塞 elapsed=${elapsed}ms", elapsed < 2_000)
    }

    @Test
    fun raceHardTimeoutSkipsBlockingAttempt() = runBlocking {
        fun attempt(id: String) = ResolveAttempt(id, id, "mf:$id", id, id)
        val attempts = listOf(attempt("slow"), attempt("fast"))
        val timedOut = mutableListOf<String>()
        val started = System.currentTimeMillis()
        // window=1：slow 同步阻塞 5s（协程取消打不断），硬超时 300ms 应跳过它
        val winner = OnlineResolve.race(
            attempts, window = 1, timeoutMs = 300, budgetMs = 5_000,
            onAttemptTimeout = { timedOut += it.pluginId },
        ) { a ->
            if (a.pluginId == "slow") {
                Thread.sleep(5_000)
                null
            } else {
                ResolvedOnline("https://example.com/f.mp3", "QQ", "fast", a.key)
            }
        }
        val elapsed = System.currentTimeMillis() - started
        assertEquals("fast", winner?.first?.pluginId)
        assertEquals(listOf("slow"), timedOut)
        assertTrue("硬超时不应等阻塞结束 elapsed=${elapsed}ms", elapsed < 3_000)
    }

    @Test
    fun raceBudgetHardCap() = runBlocking {
        fun attempt(id: String) = ResolveAttempt(id, id, "mf:$id", id, id)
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
        // 近期成功但平均 9s：降到中性档，快插件先进窗口
        assertEquals(1, ScriptHealth.tier(slow, now))
        val fast = ScriptHealth.updated(slow, ScriptHealth.Outcome.SUCCESS, now, 300)
        assertTrue(fast.avgLatencyMs < 9_000L)
        val combo = mapOf("慢源|mf:慢源" to slow)
        assertEquals(combo, ScriptHealth.decode(ScriptHealth.encode(combo)))
        // 旧 6 字段格式兼容
        val b64 = java.util.Base64.getEncoder()
            .encodeToString("旧源|mf:旧源".toByteArray(Charsets.UTF_8))
        val legacy = ScriptHealth.decode("$b64\t3\t1\t0\t$now\t$now")
        assertEquals(0L, legacy["旧源|mf:旧源"]!!.avgLatencyMs)
    }

    @Test
    fun raceSlidingWindowReplenishesOnFastFailure() = runBlocking {
        fun attempt(id: String) = ResolveAttempt(id, id, "mf:$id", id, id)
        // window=2：一路慢阻塞、一路快失败，第三路应立即补位成功，
        // 不等整批（旧分批要等慢路 12s 超时才开下一批）
        val attempts = listOf(attempt("slow"), attempt("busy"), attempt("winner"))
        val started = System.currentTimeMillis()
        val winner = OnlineResolve.race(
            attempts, window = 2, timeoutMs = 10_000, budgetMs = 20_000,
        ) { a ->
            when (a.pluginId) {
                "slow" -> { Thread.sleep(5_000); null }
                "busy" -> null // 闸门繁忙快速跳过
                else -> ResolvedOnline("https://example.com/w.mp3", "QQ", "winner", a.key)
            }
        }
        val elapsed = System.currentTimeMillis() - started
        assertEquals("winner", winner?.first?.pluginId)
        assertTrue("补位不应等慢路 elapsed=${elapsed}ms", elapsed < 3_000)
    }
}
