package com.mucar.player.data

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * 1.4.6 首页打磨的纯逻辑（无 Android 依赖，可单测）：
 * - 首页板块显隐 / 排序的配置编解码与归一化
 * - 本周听歌报告：按「天 × 歌手」聚合的轻量听歌日志
 * - Open-Meteo 逐小时预报的截取（JSON 解析在 WeatherStore，这里只做选择）
 * - 封面长按菜单的动作集（与曲库长按一致：收藏；另加播放 / 下一首 / 在线下载）
 */

// ---------- 首页板块 ----------

/** 可定制（显隐 / 排序）的首页内容板块。问候、继续播放、分类行、Navidrome 入口固定在顶部。 */
enum class HomeSection(val key: String, val label: String) {
    DAILY_MIX("daily", "今日推荐"),
    SCENE("scene", "场景歌单"),
    WEEKLY_REPORT("weekly", "本周听歌报告"),
    RECENT_ALBUMS("albums", "最近添加的专辑"),
    TOP_ARTISTS("artists", "常听艺人"),
    RECENT("recent", "最近播放"),
    MOST_PLAYED("most", "最常播放"),
    FRESH("fresh", "新发现"),
    SURPRISE("surprise", "随便听听"),
    STATS("stats", "听歌足迹"),
}

object HomeSections {

    data class Entry(val section: HomeSection, val visible: Boolean = true)

    fun defaults(): List<Entry> = HomeSection.entries.map { Entry(it, true) }

    /**
     * 归一化任意来源的配置：未知板块丢弃、重复只留首个、
     * 缺失板块（新版本新增）按默认顺序补到末尾且默认显示。
     */
    fun normalize(entries: List<Entry>): List<Entry> {
        val seen = LinkedHashSet<HomeSection>()
        val out = ArrayList<Entry>()
        for (e in entries) {
            if (seen.add(e.section)) out.add(e)
        }
        for (s in HomeSection.entries) {
            if (s !in seen) out.add(Entry(s, true))
        }
        return out
    }

    /** 编码为 "daily:1,scene:0,..." 落 Prefs；顺序即展示顺序。 */
    fun encode(entries: List<Entry>): String =
        normalize(entries).joinToString(",") { "${it.section.key}:${if (it.visible) 1 else 0}" }

    /** 解码；坏数据（空 / 未知 key / 格式错）一律归一化兜底，绝不让首页崩。 */
    fun decode(raw: String?): List<Entry> {
        if (raw.isNullOrBlank()) return defaults()
        val byKey = HomeSection.entries.associateBy { it.key }
        val parsed = raw.split(",").mapNotNull { part ->
            val bits = part.trim().split(":")
            val section = byKey[bits.getOrNull(0)?.trim()] ?: return@mapNotNull null
            Entry(section, visible = bits.getOrNull(1)?.trim() != "0")
        }
        return normalize(parsed)
    }

    /** 把 from 位置的板块移到 to 位置（越界钳制）；返回新列表，不改原列表。 */
    fun moved(entries: List<Entry>, from: Int, to: Int): List<Entry> {
        val list = normalize(entries).toMutableList()
        if (from !in list.indices) return list
        val target = to.coerceIn(0, list.lastIndex)
        if (from == target) return list
        val item = list.removeAt(from)
        list.add(target, item)
        return list
    }

    fun toggled(entries: List<Entry>, section: HomeSection): List<Entry> =
        normalize(entries).map {
            if (it.section == section) it.copy(visible = !it.visible) else it
        }

    /** 实际渲染顺序：只留显示中的板块。 */
    fun visibleSections(entries: List<Entry>): List<HomeSection> =
        normalize(entries).filter { it.visible }.map { it.section }
}

// ---------- 本周听歌报告（轻量听歌日志） ----------

/**
 * 听歌日志按「天 × 歌手」聚合，不逐首记事件：一天听 100 首也只是几行，
 * SharedPreferences 一条字符串足够。只保留最近 [KEEP_DAYS] 天。
 * 时长是实际出声累计（ViewModel 100ms ticker 累加、30 秒落盘），不是曲长。
 */
object ListeningLog {

    const val KEEP_DAYS = 90

    /** 某天某歌手实际听了多少毫秒。dayKey = yyyyMMdd（本地时区）。 */
    data class Slice(val dayKey: Int, val artist: String, val ms: Long)

