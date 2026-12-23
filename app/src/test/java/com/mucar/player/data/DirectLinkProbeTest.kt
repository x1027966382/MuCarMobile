package com.mucar.player.data

import com.mucar.player.data.online.DirectLinkProbe
import com.mucar.player.data.online.OnlineResolve
import com.mucar.player.data.online.ResolveAttempt
import com.mucar.player.data.online.ScriptRequestLogThrottle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectLinkProbeTest {

    @Test
    fun usableStatusClassification() {
        assertTrue(DirectLinkProbe.isUsableStatus(200))
        assertTrue(DirectLinkProbe.isUsableStatus(206))
        for (code in listOf(0, 301, 302, 400, 401, 403, 404, 416, 500, 502, 503)) {
            assertFalse("HTTP $code 应不可用", DirectLinkProbe.isUsableStatus(code))
        }
    }

    @Test
    fun failureReasonDistinguishesHttpAndNetwork() {
        assertEquals(
            "直链不可用 HTTP 403",
            DirectLinkProbe.Result(false, 403).failureReason(),
        )
        assertEquals(
            "直链探活失败：timeout",
            DirectLinkProbe.Result(false, 0, "timeout").failureReason(),
        )
        assertEquals("", DirectLinkProbe.Result(true, 206).failureReason())
    }

    @Test
    fun sniffFormatByMagic() {
        assertEquals("FLAC", DirectLinkProbe.sniffFormat("fLaC".toByteArray() + ByteArray(32)))
        assertEquals("MP3", DirectLinkProbe.sniffFormat("ID3".toByteArray() + ByteArray(32)))
        assertEquals("OGG", DirectLinkProbe.sniffFormat("OggS".toByteArray() + ByteArray(32)))
        assertEquals(
            "AAC",
            DirectLinkProbe.sniffFormat(byteArrayOf(0, 0, 0, 24) + "ftypM4A ".toByteArray()),
        )
        assertEquals(
            "MP3",
            DirectLinkProbe.sniffFormat(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0)),
        )
        // HTML 错误页/加密伪装：识别不出，探活判不可用（防 3003 赢竞速）
        assertEquals("", DirectLinkProbe.sniffFormat("<html>error</html>".toByteArray()))
        assertEquals("", DirectLinkProbe.sniffFormat(ByteArray(64) { 0x5A }))
        assertEquals("", DirectLinkProbe.sniffFormat(ByteArray(0)))
    }

    @Test
    fun capAttemptsTruncatesTail() {
        val attempts = (1..100).map { i ->
            ResolveAttempt("s$i", "脚本$i", "//", "tx", "mid$i", "QQ音乐")
        }
        val capped = OnlineResolve.capAttempts(attempts)
        assertEquals(OnlineResolve.MAX_ATTEMPTS, capped.size)
        assertEquals("s1", capped.first().scriptId)
        assertEquals("s48", capped.last().scriptId)
        assertEquals(3, OnlineResolve.capAttempts(attempts, 3).size)
        assertTrue(OnlineResolve.capAttempts(emptyList()).isEmpty())
    }

    @Test
    fun requestLogThrottleSuppressesWithinWindow() {
        val throttle = ScriptRequestLogThrottle(windowMs = 60_000L)
        val url = "https://m-api.ceseet.me/version.json"
        assertEquals(0, throttle.check(url, 0L))
        // 窗口内重复：抑制
        assertEquals(-1, throttle.check(url, 1_000L))
        assertEquals(-1, throttle.check(url, 59_999L))
        // 不同 URL 不受影响
        assertEquals(0, throttle.check("https://example.com/other", 1_000L))
        // 窗口过后放行并带出抑制次数
        assertEquals(2, throttle.check(url, 60_000L))
        // 放行后重新计时
        assertEquals(-1, throttle.check(url, 61_000L))
        assertEquals(1, throttle.check(url, 120_000L))
    }
}
