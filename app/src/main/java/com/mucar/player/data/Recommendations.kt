package com.mucar.player.data

import java.util.Calendar
import kotlin.math.min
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
 * - 打分 = 收藏加权 + 播放热度(开方抑制头部) + 近期播放 + 熟悉度 + 每日扰动；
 * - 同歌手最多 2 首，避免一个人刷屏；
 * - 冷启动（没有足够听歌数据）时优雅退化为「最近入库 + 随机」。
 */
object Recommendations {

    data class Stats(
        val songCount: Int,
        val albumCount: Int,
        val artistCount: Int,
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
    ): List<Song> {
        if (songs.isEmpty()) return emptyList()

        val byId = songs.associateBy { it.id }
        val maxCount = playCounts.values.maxOrNull()?.coerceAtLeast(1) ?: 1
        val recentSize = recentIds.size.coerceAtLeast(1)
        // 最近播放排名分：越靠前越高（1.0 → 0）
        val recentRank = recentIds.withIndex().associate { (idx, id) -> id to (1f - idx.toFloat() / recentSize) }
        val seed = daySeed() xor (salt * 0x9E3779B9)
        val rnd = Random(seed)

        val scored = songs.map { s ->
            val count = playCounts[s.id] ?: 0
            val heat = kotlin.math.sqrt(count.toFloat() / maxCount)          // 热度，开方抑制超级头部
            val fav = if (s.id in favorites) 0.9f else 0f
            val recent = (recentRank[s.id] ?: 0f) * 0.9f
            val familiar = if (count > 0) 0.35f else 0f                       // 听过的略优先，保证"懂你"
            val fresh = min(1f, s.dateAdded / 1_000_000_000f / 2f) * 0f       // 占位，dateAdded 用得少
            val jitter = rnd.nextFloat() * 0.85f                              // 每日扰动，让列表隔天不同
            val score = heat + fav + recent + familiar + fresh + jitter
            s to score
        }.sortedByDescending { it.second }

        // 贪心挑选：同歌手最多 2 首
        val picked = LinkedHashSet<Song>()
        val artistCount = HashMap<String, Int>()
        for ((song, _) in scored) {
            if (picked.size >= limit) break
            val c = artistCount[song.artist] ?: 0
            if (c >= 2) continue
            picked.add(song)
            artistCount[song.artist] = c + 1
        }
        // 歌手种类不足导致没选满时，放宽带满
        if (picked.size < limit) {
            for ((song, _) in scored) {
                if (picked.size >= limit) break
                picked.add(song)
            }
        }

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