    data class Report(
        /** 本周（周一至今）实际听歌总时长 */
        val weekMs: Long = 0L,
        /** 本周最常听歌手；本周没听过为 null */
        val topArtist: String? = null,
        val topArtistMs: Long = 0L,
        /** 连续听歌天数（今天没听则从昨天往前数，不因今天还没听就清零） */
        val streakDays: Int = 0,
        /** 本周听过歌的天数 */
        val activeDaysThisWeek: Int = 0,
    ) {
        val hasData: Boolean get() = weekMs > 0L || streakDays > 0
    }

    fun dayKey(atMs: Long, tz: TimeZone = TimeZone.getDefault()): Int {
        val c = Calendar.getInstance(tz).apply { timeInMillis = atMs }
        return c.get(Calendar.YEAR) * 10_000 +
            (c.get(Calendar.MONTH) + 1) * 100 +
            c.get(Calendar.DAY_OF_MONTH)
    }

    /** dayKey 往前/往后挪 days 天（跨月跨年正确）。 */
    fun shiftDayKey(key: Int, days: Int, tz: TimeZone = TimeZone.getDefault()): Int {
        val c = Calendar.getInstance(tz).apply {
            clear()
            set(key / 10_000, (key / 100) % 100 - 1, key % 100)
            add(Calendar.DAY_OF_MONTH, days)
        }
        return c.get(Calendar.YEAR) * 10_000 +
            (c.get(Calendar.MONTH) + 1) * 100 +
            c.get(Calendar.DAY_OF_MONTH)
    }

    /** 本周周一的 dayKey（ISO 周）。 */
    fun weekStartKey(atMs: Long, tz: TimeZone = TimeZone.getDefault()): Int {
        val c = Calendar.getInstance(tz).apply { timeInMillis = atMs }
        // Calendar.DAY_OF_WEEK: 周日=1..周六=7；距周一的天数：
        val sinceMonday = (c.get(Calendar.DAY_OF_WEEK) + 5) % 7
        return shiftDayKey(dayKey(atMs, tz), -sinceMonday, tz)
    }

    private fun cleanArtist(artist: String): String =
        artist.replace('|', ' ').replace('\n', ' ').replace('\r', ' ')
            .trim().ifBlank { "未知歌手" }

    /**
     * 记一笔实际听歌时长：同天同歌手合并，顺带剪掉 [KEEP_DAYS] 天前的旧数据。
     * ms<=0 直接原样返回（暂停/切歌的零碎调用不污染日志）。
     */
    fun addSlice(
        slices: List<Slice>,
        atMs: Long,
        artist: String,
        ms: Long,
        tz: TimeZone = TimeZone.getDefault(),
    ): List<Slice> {
        if (ms <= 0L) return slices
        val today = dayKey(atMs, tz)
        val cutoff = shiftDayKey(today, -KEEP_DAYS, tz)
        val name = cleanArtist(artist)
        val merged = LinkedHashMap<Pair<Int, String>, Long>()
        for (s in slices) {
            if (s.dayKey < cutoff || s.ms <= 0L) continue
            val k = s.dayKey to cleanArtist(s.artist)
            merged[k] = (merged[k] ?: 0L) + s.ms
        }
        val k = today to name
        merged[k] = (merged[k] ?: 0L) + ms
        return merged.entries
            .map { (key, total) -> Slice(key.first, key.second, total) }
            .sortedWith(compareBy({ it.dayKey }, { it.artist }))
    }

    /** 编码为每行 "dayKey|ms|artist"。 */
    fun encode(slices: List<Slice>): String =
        slices.filter { it.ms > 0L }
            .joinToString("\n") { "${it.dayKey}|${it.ms}|${cleanArtist(it.artist)}" }

