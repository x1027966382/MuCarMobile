package com.mucar.player.data

import java.util.Calendar
import kotlin.random.Random

/**
 * 本地智能推荐（3.1.0「发现首页」核心）。
 *
 * 完全基于本地已有的听歌数据生成，不联网、不依赖在线榜单：
 * - playCounts 播放次数
 * - recentIds  最近播放（新听的在前）
 * - favorites  收藏
 * - dateAdded  入库时间
 *
 * 设计要点：
 * - 用「当天日期」作为随机种子，保证同一天打开推荐列表稳定、隔天自动换新；
 * - 打分 = 收藏加权 + 播放热度(开方抑制头部) + 近期播放 + 熟悉度 + 新鲜度(入库时间衰减) + 每日扰动；
 * - 同歌手最多 2 首，避免一个人刷屏；
 * - 冷启动（没有足够听歌数据）时优雅退化为「最近入库 + 随机」。
 */
object Recommendations {

    /** 首页一组推荐的聚合结果：ViewModel 在后台线程一次算好，首页只消费。 */
    data class HomeRecommendations(
        val dailyMix: List<Song> = emptyList(),
        val scene: ScenePlaylist = ScenePlaylist(),
        val recentAlbums: List<AlbumGroup> = emptyList(),
        val topArtists: List<TopArtist> = emptyList(),
        val recent: List<Song> = emptyList(),
        val mostPlayed: List<Song> = emptyList(),
        val freshlyAdded: List<Song> = emptyList(),
        val surprise: List<Song> = emptyList(),
        val stats: Stats = Stats(0, 0, 0, 0L, 0, 0),
    )

    /** 场景歌单：天气 + 时段决定标题与打分偏好，歌曲仍来自本地口味分。 */
    data class ScenePlaylist(
        val title: String = "",
        val subtitle: String = "",
        val songs: List<Song> = emptyList(),
    )

    /** 首页「常听艺人」：按该艺人全部歌曲播放次数合计排序。 */
    data class TopArtist(
        val name: String,
        val playCount: Int,
        val songCount: Int,
        val coverSong: Song,
    )

    /**
     * 一次算齐首页全部推荐。dailySalt / surpriseSalt 相互独立：
     * 「今日推荐换一批」不应连带刷新「随便听听」，反之亦然。
     */
    fun computeHome(
        songs: List<Song>,
        /** 在线曲目：只并入最近/最常/统计，不进每日推荐/场景/专辑（albumId=0 会塌成一张专辑）。 */
        extraSongs: List<Song> = emptyList(),
        playCounts: Map<Long, Int>,
        recentIds: List<Long>,
        favorites: Set<Long>,
        dailySalt: Long = 0L,
        surpriseSalt: Long = 0L,
        hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
        weatherCode: Int? = null,
        weatherTempC: Int? = null,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): HomeRecommendations = HomeRecommendations(
        dailyMix = dailyMix(songs, playCounts, recentIds, favorites, limit = 12, salt = dailySalt, nowSec = nowSec),
        scene = scenePlaylist(songs, playCounts, recentIds, favorites, hourOfDay, weatherCode, weatherTempC, nowSec = nowSec),
        recentAlbums = recentAlbums(songs, limit = 12),
        topArtists = topArtists(songs, playCounts, limit = 12),
        recent = recent((songs + extraSongs).distinctBy { it.id }, recentIds, limit = 20),
        mostPlayed = mostPlayed((songs + extraSongs).distinctBy { it.id }, playCounts, limit = 20),
        freshlyAdded = freshlyAdded(songs, playCounts, limit = 20),
        surprise = surprise(songs, limit = 20, salt = surpriseSalt),
        stats = stats(songs, playCounts, favorites),
    )

    data class Stats(
        val songCount: Int,
        val albumCount: Int,
        val artistCount: Int,
        /** 曲库全部歌曲时长之和（分钟），不是累计听歌时长 */
        val totalMinutes: Long,
        val playedCount: Int,
        val favoriteCount: Int,
    )

    /** 当天种子：同一自然日恒定，隔天变化 */
    private fun daySeed(): Long {
        val c = Calendar.getInstance()
        return c.get(Calendar.YEAR) * 10_000L +
            (c.get(Calendar.MONTH) + 1) * 100L +
            c.get(Calendar.DAY_OF_MONTH)
    }

