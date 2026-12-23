package com.mucar.player.data

import com.mucar.player.data.online.JsSourceHost
import com.mucar.player.data.online.OnlineResolve
import com.mucar.player.data.online.OnlineSearch
import com.mucar.player.data.online.ScriptAutoDisable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptAutoDisableTest {

    private fun script(
        id: String = "s1",
        sources: List<String> = listOf("tx", "kw"),
        enabled: Boolean = true,
        disabled: List<String> = emptyList(),
        autoDisabledPlatforms: List<String> = emptyList(),
        autoDisabled: Boolean = false,
    ) = JsSourceHost.Meta(
        id = id, name = id, version = "1", author = "", description = "",
        content = "// script", enabled = enabled, sources = sources,
        actions = listOf("musicUrl"), disabledPlatforms = disabled,
        autoDisabledPlatforms = autoDisabledPlatforms, autoDisabled = autoDisabled,
    )

    private fun fail(
        lx: String,
        kind: ScriptAutoDisable.FailKind = ScriptAutoDisable.FailKind.SCRIPT,
        id: String = "s1",
    ) = ScriptAutoDisable.Failure(id, id, lx, kind)

    @Test
    fun classifyNetworkVsScriptVsTimeout() {
        assertEquals(
            ScriptAutoDisable.FailKind.NETWORK,
            ScriptAutoDisable.classify("JS 音源异常: 网络请求失败"),
        )
        assertEquals(
            ScriptAutoDisable.FailKind.NETWORK,
            ScriptAutoDisable.classify("Unable to resolve host"),
        )
        assertEquals(
            ScriptAutoDisable.FailKind.TIMEOUT,
            ScriptAutoDisable.classify("JS 音源超时"),
        )
        // 后端明确报错 = 脚本类
        assertEquals(
            ScriptAutoDisable.FailKind.SCRIPT,
            ScriptAutoDisable.classify("Error: 领取网关票据失败: Cannot GET /v1/gateway/ticket"),
        )
        assertEquals(
            ScriptAutoDisable.FailKind.SCRIPT,
            ScriptAutoDisable.classify("直链不可用 HTTP 403"),
        )
        // JS 闸门繁忙是本机并发挤占，不计数误关
        assertEquals(
            ScriptAutoDisable.FailKind.NETWORK,
            ScriptAutoDisable.classify("JS 引擎繁忙"),
        )
    }

    @Test
    fun countableSuppressesOfflineBatch() {
        val network = ScriptAutoDisable.FailKind.NETWORK
        val timeout = ScriptAutoDisable.FailKind.TIMEOUT
        // 全员网络错/超时且无赢家：整体断网嫌疑，全部不计数
        assertTrue(
            ScriptAutoDisable.countable(
                listOf(fail("tx", network), fail("kw", timeout)), hasWinner = false,
            ).isEmpty(),
        )
        // 有赢家：超时计数，网络错仍不计数
        val counted = ScriptAutoDisable.countable(
            listOf(fail("tx", network), fail("kw", timeout)), hasWinner = true,
        )
        assertEquals(listOf("kw"), counted.map { it.lx })
        // 有脚本类失败证明网络通：超时也计数
        val counted2 = ScriptAutoDisable.countable(
            listOf(fail("tx"), fail("kw", timeout)), hasWinner = false,
        )
        assertEquals(2, counted2.size)
    }

    @Test
    fun thresholdAutoDisablesPlatformThenScript() {
        var streaks = emptyMap<String, ScriptAutoDisable.Streak>()
        var scripts = listOf(script())
        // 单次/两次失败不关
        repeat(2) { i ->
            val (s, sc, ev) = ScriptAutoDisable.applyFailures(
                streaks, scripts, listOf(fail("tx")), songKey = "歌$i",
            )
            streaks = s; scripts = sc
            assertTrue(ev.isEmpty())
            assertTrue(scripts[0].enabled)
            assertTrue(scripts[0].disabledPlatforms.isEmpty())
        }
        // 第三首仍失败：tx 自动关闭，kw 还在，音源不关
        val (s3, sc3, ev3) = ScriptAutoDisable.applyFailures(
            streaks, scripts, listOf(fail("tx")), songKey = "歌3",
        )
        streaks = s3; scripts = sc3
        assertEquals(1, ev3.size)
        assertFalse(ev3[0].scriptDisabled)
        assertEquals(listOf("tx"), scripts[0].disabledPlatforms)
        assertEquals(listOf("tx"), scripts[0].autoDisabledPlatforms)
        assertTrue(scripts[0].enabled)
        // kw 再连败 3 首：全部平台关 -> 音源整体自动关闭
        repeat(3) { i ->
            val (s, sc, ev) = ScriptAutoDisable.applyFailures(
                streaks, scripts, listOf(fail("kw")), songKey = "kw歌$i",
            )
            streaks = s; scripts = sc
            if (i == 2) {
                assertEquals(1, ev.size)
                assertTrue(ev[0].scriptDisabled)
            }
        }
        assertFalse(scripts[0].enabled)
        assertTrue(scripts[0].autoDisabled)
    }

    @Test
    fun sameSongRetriesCountOnce() {
        var streaks = emptyMap<String, ScriptAutoDisable.Streak>()
        var scripts = listOf(script())
        // 同一首歌降档/换源多轮失败只计一次，不会一首歌就自动关闭
        repeat(5) {
            val (s, sc, ev) = ScriptAutoDisable.applyFailures(
                streaks, scripts, listOf(fail("tx")), songKey = "同一首",
            )
            streaks = s; scripts = sc
            assertTrue(ev.isEmpty())
        }
        assertEquals(1, streaks.values.single().count)
    }

    @Test
    fun manualReenablePlatformAndScript() {
        val dead = script(
            enabled = false, disabled = listOf("tx", "kw"),
            autoDisabledPlatforms = listOf("tx", "kw"), autoDisabled = true,
        )
        // 手动开一个平台：音源恢复启用，另一平台仍自动关闭
        val one = ScriptAutoDisable.setPlatformEnabled(dead, "kw", true)
        assertTrue(one.enabled)
        assertFalse(one.autoDisabled)
        assertEquals(listOf("tx"), one.disabledPlatforms)
        assertEquals(listOf("tx"), one.autoDisabledPlatforms)
        // 手动开音源：自动关闭的平台全恢复
        val all = ScriptAutoDisable.setScriptEnabled(dead, true)
        assertTrue(all.enabled)
        assertTrue(all.disabledPlatforms.isEmpty())
        assertTrue(all.autoDisabledPlatforms.isEmpty())
        // 手动关的平台，开音源时不被恢复
        val manual = script(
            enabled = false, disabled = listOf("tx", "kw"),
            autoDisabledPlatforms = listOf("kw"), autoDisabled = true,
        )
        val restored = ScriptAutoDisable.setScriptEnabled(manual, true)
        assertEquals(listOf("tx"), restored.disabledPlatforms)
        // 手动关平台不打自动标记
        val off = ScriptAutoDisable.setPlatformEnabled(script(), "tx", false)
        assertEquals(listOf("tx"), off.disabledPlatforms)
        assertTrue(off.autoDisabledPlatforms.isEmpty())
    }

    @Test
    fun planSkipsDisabledPlatforms() {
        val result = OnlineSearch.Result(
            source = "qq", sourceLabel = "qq", songId = "1", songmid = "mid-1",
            title = "晴天", artist = "周杰伦", album = "", durationMs = 269_000,
            coverUrl = null,
            alternates = listOf(OnlineSearch.Candidate("kw", "kw-1", "", 269_000)),
        )
        val scripts = listOf(
            script("s1", listOf("tx", "kw"), disabled = listOf("tx")),
            script("s2", listOf("tx")),
        )
        val plan = OnlineResolve.planDetailed(
            result, scripts, healthRecords = emptyMap(), nowMs = 0L,
        )
        // s1 的 tx 已关不进计划（含自搜兜底），kw 精确尝试在；s2 tx 在
        assertTrue(plan.attempts.none { it.scriptId == "s1" && it.lxSource == "tx" })
        assertTrue(plan.attempts.any { it.scriptId == "s1" && it.lxSource == "kw" })
        assertTrue(plan.attempts.any { it.scriptId == "s2" && it.lxSource == "tx" })
    }

    @Test
    fun encodeDecodeRoundTrip() {
        val streaks = mapOf(
            "s1|tx" to ScriptAutoDisable.Streak(2, "晴天|周杰伦"),
            "s2|kw" to ScriptAutoDisable.Streak(1, ""),
        )
        assertEquals(streaks, ScriptAutoDisable.decode(ScriptAutoDisable.encode(streaks)))
        assertTrue(ScriptAutoDisable.decode(null).isEmpty())
        assertTrue(ScriptAutoDisable.decode("garbage").isEmpty())
    }
}
