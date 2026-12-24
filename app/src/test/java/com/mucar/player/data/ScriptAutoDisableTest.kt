package com.mucar.player.data

import com.mucar.player.data.online.PluginStore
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
        sources: List<String> = listOf("mf:a", "mf:b"),
        enabled: Boolean = true,
        disabled: List<String> = emptyList(),
        autoDisabledPlatforms: List<String> = emptyList(),
        autoDisabled: Boolean = false,
    ) = PluginStore.Meta(
        id = id, name = id, version = "1", author = "", description = "",
        content = "// script", enabled = enabled, sources = sources,
        actions = listOf("musicUrl"), disabledPlatforms = disabled,
        autoDisabledPlatforms = autoDisabledPlatforms, autoDisabled = autoDisabled,
    )

    private fun fail(
        source: String,
        kind: ScriptAutoDisable.FailKind = ScriptAutoDisable.FailKind.SCRIPT,
        id: String = "s1",
    ) = ScriptAutoDisable.Failure(id, id, source, kind)

    @Test
    fun classifyNetworkVsPluginVsTimeout() {
        assertEquals(
            ScriptAutoDisable.FailKind.NETWORK,
            ScriptAutoDisable.classify("MusicFree 插件异常: 网络请求失败"),
        )
        assertEquals(
            ScriptAutoDisable.FailKind.NETWORK,
            ScriptAutoDisable.classify("Unable to resolve host"),
        )
        assertEquals(
            ScriptAutoDisable.FailKind.TIMEOUT,
            ScriptAutoDisable.classify("MusicFree 插件超时"),
        )
        // 后端明确报错 = 插件类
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
        // 繁忙文本带「超时」字样也不能误分类成插件超时计数
        assertEquals(
            ScriptAutoDisable.FailKind.NETWORK,
            ScriptAutoDisable.classify("JS 引擎繁忙：排队超时"),
        )
    }

    @Test
    fun countableSuppressesOfflineBatch() {
        val network = ScriptAutoDisable.FailKind.NETWORK
        val timeout = ScriptAutoDisable.FailKind.TIMEOUT
        // 全员网络错/超时且无赢家：整体断网嫌疑，全部不计数
        assertTrue(
            ScriptAutoDisable.countable(
                listOf(fail("mf:a", network), fail("mf:b", timeout)), hasWinner = false,
            ).isEmpty(),
        )
        // 有赢家：超时计数，网络错仍不计数
        val counted = ScriptAutoDisable.countable(
            listOf(fail("mf:a", network), fail("mf:b", timeout)), hasWinner = true,
        )
        assertEquals(listOf("mf:b"), counted.map { it.source })
        // 有插件类失败证明网络通：超时也计数
        val counted2 = ScriptAutoDisable.countable(
            listOf(fail("mf:a"), fail("mf:b", timeout)), hasWinner = false,
        )
        assertEquals(2, counted2.size)
    }

    @Test
    fun thresholdAutoDisablesSourceThenPlugin() {
        var streaks = emptyMap<String, ScriptAutoDisable.Streak>()
        var plugins = listOf(script())
        // 单次/两次失败不关
        repeat(2) { i ->
            val (s, sc, ev) = ScriptAutoDisable.applyFailures(
                streaks, plugins, listOf(fail("mf:a")), songKey = "歌$i",
            )
            streaks = s; plugins = sc
            assertTrue(ev.isEmpty())
            assertTrue(plugins[0].enabled)
            assertTrue(plugins[0].disabledPlatforms.isEmpty())
        }
        // 第三首仍失败：tx 自动关闭，kw 还在，插件不关
        val (s3, sc3, ev3) = ScriptAutoDisable.applyFailures(
            streaks, plugins, listOf(fail("mf:a")), songKey = "歌3",
        )
        streaks = s3; plugins = sc3
        assertEquals(1, ev3.size)
        assertFalse(ev3[0].pluginDisabled)
        assertEquals(listOf("mf:a"), plugins[0].disabledPlatforms)
        assertEquals(listOf("mf:a"), plugins[0].autoDisabledPlatforms)
        assertTrue(plugins[0].enabled)
        // kw 再连败 3 首：全部平台关 -> 插件整体自动关闭
        repeat(3) { i ->
            val (s, sc, ev) = ScriptAutoDisable.applyFailures(
                streaks, plugins, listOf(fail("mf:b")), songKey = "kw歌$i",
            )
            streaks = s; plugins = sc
            if (i == 2) {
                assertEquals(1, ev.size)
                assertTrue(ev[0].pluginDisabled)
            }
        }
        assertFalse(plugins[0].enabled)
        assertTrue(plugins[0].autoDisabled)
    }

    @Test
    fun sameSongRetriesCountOnce() {
        var streaks = emptyMap<String, ScriptAutoDisable.Streak>()
        var plugins = listOf(script())
        // 同一首歌降档/换源多轮失败只计一次，不会一首歌就自动关闭
        repeat(5) {
            val (s, sc, ev) = ScriptAutoDisable.applyFailures(
                streaks, plugins, listOf(fail("mf:a")), songKey = "同一首",
            )
            streaks = s; plugins = sc
            assertTrue(ev.isEmpty())
        }
        assertEquals(1, streaks.values.single().count)
    }

    @Test
    fun manualReenableSourceAndPlugin() {
        val dead = script(
            enabled = false, disabled = listOf("mf:a", "mf:b"),
            autoDisabledPlatforms = listOf("mf:a", "mf:b"), autoDisabled = true,
        )
        // 手动开一个平台：插件恢复启用，另一平台仍自动关闭
        val one = ScriptAutoDisable.setPlatformEnabled(dead, "mf:b", true)
        assertTrue(one.enabled)
        assertFalse(one.autoDisabled)
        assertEquals(listOf("mf:a"), one.disabledPlatforms)
        assertEquals(listOf("mf:a"), one.autoDisabledPlatforms)
        // 手动开插件：自动关闭的平台全恢复
        val all = ScriptAutoDisable.setPluginEnabled(dead, true)
        assertTrue(all.enabled)
        assertTrue(all.disabledPlatforms.isEmpty())
        assertTrue(all.autoDisabledPlatforms.isEmpty())
        // 手动关的平台，开插件时不被恢复
        val manual = script(
            enabled = false, disabled = listOf("mf:a", "mf:b"),
            autoDisabledPlatforms = listOf("mf:b"), autoDisabled = true,
        )
        val restored = ScriptAutoDisable.setPluginEnabled(manual, true)
        assertEquals(listOf("mf:a"), restored.disabledPlatforms)
        // 手动关平台不打自动标记
        val off = ScriptAutoDisable.setPlatformEnabled(script(), "mf:a", false)
        assertEquals(listOf("mf:a"), off.disabledPlatforms)
        assertTrue(off.autoDisabledPlatforms.isEmpty())
    }

    @Test
    fun planSkipsDisabledSources() {
        val result = OnlineSearch.Result(
            source = "mf:s1", sourceLabel = "s1", songId = "1", songmid = "",
            title = "晴天", artist = "周杰伦", album = "", durationMs = 269_000,
            coverUrl = null, mfScriptId = "s1", mfItemJson = "{}",
            alternates = listOf(
                OnlineSearch.Candidate(
                    "mf:s2", "2", "", 269_000,
                    mfScriptId = "s2", mfItemJson = "{}", label = "s2",
                ),
            ),
        )
        val plugins = listOf(
            script("s1", listOf("mf:s1"), disabled = listOf("mf:s1")),
            script("s2", listOf("mf:s2")),
        )
        val plan = OnlineResolve.planDetailed(
            result, plugins, healthRecords = emptyMap(), nowMs = 0L,
        )
        // s1 来源已关不进计划（含自搜兜底）；s2 精确尝试在
        assertTrue(plan.attempts.none { it.pluginId == "s1" })
        assertTrue(plan.attempts.any { it.pluginId == "s2" && !it.fallbackSearch })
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
