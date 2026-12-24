package com.mucar.player.data

import com.mucar.player.data.online.PluginSubscriptions
import com.mucar.player.data.online.PluginSync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 订阅源持久化解析/脱敏展示 + 同步报告文案。 */
class PluginSubscriptionTest {

    @Test
    fun serializeParseRoundTrip() {
        val list = listOf(
            PluginSubscriptions.Subscription(
                id = "1", url = "https://example.com/plugins.json?token=x",
                name = "示例订阅", addedAtMs = 100L, lastSyncMs = 200L,
                lastResult = "新增 1", pluginCount = 3,
            ),
            PluginSubscriptions.Subscription(
                id = "2", url = "http://192.168.1.5:8080/sub.json",
                name = "192.168.1.5", addedAtMs = 300L,
            ),
        )
        val parsed = PluginSubscriptions.parse(
            PluginSubscriptions.serialize(list),
        )
        assertEquals(list, parsed)
    }

    @Test
    fun parseFiltersInvalidAndDedupes() {
        val parsed = PluginSubscriptions.parse(
            """[
              {"id":"1","url":"https://a.example/p.json","name":"甲"},
              {"id":"2","url":"https://a.example/p.json","name":"重复"},
              {"id":"3","url":"ftp://b.example/p.json","name":"非法"},
              {"id":"4","url":"","name":"空"},
              {"name":"无链接"}
            ]""",
        )
        assertEquals(1, parsed.size)
        assertEquals("甲", parsed[0].name)
        assertEquals(emptyList<PluginSubscriptions.Subscription>(),
            PluginSubscriptions.parse("not json"))
        assertEquals(emptyList<PluginSubscriptions.Subscription>(),
            PluginSubscriptions.parse("[]"))
    }

    @Test
    fun displayUrlMasksQueryAndUserinfo() {
        assertEquals(
            "example.com/plugins.json?***",
            PluginSubscriptions.displayUrl(
                "https://user:pass@example.com/plugins.json?token=secret",
            ),
        )
        assertEquals(
            "192.168.1.5:8080/sub.json",
            PluginSubscriptions.displayUrl("http://192.168.1.5:8080/sub.json"),
        )
        assertTrue(
            !PluginSubscriptions.displayUrl(
                "https://example.com/p.json?key=abc123",
            ).contains("abc123"),
        )
    }

    @Test
    fun syncReportSummaryAndDetail() {
        val report = PluginSync.Report(
            installed = 2, updated = 1, unchanged = 3,
            refusedDowngrade = 1,
            warnings = listOf("插件要求 App 版本 >2.0.0"),
            failures = listOf("甲插件" to "拒绝降级"),
        )
        assertTrue(report.changed)
        assertTrue(report.summary.contains("新增 2"))
        assertTrue(report.summary.contains("拒绝降级 1"))
        assertTrue(report.detailText().contains("⚠ 插件要求"))
        assertTrue(report.detailText().contains("✗ 甲插件：拒绝降级"))
        assertEquals(
            "已有插件同步在进行中",
            PluginSync.Report(busy = true).summary,
        )
    }
}
