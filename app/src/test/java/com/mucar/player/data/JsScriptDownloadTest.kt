package com.mucar.player.data

import com.mucar.player.data.online.JsScriptDownload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream

/** 在线导入脚本下载的纯逻辑：URL 校验与限长读取。 */
class JsScriptDownloadTest {

    @Test
    fun validateUrlAcceptsHttpAndHttps() {
        assertNull(JsScriptDownload.validateUrl("https://example.com/a.js"))
        assertNull(JsScriptDownload.validateUrl("http://example.com/a.js?token=x"))
        assertNull(JsScriptDownload.validateUrl("  https://cdn.example.com:8443/s.js  "))
    }

    @Test
    fun validateUrlRejectsOthers() {
        assertNotNull(JsScriptDownload.validateUrl(""))
        assertNotNull(JsScriptDownload.validateUrl("   "))
        assertNotNull(JsScriptDownload.validateUrl("example.com/a.js"))
        assertNotNull(JsScriptDownload.validateUrl("ftp://example.com/a.js"))
        assertNotNull(JsScriptDownload.validateUrl("file:///sdcard/a.js"))
        assertNotNull(JsScriptDownload.validateUrl("https:///a.js"))
    }

    @Test
    fun plainHttpAndHost() {
        assertTrue(JsScriptDownload.isPlainHttp("http://example.com/a.js"))
        assertFalse(JsScriptDownload.isPlainHttp("https://example.com/a.js"))
        assertFalse(JsScriptDownload.isPlainHttp("not a url"))
        // host 不带路径与查询参数（日志脱敏）
        assertEquals(
            "example.com",
            JsScriptDownload.hostOf("https://example.com/a.js?token=secret"),
        )
    }

    @Test
    fun readCappedWithinLimit() {
        val data = ByteArray(1000) { it.toByte() }
        val out = JsScriptDownload.readCapped(ByteArrayInputStream(data), maxBytes = 1000)
        assertEquals(1000, out.size)
    }

    @Test
    fun readCappedOverLimitThrows() {
        val data = ByteArray(1001)
        try {
            JsScriptDownload.readCapped(ByteArrayInputStream(data), maxBytes = 1000)
            fail("超限应抛错")
        } catch (e: IllegalStateException) {
            assertTrue(e.message!!.contains("过大"))
        }
    }
}