    /**
     * 新鲜度分（0~1）：入库越近越高，约两周半衰。
     * dateAdded 是 MediaStore DATE_ADDED（秒）；<=0 或未来时间按 0/1 钳制，
     * 避免脏数据把老歌顶成「新歌」。纯函数，可单测。
     */
    fun freshScore(dateAddedSec: Long, nowSec: Long): Float {
        if (dateAddedSec <= 0L) return 0f
        val ageDays = ((nowSec - dateAddedSec).coerceAtLeast(0L)) / 86_400.0
        return (1.0 / (1.0 + ageDays / 14.0)).toFloat()
    }

    /**
     * 口味分：Daily Mix 与场景歌单共用同一套打分，场景只在其上叠加适配分，
     * 保证「懂你」的一致性。fresh 权重由调用方决定（场景更看重新入库）。
     */
    private fun tasteScores(
        songs: List<Song>,
        playCounts: Map<Long, Int>,
        recentIds: List<Long>,
        favorites: Set<Long>,
        seed: Long,
        freshWeight: Float,
        nowSec: Long,
    ): List<Pair<Song, Float>> {
        val maxCount = playCounts.values.maxOrNull()?.coerceAtLeast(1) ?: 1
        val recentSize = recentIds.size.coerceAtLeast(1)
        val recentRank = recentIds.withIndex()
            .associate { (idx, id) -> id to (1f - idx.toFloat() / recentSize) }
        val rnd = Random(seed)
        return songs.map { s ->
            val count = playCounts[s.id] ?: 0
            val heat = kotlin.math.sqrt(count.toFloat() / maxCount)   // 热度，开方抑制超级头部
            val fav = if (s.id in favorites) 0.9f else 0f
            val recent = (recentRank[s.id] ?: 0f) * 0.9f
            val familiar = if (count > 0) 0.35f else 0f              // 听过的略优先，保证"懂你"
            val fresh = freshScore(s.dateAdded, nowSec) * freshWeight
            val jitter = rnd.nextFloat() * 0.85f                      // 每日扰动，让列表隔天不同
            s to (heat + fav + recent + familiar + fresh + jitter)
        }
    }

    /** 贪心挑选：同歌手最多 2 首；歌手种类不足时放宽带满。 */
    private fun pickDiverse(scored: List<Pair<Song, Float>>, limit: Int): LinkedHashSet<Song> {
        val sorted = scored.sortedByDescending { it.second }
        val picked = LinkedHashSet<Song>()
        val artistCount = HashMap<String, Int>()
        for ((song, _) in sorted) {
            if (picked.size >= limit) break
            val c = artistCount[song.artist] ?: 0
            if (c >= 2) continue
            picked.add(song)
            artistCount[song.artist] = c + 1
        }
        if (picked.size < limit) {
            for ((song, _) in sorted) {
                if (picked.size >= limit) break
                picked.add(song)
            }
        }
        return picked
    }

    /**
     * 今日推荐 Daily Mix。
     * @param limit 期望数量，默认 12。
     */
    fun dailyMix(
        songs: List<Song>,
        playCounts: Map<Long, Int>,
        recentIds: List<Long>,
        favorites: Set<Long>,
        limit: Int = 12,
        salt: Long = 0L,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): List<Song> {
        if (songs.isEmpty()) return emptyList()
        val seed = daySeed() xor (salt * 0x9E3779B9)
        val picked = pickDiverse(
            tasteScores(songs, playCounts, recentIds, favorites, seed, freshWeight = 0.35f, nowSec),
            limit,
        )
        // 冷启动兜底：几乎没有听歌数据时，掺入最近入库的歌让首屏不空
        val hasTaste = playCounts.isNotEmpty() || favorites.isNotEmpty() || recentIds.isNotEmpty()
        if (!hasTaste) {
            val fresh = songs.sortedByDescending { it.dateAdded }.take(limit)
            val merged = LinkedHashSet<Song>()
            fresh.forEach { merged.add(it) }
            picked.forEach { merged.add(it) }
            return merged.take(limit)
        }
        // 按日期再洗一次牌，保证同歌手限制后的顺序每天也略有变化
        return picked.shuffled(Random(seed xor 0x5DEECE66D))
    }

    // ---------- 场景推荐（天气 + 时段） ----------

    enum class SceneTime { LATE_NIGHT, MORNING, NOON, AFTERNOON, EVENING, NIGHT }

    enum class SceneWeather { CLEAR, CLOUDY, RAIN, SNOW, FOG, STORM, UNKNOWN }

    fun sceneTime(hourOfDay: Int): SceneTime = when (hourOfDay.coerceIn(0, 23)) {
        in 0..4 -> SceneTime.LATE_NIGHT
        in 5..10 -> SceneTime.MORNING
        in 11..13 -> SceneTime.NOON
        in 14..17 -> SceneTime.AFTERNOON
        in 18..21 -> SceneTime.EVENING
        else -> SceneTime.NIGHT
    }

