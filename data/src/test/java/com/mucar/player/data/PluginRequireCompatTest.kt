package com.mucar.player.data

import com.mucar.player.data.online.PluginRequireCompat
import com.mucar.player.data.online.PluginStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * cheerio/webdav require 兼容层：JS 子集本身由模拟插件真跑验证
 * （宿主 bootstrap 注入），这里测 Kotlin 侧同步 HTTP 的原始响应
 * 解析（PROPFIND 等非标准方法走原始套接字）与兼容层注入完整性。
 */
class PluginRequireCompatTest {

    @Test
    fun compatJsDefinesCheerioAndWebdav() {
        val js = PluginRequireCompat.JS
        assertTrue(js.contains("var cheerioModule"))
        assertTrue(js.contains("var webdavModule"))
        assertTrue(js.contains("getDirectoryContents"))
        assertTrue(js.contains("putFileContents"))
        assertTrue(js.contains("createClient"))
    }

    @Test
    fun decodeChunked() {
        val data = "4\r\nWiki\r\n5\r\npedia\r\n0\r\n\r\n"
            .toByteArray(Charsets.US_ASCII)
        assertEquals("Wikipedia", String(PluginStore.decodeChunked(data)))
    }

    @Test
    fun decodeChunkedWithExtensionsAndTruncation() {
        val data = "3;ext=1\r\nabc\r\n2\r\nde".toByteArray(Charsets.US_ASCII)
        assertEquals("abcde", String(PluginStore.decodeChunked(data)))
    }

    @Test
    fun parseRawPropfindResponse() {
        val body = "<d:multistatus xmlns:d=\"DAV:\"></d:multistatus>"
        val raw = (
            "HTTP/1.1 207 Multi-Status\r\n" +
                "Content-Type: application/xml\r\n" +
                "Content-Length: ${body.length}\r\n" +
                "\r\n" + body
            ).toByteArray(Charsets.UTF_8)
        val parsed = PluginStore.parseRawResponse(raw)
        assertEquals(207, parsed.statusCode)
        assertEquals("application/xml", parsed.headers["content-type"])
        assertEquals(body, String(parsed.body, Charsets.UTF_8))
    }

    @Test
    fun parseRawChunkedRedirect() {
        val raw = (
            "HTTP/1.1 301 Moved Permanently\r\n" +
                "Location: /music/\r\n" +
                "Transfer-Encoding: chunked\r\n" +
                "\r\n2\r\nok\r\n0\r\n\r\n"
            ).toByteArray(Charsets.UTF_8)
        val parsed = PluginStore.parseRawResponse(raw)
        assertEquals(301, parsed.statusCode)
        assertEquals("/music/", parsed.headers["location"])
        assertEquals("ok", String(parsed.body, Charsets.UTF_8))
    }

    @Test
    fun parseRawGarbageReturnsZero() {
        val parsed = PluginStore.parseRawResponse("not http".toByteArray())
        assertEquals(0, parsed.statusCode)
        assertEquals(0, parsed.body.size)
    }
}
