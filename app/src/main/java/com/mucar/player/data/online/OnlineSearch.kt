package com.mucar.player.data.online

import com.mucar.player.data.AppLog
import com.mucar.player.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 3.4.19：网络歌曲搜索（对齐 LX musicSearch）。
 *
 * 在播放器里按关键词搜索网络歌曲，四平台并发搜索、各自短超时、
 * 按来源优先级合并去重，结果用 JS 音源脚本解析播放直链播放。
 *
 * ## 链路
 * 并发：QQ音乐 + 网易云 + 酷狗 + 酷我（各自带 4.5s 超时）
 * 合并：按来源优先级（QQ → 网易 → 酷狗 → 酷我）拼接，同标题+歌手去重
 *
 * ## 使用边界
 * 全部为非官方公开接口，只取搜索结果元数据（歌名/歌手/专辑/id），
 * 不取播放地址（播放地址走 JS 音源脚本 musicUrl）。
 */
object OnlineSearch {

    private const val TAG = "网络搜索"
    private const val SEARCH_TIMEOUT_MS = 4_500L

    /** 同一首歌在单个平台的候选（用于多平台挨个试播放） */
    data class Candidate(
        val source: String,
        val songId: String,
        val songmid: String,
        /** 该平台候选时长，多平台挨个试时优先选时长接近的版本，避免 Live/翻唱 */
        val durationMs: Long = 0L,
    )

    /** 搜索结果项（UI 层用） */
    data class Result(
        val source: String,
        val sourceLabel: String,
        val songId: String,
        val songmid: String,
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
        val coverUrl: String?,
        /** 平台歌手 id（用于查歌手信息） */
        val artistId: String = "",
        /** 平台专辑 id（用于查专辑信息） */
        val albumId: String = "",
        /** 3.4.22：同一首歌在其他平台的候选（点击播放时挨个平台试） */
        val alternates: List<Candidate> = emptyList(),
    )

    /**
     * 按关键词搜索网络歌曲。四平台并发，按优先级合并去重。
     * [keyword] 搜索词；返回合并后的结果列表。
     */
    suspend fun search(keyword: String): List<Result> = withContext(Dispatchers.IO) {
        if (!Prefs.onlineEnabled || keyword.isBlank()) return@withContext emptyList()
        val started = android.os.SystemClock.elapsedRealtime()
        val outcomes: Map<String, List<SourceHit>> = coroutineScope {
            SourceRegistry.all.map { src ->
                async {
                    val sid = src.id
                    if (SourceRegistry.isCooling(sid)) return@async sid to emptyList<SourceHit>()
                    val hits = withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
                        runCatching { src.keywordSearch(keyword) }.getOrDefault(emptyList())
                    } ?: emptyList()
                    sid to hits
                }
            }.associate { it.await() }
        }