    /** WMO weather code → 场景天气大类（与 WeatherStore.conditionText 同源编码）。 */
    fun sceneWeather(code: Int?): SceneWeather = when (code) {
        0, 1 -> SceneWeather.CLEAR
        2, 3 -> SceneWeather.CLOUDY
        45, 48 -> SceneWeather.FOG
        51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> SceneWeather.RAIN
        71, 73, 75, 77, 85, 86 -> SceneWeather.SNOW
        95, 96, 99 -> SceneWeather.STORM
        else -> SceneWeather.UNKNOWN
    }

    /** 场景标题/副标题：天气优先于时段出标题，无天气时纯时段。纯函数。 */
    fun sceneTitle(hourOfDay: Int, weatherCode: Int?, tempC: Int?): Pair<String, String> {
        val time = sceneTime(hourOfDay)
        val weather = sceneWeather(weatherCode)
        val timeLabel = when (time) {
            SceneTime.LATE_NIGHT -> "深夜"
            SceneTime.MORNING -> "清晨"
            SceneTime.NOON -> "午间"
            SceneTime.AFTERNOON -> "下午"
            SceneTime.EVENING -> "傍晚"
            SceneTime.NIGHT -> "夜晚"
        }
        val weatherLabel = when (weather) {
            SceneWeather.CLEAR -> "晴天"
            SceneWeather.CLOUDY -> "多云"
            SceneWeather.RAIN -> "雨天"
            SceneWeather.SNOW -> "雪天"
            SceneWeather.FOG -> "雾天"
            SceneWeather.STORM -> "雷雨"
            SceneWeather.UNKNOWN -> ""
        }
        val mood = when {
            weather == SceneWeather.RAIN || weather == SceneWeather.STORM -> "慢下来，听点熟悉的"
            weather == SceneWeather.SNOW -> "暖一点的旋律"
            time == SceneTime.LATE_NIGHT || time == SceneTime.NIGHT -> "安静收尾"
            time == SceneTime.MORNING -> "唤醒耳朵"
            time == SceneTime.NOON -> "提提神"
            time == SceneTime.AFTERNOON -> "保持节奏"
            else -> "放松一下"
        }
        val title = if (weatherLabel.isEmpty()) "${timeLabel}歌单" else "$weatherLabel$timeLabel"
        val subtitle = buildString {
            append(mood)
            if (tempC != null && weather != SceneWeather.UNKNOWN) append(" · ${tempC}°")
            append(" · 按你的口味挑的")
        }
        return title to subtitle
    }

    /**
     * 场景适配分（叠加在口味分之上）：本地没有流派/BPM 全库数据，
     * 只用可核实的信号——曲长（夜晚/雨天偏长曲沉浸、清晨/午间偏短曲利落）、
     * 歌名/专辑关键词（雨/夜/现场/纯音乐等）、收藏熟悉度（坏天气与深夜更想听熟的）。
     * 不冒充 BPM 分析。纯函数，可单测。
     */
    fun sceneBonus(song: Song, hourOfDay: Int, weatherCode: Int?, isFavorite: Boolean): Float {
        val time = sceneTime(hourOfDay)
        val weather = sceneWeather(weatherCode)
        val calm = time == SceneTime.LATE_NIGHT || time == SceneTime.NIGHT ||
            weather == SceneWeather.RAIN || weather == SceneWeather.SNOW ||
            weather == SceneWeather.FOG || weather == SceneWeather.STORM
        val minutes = song.durationMs / 60_000f
        var bonus = if (calm) {
            // 长曲更沉浸：3 分钟起步、6 分钟封顶
            ((minutes - 3f) / 3f).coerceIn(-0.15f, 0.45f)
        } else {
            // 白天偏利落短曲：2.5~4.5 分钟最佳，过长略扣
            (0.35f - kotlin.math.abs(minutes - 3.5f) * 0.12f).coerceIn(-0.2f, 0.35f)
        }
        val text = (song.title + " " + song.album).lowercase()
        val calmWords = listOf("雨", "夜", "晚安", "纯音乐", "钢琴", "lofi", "lo-fi", "acoustic", "不插电", "rain", "night")
        val brightWords = listOf("清晨", "早上", "阳光", "晴天", "morning", "sunshine", "summer", "夏日")
        if (calm && calmWords.any { it in text }) bonus += 0.5f
        if (!calm && brightWords.any { it in text }) bonus += 0.5f
        if (calm && isFavorite) bonus += 0.3f
        return bonus
    }

