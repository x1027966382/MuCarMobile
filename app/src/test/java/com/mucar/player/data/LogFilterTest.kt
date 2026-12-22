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
    fun errorKeepsWarnErrorAndFailureLines() {
        val out = AppLog.filterExport(sample, LogFilter.ERROR)
        assertTrue(out.contains("竞速尝试失败"))
        assertTrue(out.contains("解码异常"))
        assertFalse(out.contains("竞速开始"))
        assertFalse(out.contains("内嵌歌词"))
    }
}