        // 按来源优先级合并，同标题+歌手归为一组（保留多平台候选，播放时挨个试）
        val groups = LinkedHashMap<String, MutableList<SourceHit>>()
        for (src in SourceRegistry.all) {
            val hits = outcomes[src.id] ?: continue
            for (h in hits) {
                val key = OnlineStore.normalize(h.title) + "|" + OnlineStore.normalize(h.artist)
                groups.getOrPut(key) { mutableListOf() }.add(h)
            }
        }
        val results = mutableListOf<Result>()
        for ((_, group) in groups) {
            // 组内已按来源优先级排序（SourceRegistry 顺序），第一个是主平台
            val primary = group.first()
            val alternates = group.drop(1).map { h ->
                Candidate(h.source, h.id, h.extra, h.durationMs)
            }
            results.add(
                Result(
                    source = primary.source,
                    sourceLabel = primary.label,
                    songId = primary.id,
                    songmid = primary.extra,
                    title = primary.title,
                    artist = primary.artist,
                    album = primary.album ?: "",
                    durationMs = primary.durationMs,
                    coverUrl = primary.coverUrl,
                    artistId = primary.artistId,
                    albumId = primary.albumId,
                    alternates = alternates,
                ),
            )
        }
        AppLog.i(
            TAG,
            "搜索 \"$keyword\" -> ${results.size} 条 " +
                "来源=${outcomes.filter { it.value.isNotEmpty() }.keys.joinToString(",")} " +
                "耗时=${android.os.SystemClock.elapsedRealtime() - started}ms",
        )
        results
    }

    /**
     * 把搜索结果解析成在线播放直链（走 JS 音源脚本 musicUrl）。
     * 3.4.22：多平台挨个试——同一首歌的各平台候选依次解析，哪个平台的源能出链接就用哪个。
     * [result] 搜索结果（含多平台候选）；返回 (直链, 成功平台标签)，失败返回 null。
     */
    suspend fun resolveUrl(result: Result): Pair<String, String>? {
        if (!Prefs.jsSourceEnabled) return null
        val scripts = JsSourceHost.all()
            .filter { it.enabled && it.content.isNotBlank() }
            .sortedBy { it.priority }
        if (scripts.isEmpty()) return null

        fun lxSourceOf(sid: String): String? = when (sid) {
            SourceIds.QQ -> "tx"
            SourceIds.NETEASE -> "wy"
            SourceIds.KUGOU -> "kg"
            SourceIds.KUWO -> "kw"
            else -> null
        }

        fun labelOfLx(lx: String): String = SourceRegistry.labelOf(
            when (lx) {
                "tx" -> SourceIds.QQ
                "wy" -> SourceIds.NETEASE
                "kg" -> SourceIds.KUGOU
                "kw" -> SourceIds.KUWO
                else -> lx
            },
        ).ifBlank { lx }

        // 1) 多平台挨个试：主平台候选 + 同首歌的其他平台候选，按来源优先级顺序
        val mainDur = result.durationMs
        val mainCand = Candidate(result.source, result.songId, result.songmid, mainDur)
        // 时长接近主结果的候选优先试，减少同名 Live/翻唱版本被误播
        val orderedAlt = result.alternates.sortedBy { cand ->
            if (cand.durationMs <= 0L || mainDur <= 0L) Long.MAX_VALUE / 2
            else kotlin.math.abs(cand.durationMs - mainDur)
        }
        val candidates = listOf(mainCand) + orderedAlt
        for (cand in candidates) {
            val lxSource = lxSourceOf(cand.source) ?: continue
            for (meta in scripts) {
                if (!meta.sources.contains(lxSource)) continue
                val r = JsSourceHost.resolveMusicUrl(
                    meta.content, lxSource, cand.songmid.ifBlank { cand.songId },
                    result.title, result.artist, result.album,
                )
                val url = OnlinePlayback.extractUrl(r.text)
                if (url != null) {
                    OnlineHeaders.put(url, OnlinePlayback.extractHeaders(r.text))
                    AppLog.i(TAG, "解析命中 ${result.title} -> ${meta.name}[$lxSource]")
                    return url to labelOfLx(lxSource)
                }
            }
        }

        // 2) 兜底：让所有脚本自行搜索
        for (meta in scripts) {
            for (sid in meta.sources) {
                val r = JsSourceHost.resolveMusicUrl(
                    meta.content, sid, "", result.title, result.artist, result.album,
                )
                val url = OnlinePlayback.extractUrl(r.text)
                if (url != null) {
                    OnlineHeaders.put(url, OnlinePlayback.extractHeaders(r.text))
                    AppLog.i(TAG, "兜底命中 ${result.title} -> ${meta.name}[$sid]")
                    return url to labelOfLx(sid)
                }
            }
        }
        return null
    }

    /** 检测源结果项 */
    data class SourceStatus(
        val source: String,
        val label: String,
        val ok: Boolean,
        val latencyMs: Long,
        val error: String = "",
    )

    /**
     * 并发检测四平台搜索连通性和延迟。
     * 每个平台发一条简单搜索请求，测响应时间，返回各平台状态。
     */
    suspend fun testSources(): List<SourceStatus> = withContext(Dispatchers.IO) {
        if (!Prefs.onlineEnabled) return@withContext emptyList()
        val testKeyword = "test"
        coroutineScope {
            SourceRegistry.all.map { src ->
                async {
                    val started = android.os.SystemClock.elapsedRealtime()
                    val ok = SourceRegistry.isCooling(src.id)
                    if (ok) {
                        return@async SourceStatus(src.id, src.label, false, 0, "冷却中")
                    }
                    val results = withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
                        runCatching { src.keywordSearch(testKeyword, 1, 1) }.getOrDefault(emptyList())
                    }
                    val latency = android.os.SystemClock.elapsedRealtime() - started
                    if (results == null) {
                        SourceStatus(src.id, src.label, false, latency, "超时")
                    } else if (results.isEmpty()) {
                        SourceStatus(src.id, src.label, false, latency, "无结果")
                    } else {
                        SourceStatus(src.id, src.label, true, latency)
                    }
                }
            }.awaitAll()
        }
    }
}
