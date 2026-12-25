package com.mucar.player.data

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

/** 一条播放历史：歌曲 id + 最近一次播放时刻（ms；0 = 旧版最近播放迁移来的，无时刻）。 */
data class PlayHistoryEntry(val songId: Long, val playedAtMs: Long)

/**
 * 播放历史纯逻辑（无 Android 依赖，可单测）。
 *
 * 与旧「最近播放」（recent，最多 50、只存 id、供首页推荐）并行：
 * 历史页用这里（最多 [MAX_ENTRIES]、带时刻、可单删/清空），
 * 单删/清空时 VM 同步 recent，避免首页还留着已删记录。
 * 同一首重复播放只保留最新一条并置顶。
 */
object PlayHistoryLogic {

    const val MAX_ENTRIES = 200

    fun push(
        history: List<PlayHistoryEntry>,
        songId: Long,
        playedAtMs: Long,
    ): List<PlayHistoryEntry> {
        if (songId == 0L) return history
        return (listOf(PlayHistoryEntry(songId, playedAtMs.coerceAtLeast(0L))) +
            history.filterNot { it.songId == songId }).take(MAX_ENTRIES)
    }

    fun remove(history: List<PlayHistoryEntry>, songId: Long): List<PlayHistoryEntry> =
        history.filterNot { it.songId == songId }

    /** 旧版最近播放（无时刻）迁移种子：保序、去重、时刻记 0。 */
    fun seedFromRecent(recentIds: List<Long>): List<PlayHistoryEntry> =
        recentIds.filter { it != 0L }.distinct().take(MAX_ENTRIES)
            .map { PlayHistoryEntry(it, 0L) }

    /** 备份追加合并：同 id 取较新时刻，按时刻倒序（无时刻的排后面保序）。 */
    fun merge(
        current: List<PlayHistoryEntry>,
        backup: List<PlayHistoryEntry>,
    ): List<PlayHistoryEntry> {
        val byId = LinkedHashMap<Long, PlayHistoryEntry>()
        (current + backup).forEach { e ->
            if (e.songId == 0L) return@forEach
            val old = byId[e.songId]
            if (old == null || e.playedAtMs > old.playedAtMs) byId[e.songId] = e
        }
        return byId.values
            .sortedWith(compareByDescending<PlayHistoryEntry> { it.playedAtMs })
            .take(MAX_ENTRIES)
    }

    fun encode(history: List<PlayHistoryEntry>): String {
        val arr = JSONArray()
        history.filter { it.songId != 0L }.distinctBy { it.songId }
            .take(MAX_ENTRIES)
            .forEach {
                arr.put(
                    JSONObject().put("id", it.songId)
                        .put("at", it.playedAtMs.coerceAtLeast(0L)),
                )
            }
        return arr.toString()
    }

    fun decode(raw: String?): List<PlayHistoryEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<PlayHistoryEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optLong("id", 0L)
            if (id == 0L || out.any { it.songId == id }) continue
            out += PlayHistoryEntry(id, o.optLong("at", 0L).coerceAtLeast(0L))
            if (out.size >= MAX_ENTRIES) break
        }
        return out
    }

    private val timeFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    private val dayFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 HH:mm")
    private val yearFmt: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm")

    /** 历史行时刻文案：今天/昨天/同年日期/跨年日期；无时刻（迁移数据）显示「以前播放」。 */
    fun timeLabel(
        playedAtMs: Long,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        if (playedAtMs <= 0L) return "以前播放"
        val at = Instant.ofEpochMilli(playedAtMs).atZone(zone)
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        return when {
            at.toLocalDate().isEqual(now.toLocalDate()) -> "今天 " + at.format(timeFmt)
            at.toLocalDate().isEqual(now.toLocalDate().minusDays(1)) ->
                "昨天 " + at.format(timeFmt)
            at.year == now.year -> at.format(dayFmt)
            else -> at.format(yearFmt)
        }
    }
}
