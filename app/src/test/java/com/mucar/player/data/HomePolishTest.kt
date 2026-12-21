package com.mucar.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** 1.4.6 首页打磨纯逻辑：板块配置 / 本周听歌报告 / 逐小时截取 / 长按菜单动作集。 */
class HomePolishTest {

    private val tz: TimeZone = TimeZone.getTimeZone("Asia/Shanghai")

    /** 本地时间 → epoch ms（测试固定时区，不依赖运行机器）。 */
    private fun at(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        Calendar.getInstance(tz).apply {
            clear()
            set(year, month - 1, day, hour, 0, 0)
        }.timeInMillis

    // ---------- 板块配置 ----------

    @Test
    fun sectionConfigRoundTripKeepsOrderAndVisibility() {
        val entries = HomeSections.toggled(
            HomeSections.moved(HomeSections.defaults(), from = 9, to = 0),
            HomeSection.SCENE,
        )
        val decoded = HomeSections.decode(HomeSections.encode(entries))
        assertEquals(entries, decoded)
        assertEquals(HomeSection.STATS, decoded.first().section)
        assertFalse(decoded.first { it.section == HomeSection.SCENE }.visible)
        assertEquals(
            HomeSection.entries.size - 1,
            HomeSections.visibleSections(decoded).size,
        )
    }

    @Test
    fun sectionConfigDecodeToleratesGarbageAndFillsMissing() {
        assertEquals(HomeSections.defaults(), HomeSections.decode(null))
        assertEquals(HomeSections.defaults(), HomeSections.decode(""))
        assertEquals(HomeSections.defaults(), HomeSections.decode("nonsense"))
        // 旧版本存档只有两个板块 + 一个未知 key + 重复项：其余板块补到末尾默认显示
        val decoded = HomeSections.decode("scene:0,daily:1,unknown:1,scene:1")
        assertEquals(HomeSection.entries.size, decoded.size)
        assertEquals(HomeSection.SCENE, decoded[0].section)
        assertFalse(decoded[0].visible) // 重复只留首个
        assertEquals(HomeSection.DAILY_MIX, decoded[1].section)
        assertTrue(decoded.drop(2).all { it.visible })
    }

    @Test
    fun sectionMoveClampsOutOfRange() {
        val base = HomeSections.defaults()
        assertEquals(base, HomeSections.moved(base, from = 99, to = 0))
        assertEquals(base, HomeSections.moved(base, from = 2, to = 2))
        val moved = HomeSections.moved(base, from = 0, to = 999)
        assertEquals(HomeSection.DAILY_MIX, moved.last().section)
    }

    // ---------- 本周听歌报告 ----------

    @Test
    fun weeklyReportAggregatesWeekTopArtistAndStreak() {
        // 2026-12-22 是周二；本周一 = 12-21
        var slices = emptyList<ListeningLog.Slice>()
        slices = ListeningLog.addSlice(slices, at(2026, 12, 20), "歌手甲", 60 * 60_000L, tz) // 上周日
        slices = ListeningLog.addSlice(slices, at(2026, 12, 21), "歌手甲", 30 * 60_000L, tz)
        slices = ListeningLog.addSlice(slices, at(2026, 12, 22), "歌手乙", 45 * 60_000L, tz)
        slices = ListeningLog.addSlice(slices, at(2026, 12, 22), "歌手乙", 15 * 60_000L, tz) // 同天同歌手合并
        slices = ListeningLog.addSlice(slices, at(2026, 12, 22), "歌手甲", 10 * 60_000L, tz)

        val report = ListeningLog.weeklyReport(slices, at(2026, 12, 22, 20), tz)
        assertEquals(100 * 60_000L, report.weekMs) // 上周日的不算进本周
        assertEquals("歌手乙", report.topArtist)
        assertEquals(60 * 60_000L, report.topArtistMs)
        assertEquals(2, report.activeDaysThisWeek)
        assertEquals(3, report.streakDays) // 12-20/21/22 连续三天
        assertTrue(report.hasData)
    }

    @Test
    fun streakSurvivesTodayNotListenedYetButBreaksOnGap() {
        var slices = emptyList<ListeningLog.Slice>()
        slices = ListeningLog.addSlice(slices, at(2026, 12, 19), "甲", 60_000L, tz)
        slices = ListeningLog.addSlice(slices, at(2026, 12, 20), "甲", 60_000L, tz)
        // 12-21 没听，12-22 今天还没听：连续在 12-20 断掉，今天往前数昨天也没有 → 0
        assertEquals(0, ListeningLog.weeklyReport(slices, at(2026, 12, 22), tz).streakDays)
        // 12-21 当天看：今天没听从昨天数，连续 2 天不清零
        assertEquals(2, ListeningLog.weeklyReport(slices, at(2026, 12, 21), tz).streakDays)
    }

    @Test
    fun listeningLogEncodeDecodeAndPrune() {
        var slices = emptyList<ListeningLog.Slice>()
        slices = ListeningLog.addSlice(slices, at(2026, 9, 1), "老歌手", 60_000L, tz)
        slices = ListeningLog.addSlice(slices, at(2026, 12, 22), "A|B\nC", 120_000L, tz)
        // 90 天前的在写入时被剪掉；歌手名里的分隔符被清洗，编解码不串行
        assertEquals(1, slices.size)
        val decoded = ListeningLog.decode(ListeningLog.encode(slices))
        assertEquals(slices, decoded)
        assertEquals("A B C", decoded.single().artist)
        assertEquals(emptyList<ListeningLog.Slice>(), ListeningLog.decode("garbage\n1|x|y"))
        // ms<=0 不记
        assertEquals(slices, ListeningLog.addSlice(slices, at(2026, 12, 22), "甲", 0L, tz))
    }

    @Test
    fun weeklyReportEmptyAndDurationFormat() {
        val report = ListeningLog.weeklyReport(emptyList(), at(2026, 12, 22), tz)
        assertEquals(0L, report.weekMs)
        assertNull(report.topArtist)
        assertFalse(report.hasData)
        assertEquals("不足 1 分钟", ListeningLog.formatDuration(30_000L))
        assertEquals("45 分钟", ListeningLog.formatDuration(45 * 60_000L))
        assertEquals("2 小时", ListeningLog.formatDuration(120 * 60_000L))
        assertEquals("3 小时 20 分钟", ListeningLog.formatDuration(200 * 60_000L))
    }

    @Test
    fun weekStartIsMondayAcrossMonthBoundary() {
        // 2026-11-01 是周日，本周一 = 2026-10-26
        assertEquals(20261026, ListeningLog.weekStartKey(at(2026, 11, 1), tz))
        assertEquals(20261221, ListeningLog.weekStartKey(at(2026, 12, 22), tz))
        assertEquals(20261221, ListeningLog.weekStartKey(at(2026, 12, 21), tz))
    }

    // ---------- 逐小时预报 ----------

    @Test
    fun hourlySelectStartsAtCurrentHourAndMarksTomorrow() {
        val times = (0..23).map { "2026-12-22T%02d:00".format(it) } +
            (0..23).map { "2026-12-23T%02d:00".format(it) }
        val temps = times.indices.map { it.toDouble() }
        val codes = times.indices.map { if (it % 3 == 0) 61 else 0 }
        val precip = times.indices.map { if (it % 2 == 0) it else null }
        val picked = HourlyForecast.select(
            times, temps, codes, precip, nowIso = "2026-12-22T22:37", count = 5,
        )
        assertEquals(5, picked.size)
        assertEquals("22:00", picked[0].hourLabel)
        assertTrue(picked[0].isNow)
        assertEquals(0, picked[0].dayOffset)
        assertEquals("00:00", picked[2].hourLabel)
        assertEquals(1, picked[2].dayOffset) // 跨到明天
        assertFalse(picked[2].isNow)
        assertEquals(22, picked[0].precipProb)
        assertNull(picked[1].precipProb)
    }

    @Test
    fun hourlySelectToleratesShortAndBadArrays() {
        assertTrue(
            HourlyForecast.select(
                listOf("bad", "2026-12-22T10:00"),
                listOf(1.0), // temps 更短：按最短截断，坏串跳过
                listOf(0, 0),
                emptyList(),
                nowIso = "2026-12-22T09:00",
            ).isEmpty(),
        )
        val picked = HourlyForecast.select(
            listOf("2026-12-22T10:00"),
            listOf(9.6),
            listOf(3),
            listOf(150), // 降水概率钳制到 100
            nowIso = "2026-12-22T10:05",
        )
        assertEquals(10, picked.single().tempC)
        assertEquals(100, picked.single().precipProb)
    }

    // ---------- 长按菜单 ----------

    @Test
    fun homeMenuDownloadOnlyForOnlineSongs() {
        assertEquals(
            listOf(
                HomeSongAction.PLAY,
                HomeSongAction.PLAY_NEXT,
                HomeSongAction.TOGGLE_FAVORITE,
            ),
            homeSongActions(isOnline = false),
        )
        assertEquals(HomeSongAction.DOWNLOAD, homeSongActions(isOnline = true).last())
    }
}
