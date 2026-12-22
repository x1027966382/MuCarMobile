package com.mucar.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.4.12 诊断日志过滤：全部/在线播放/错误三档。 */
class LogFilterTest {

    private val sample = listOf(
        "=== MuMusic diagnostic log ===",
        "time: 2026-12-22 11:30:00",
        "app: 1.4.12",
        "=== today ===",
        "11:29:01.000 I/网络搜索: 竞速开始 晴天 尝试=4路",
        "11:29:02.000 W/网络搜索: 竞速尝试失败 万象[tx] 9000ms 原因=JS 音源超时",
        "11:29:03.000 I/歌词: 内嵌歌词加载完成 45行",
        "11:29:04.000 E/播放器: 解码异常 MediaCodec error",
        "11:29:05.000 I/在线直链: 直链就绪 晴天",
    ).joinToString("\n")

    @Test
    fun allReturnsOriginal() {
        assertEquals(sample, AppLog.filterExport(sample, LogFilter.ALL))
    }

    @Test
    fun onlineKeepsHeaderAndOnlineLines() {
        val out = AppLog.filterExport(sample, LogFilter.ONLINE)
        assertTrue(out.contains("app: 1.4.12"))
        assertTrue(out.contains("竞速开始"))
        assertTrue(out.contains("直链就绪"))
        assertFalse(out.contains("内嵌歌词"))
        assertFalse(out.contains("解码异常"))
    }

    @Test
    fun errorExcludesNormalScriptRequestLines() {
        val log = listOf(
            "=== MuMusic diagnostic log ===",
            "app: 1.4.15",
            "12:54:01.000 W/JS音源: 脚本请求 https://m-api.ceseet.me/version.json -> HTTP 200(正常)",
            "12:54:02.000 W/JS音源: 脚本请求 https://example.com/a -> HTTP 302(正常)",
            "12:54:03.000 W/JS音源: 脚本请求 https://example.com/b -> HTTP 403(正常)",
            "12:54:04.000 W/JS音源: 脚本请求 https://example.com/c -> HTTP 0(正常)",
            "12:54:05.000 W/网络搜索: 竞速尝试失败 安妮[tx] 原因=网关失败",
        ).joinToString("\n")
        val err = AppLog.filterExport(log, LogFilter.ERROR)
        assertFalse(err.contains("version.json"))
        assertFalse(err.contains("HTTP 302"))
        assertTrue(err.contains("HTTP 403"))
        assertTrue(err.contains("HTTP 0"))
        assertTrue(err.contains("竞速尝试失败"))
        // 在线播放档保留节流后的请求行
        val online = AppLog.filterExport(log, LogFilter.ONLINE)
        assertTrue(online.contains("version.json"))
        assertTrue(AppLog.isScriptRequestNoise(
            "W/JS音源: 脚本请求 https://x/y -> HTTP 200(正常)"))
        assertFalse(AppLog.isScriptRequestNoise(
            "W/JS音源: 脚本请求 https://x/y -> HTTP 500(正常)"))
        assertFalse(AppLog.isScriptRequestNoise("W/网络搜索: 竞速失败"))
    }

    @Test
    fun errorKeepsWarnErrorAndFailureLines() {
        val out = AppLog.filterExport(sample, LogFilter.ERROR)
        assertTrue(out.contains("竞速尝试失败"))
        assertTrue(out.contains("解码异常"))
        assertFalse(out.contains("竞速开始"))
        assertFalse(out.contains("内嵌歌词"))
    }
}