    /**
     * 场景歌单：口味分（fresh 权重更高，新入库更容易进场景单）
     * + 场景适配分，同歌手最多 2 首；同一天同一场景结果稳定。
     */
    fun scenePlaylist(
        songs: List<Song>,
        playCounts: Map<Long, Int>,
        recentIds: List<Long>,
        favorites: Set<Long>,
        hourOfDay: Int,
        weatherCode: Int?,
        weatherTempC: Int? = null,
        limit: Int = 12,
        nowSec: Long = System.currentTimeMillis() / 1000L,
    ): ScenePlaylist {
        val (title, subtitle) = sceneTitle(hourOfDay, weatherCode, weatherTempC)
        if (songs.isEmpty()) return ScenePlaylist(title, subtitle, emptyList())
        val seed = daySeed() xor (sceneTime(hourOfDay).ordinal * 0x2545F491L) xor
            (sceneWeather(weatherCode).ordinal * 0x9E3779B9L)
        val scored = tasteScores(
            songs, playCounts, recentIds, favorites, seed, freshWeight = 0.6f, nowSec,
        ).map { (song, base) ->
            song to (base + sceneBonus(song, hourOfDay, weatherCode, song.id in favorites))
        }
        return ScenePlaylist(title, subtitle, pickDiverse(scored, limit).toList())
    }

    /** 最近添加的专辑：按专辑内最新一首的入库时间排序，封面取最新那首。 */
    fun recentAlbums(songs: List<Song>, limit: Int = 12): List<AlbumGroup> =
        songs.groupBy { it.albumId }
            .map { (albumId, list) ->
                val sorted = list.sortedByDescending { it.dateAdded }
                AlbumGroup(albumId, sorted.first().album, sorted.first().artist, sorted)
            }
            .sortedByDescending { it.songs.first().dateAdded }
            .take(limit)

    /**
     * 常听艺人：播放次数合计排序；冷启动（无人听过）退化为歌曲数排序，
     * 首页不空。封面取该艺人播放最多的一首。
     */
    fun topArtists(songs: List<Song>, playCounts: Map<Long, Int>, limit: Int = 12): List<TopArtist> =
        songs.groupBy { it.artist }
            .map { (name, list) ->
                TopArtist(
                    name = name,
                    playCount = list.sumOf { playCounts[it.id] ?: 0 },
                    songCount = list.size,
                    coverSong = list.maxByOrNull { playCounts[it.id] ?: 0 } ?: list.first(),
                )
            }
            .sortedWith(
                compareByDescending<TopArtist> { it.playCount }
                    .thenByDescending { it.songCount }
                    .thenBy { it.name },
            )
            .take(limit)

    /** 最近播放（去重、过滤已不在库中的歌） */
    fun recent(songs: List<Song>, recentIds: List<Long>, limit: Int = 20): List<Song> {
        val byId = songs.associateBy { it.id }
        return recentIds.mapNotNull { byId[it] }.distinctBy { it.id }.take(limit)
    }

    /** 最常播放 */
    fun mostPlayed(songs: List<Song>, playCounts: Map<Long, Int>, limit: Int = 20): List<Song> =
        songs.filter { (playCounts[it.id] ?: 0) > 0 }
            .sortedByDescending { playCounts[it.id] ?: 0 }
            .take(limit)

    /** 新发现：最近入库、但用户还没怎么听过的歌 */
    fun freshlyAdded(songs: List<Song>, playCounts: Map<Long, Int>, limit: Int = 20): List<Song> =
        songs.sortedByDescending { it.dateAdded }
            .filter { (playCounts[it.id] ?: 0) == 0 }
            .take(limit)

    /** 随机发现：以日期为种子，隔天换一批 */
    fun surprise(songs: List<Song>, limit: Int = 20, salt: Long = 0L): List<Song> =
        songs.shuffled(Random(daySeed() xor 0xA5A5A5A5 xor (salt * 0x9E3779B9))).take(limit)

    /** 首页统计概览 */
    fun stats(songs: List<Song>, playCounts: Map<Long, Int>, favorites: Set<Long>): Stats = Stats(
        songCount = songs.size,
        albumCount = songs.map { it.albumId }.distinct().size,
        artistCount = songs.map { it.artist }.distinct().size,
        totalMinutes = songs.sumOf { it.durationMs } / 60_000L,
        playedCount = playCounts.values.sum(),
        favoriteCount = favorites.size,
    )
}
