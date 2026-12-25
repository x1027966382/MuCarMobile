package com.mucar.player.data

import com.mucar.player.data.online.PluginDownload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream

/** 在线导入插件下载的纯逻辑：URL 校验、限长读取与订阅清单解析。 */
class PluginDownloadTest {

    @Test
    fun validateUrlAcceptsHttpAndHttps() {
        assertNull(PluginDownload.validateUrl("https://example.com/a.js"))
        assertNull(PluginDownload.validateUrl("http://example.com/a.js?token=x"))
        assertNull(PluginDownload.validateUrl("  https://cdn.example.com:8443/s.js  "))
    }

    @Test
    fun validateUrlRejectsOthers() {
        assertNotNull(PluginDownload.validateUrl(""))
        assertNotNull(PluginDownload.validateUrl("   "))
        assertNotNull(PluginDownload.validateUrl("example.com/a.js"))
        assertNotNull(PluginDownload.validateUrl("ftp://example.com/a.js"))
        assertNotNull(PluginDownload.validateUrl("file:///sdcard/a.js"))
        assertNotNull(PluginDownload.validateUrl("https:///a.js"))
    }

    @Test
    fun plainHttpAndHost() {
        assertTrue(PluginDownload.isPlainHttp("http://example.com/a.js"))
        assertFalse(PluginDownload.isPlainHttp("https://example.com/a.js"))
        assertFalse(PluginDownload.isPlainHttp("not a url"))
        // host 不带路径与查询参数（日志脱敏）
        assertEquals(
            "example.com",
            PluginDownload.hostOf("https://example.com/a.js?token=secret"),
        )
    }

    @Test
    fun readCappedWithinLimit() {
        val data = ByteArray(1000) { it.toByte() }
        val out = PluginDownload.readCapped(ByteArrayInputStream(data), maxBytes = 1000)
        assertEquals(1000, out.size)
    }

    @Test
    fun readCappedOverLimitThrows() {
        val data = ByteArray(1001)
        try {
            PluginDownload.readCapped(ByteArrayInputStream(data), maxBytes = 1000)
            fail("超限应抛错")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("过大"))
        }
    }

    @Test
    fun subscriptionParsesPluginsArray() {
        val entries = PluginDownload.parseSubscription(
            """{"plugins":[{"name":"甲","url":"https://a.example/1.js"},""" +
                """{"name":"乙","srcUrl":"https://b.example/2.js"}]}""",
        )
        assertEquals(2, entries!!.size)
        assertEquals("甲", entries[0].name)
        assertEquals("https://a.example/1.js", entries[0].url)
        assertEquals("https://b.example/2.js", entries[1].url)
    }

    @Test
    fun subscriptionTopLevelArrayAndStringEntries() {
        val entries = PluginDownload.parseSubscription(
            """["https://a.example/1.js",{"downloadUrl":"https://b.example/2.js"}]""",
        )
        assertEquals(2, entries!!.size)
    }

    @Test
    fun subscriptionFiltersInvalidAndDedupes() {
        val entries = PluginDownload.parseSubscription(
            """{"plugins":[{"url":"https://a.example/1.js"},""" +
                """{"url":"https://a.example/1.js"},{"url":"ftp://x/2.js"},""" +
                """{"name":"无链接"}]}""",
        )
        assertEquals(1, entries!!.size)
    }

    @Test
    fun subscriptionEmptyWhenNoValidEntries() {
        val entries = PluginDownload.parseSubscription("""{"plugins":[]}""")
        assertNotNull(entries)
        assertTrue(entries!!.isEmpty())
    }

    @Test
    fun notSubscriptionReturnsNull() {
        assertNull(PluginDownload.parseSubscription("module.exports = {}"))
        assertNull(PluginDownload.parseSubscription("""{"name":"x"}"""))
        assertNull(PluginDownload.parseSubscription("not json"))
        assertNull(PluginDownload.parseSubscription(""))
    }

    @Test
    fun subscriptionTruncatesToLimit() {
        val many = (1..150).joinToString(",") {
            """{"url":"https://a.example/$it.js"}"""
        }
        val entries = PluginDownload.parseSubscription("""{"plugins":[$many]}""")
        assertEquals(PluginDownload.MAX_SUBSCRIPTION_PLUGINS, entries!!.size)
    }
}