    fun decode(raw: String?): List<Slice> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.lineSequence().mapNotNull { line ->
            val bits = line.split("|", limit = 3)
            if (bits.size < 3) return@mapNotNull null
            val day = bits[0].trim().toIntOrNull() ?: return@mapNotNull null
            val ms = bits[1].trim().toLongOrNull() ?: return@mapNotNull null
            if (day <= 0 || ms <= 0L) null else Slice(day, cleanArtist(bits[2]), ms)
        }.toList()
    }

    fun weeklyReport(
        slices: List<Slice>,
        nowMs: Long,
        tz: TimeZone = TimeZone.getDefault(),
    ): Report {
        if (slices.isEmpty()) return Report()
        val today = dayKey(nowMs, tz)
        val monday = weekStartKey(nowMs, tz)
        val thisWeek = slices.filter { it.dayKey in monday..today && it.ms > 0L }
        val byArtist = thisWeek.groupBy { it.artist }
            .mapValues { (_, list) -> list.sumOf { it.ms } }
        val top = byArtist.entries.maxWithOrNull(
            compareBy<Map.Entry<String, Long>> { it.value }.thenBy { it.key },
        )
        // 连续天数：今天听过从今天数，没听过从昨天数（今天还没结束，不清零）
        val activeDays = slices.filter { it.ms > 0L }.map { it.dayKey }.toHashSet()
        var cursor = if (today in activeDays) today else shiftDayKey(today, -1, tz)
        var streak = 0
        while (cursor in activeDays) {
            streak++
            cursor = shiftDayKey(cursor, -1, tz)
        }
        return Report(
            weekMs = thisWeek.sumOf { it.ms },
            topArtist = top?.key,
            topArtistMs = top?.value ?: 0L,
            streakDays = streak,
            activeDaysThisWeek = thisWeek.map { it.dayKey }.distinct().size,
        )
    }

    /** 时长文案：不足 1 分钟 / x 分钟 / x 小时 y 分钟。 */
    fun formatDuration(ms: Long): String {
        val minutes = (ms.coerceAtLeast(0L) / 60_000L).toInt()
        return when {
            minutes <= 0 -> "不足 1 分钟"
            minutes < 60 -> "$minutes 分钟"
            minutes % 60 == 0 -> "${minutes / 60} 小时"
            else -> "${minutes / 60} 小时 ${minutes % 60} 分钟"
        }
    }
}

// ---------- 逐小时天气预报 ----------

/** 一小时预报（Open-Meteo hourly 截取后）。 */
data class HourForecast(
    /** "14:00"；跨天时 UI 可据 [dayOffset] 显示「明天」 */
    val hourLabel: String,
    val tempC: Int,
    /** WMO weather code */
    val code: Int,
    /** 降水概率 %；接口没给为 null */
    val precipProb: Int?,
    /** 是否当前这一小时 */
    val isNow: Boolean,
    /** 0=今天，1=明天 */
    val dayOffset: Int,
)

object HourlyForecast {

    /**
     * 从 Open-Meteo hourly 平行数组里截取「当前小时起的 next [count] 小时」。
     * times 为本地 ISO "2026-12-22T14:00"（timezone=auto），字典序即时间序；
     * [nowIso] 同格式（调用方按本地时间格式化，分钟不影响整点比较）。
     * 数组长度不一致时按最短截断，坏时间串跳过。
     */
    fun select(
        times: List<String>,
        temps: List<Double>,
        codes: List<Int>,
        precipProbs: List<Int?>,
        nowIso: String,
        count: Int = 24,
    ): List<HourForecast> {
        if (count <= 0 || times.isEmpty()) return emptyList()
        val nowHour = nowIso.take(13) // "2026-12-22T14"
        val today = nowIso.take(10)
        val out = ArrayList<HourForecast>()
        val n = minOf(times.size, temps.size, codes.size)
        for (i in 0 until n) {
            val t = times[i]
            if (t.length < 16 || t[10] != 'T') continue
            if (t.take(13) < nowHour) continue
            val temp = temps[i]
            if (temp.isNaN()) continue
            out.add(
                HourForecast(
                    hourLabel = t.substring(11, 16),
                    tempC = temp.roundToInt(),
                    code = codes[i],
                    precipProb = precipProbs.getOrNull(i)?.coerceIn(0, 100),
                    isNow = t.take(13) == nowHour,
                    dayOffset = if (t.take(10) == today) 0 else 1,
                ),
            )
            if (out.size >= count) break
        }
        return out
    }
}

// ---------- 封面长按菜单 ----------

enum class HomeSongAction { PLAY, PLAY_NEXT, TOGGLE_FAVORITE, DOWNLOAD }

/**
 * 首页封面长按菜单动作集：播放 / 下一首播放 / 收藏（与曲库长按一致）；
 * 下载只对在线曲目出现（本地歌已在库里，给下载是死按钮）。
 */
fun homeSongActions(isOnline: Boolean): List<HomeSongAction> =
    if (isOnline) {
        listOf(
            HomeSongAction.PLAY,
            HomeSongAction.PLAY_NEXT,
            HomeSongAction.TOGGLE_FAVORITE,
            HomeSongAction.DOWNLOAD,
        )
    } else {
        listOf(
            HomeSongAction.PLAY,
            HomeSongAction.PLAY_NEXT,
            HomeSongAction.TOGGLE_FAVORITE,
        )
    }
