package com.mucar.player.data.online

import android.os.SystemClock
import com.mucar.player.data.Prefs
import com.mucar.player.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

object QqStore {

    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    private const val REFERER = "https://y.qq.com/n/ryqq/player"
    private const val CONNECT_TIMEOUT = 6_000
    private const val READ_TIMEOUT = 8_000
    private const val MIN_GAP_MS = 800L
    private const val MATCH_MIN_SCORE = 100

    /**
     * 3.4.6：2026-12 实测 c.y.qq.com/client_search_cp 持续 HTTP 500，
     * GitHub 上同类项目早已改用 search_for_qq_cp；本机实测 shc 域名 200、约 380ms、
     * 返回字段与旧接口完全一致。旧端点保留为后备，但连续失败后熔断 10 分钟，
     * 避免三级降级检索词各等一次 5 秒，把整条在线补全/评论链路拖慢。
     */
    private const val SEARCH_PRIMARY =
        "https://shc.y.qq.com/soso/fcgi-bin/search_for_qq_cp?w=%s&p=1&n=12&format=json"
    private const val SEARCH_LEGACY =
        "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=%s&p=1&n=12&format=json"
    private const val LEGACY_BACKOFF_MS = 10 * 60_000L

    private val gate = Mutex()
    private var lastAt = 0L
    @Volatile
    private var legacySearchDisabledUntil = 0L

    data class SongHit(
        val id: Long,
        val mid: String,
        val title: String,
        val artist: String,
        val album: String?,
        val albumMid: String?,
        val durationMs: Long,
        val publishTime: Long,
        /** 3.4.18：平台歌手 id（singermid），用于查歌手信息 */
        val singerMid: String = "",
    )

    data class SearchOutcome(val hit: SongHit?, val note: String, val score: Int = 0)

    data class LyricResult(
        val lrc: String?,
        val translation: String?,
    )

    /**
     * 3.2.1 多路降级搜索（LDDC / 163MusicLyrics 的做法）。
     *
     * 旧版只发一条「歌手 + 歌名」，本地文件名带音轨号/扩展名、或歌手是 `<unknown>` 时
     * 上游直接返回 0 条，整首就判失败。现在由 [OnlineStore.searchTerms] 生成最多 3 条
     * 检索词（歌手+歌名 → 纯歌名 → 歌名片段），逐条打分取全局最佳；分数够高就提前停，
     * 避免无谓请求触发风控。命中曲目 id 同时给评论页当 topid 用。
     *
     * 3.4.6：2026-12 旧 `client_search_cp` 实测持续 HTTP 500，主搜索切换到
     * `search_for_qq_cp(shc)`；旧端点仅作后备并带 10 分钟熔断。两者返回结构相同，
     * 因此 [scoreCandidates] 不用改。
     */
    suspend fun search(song: Song, queryTitle: String? = null, queryArtist: String? = null): SearchOutcome {
        val rawArtist = queryArtist?.takeIf { it.isNotBlank() } ?: song.artist
        val rawTitle = queryTitle?.takeIf { it.isNotBlank() } ?: song.title
        val title = OnlineStore.cleanTitle(rawTitle, rawArtist)
        if (title.isBlank()) return SearchOutcome(null, "歌名为空")
        val artist = OnlineStore.cleanArtist(rawArtist)
        val wantT = OnlineStore.normalize(title)
        val wantA = OnlineStore.normalize(artist)

        var best: SongHit? = null
        var bestScore = Int.MIN_VALUE
        var lastNote = ""
        for (term in OnlineStore.searchTerms(rawTitle, rawArtist)) {
            val (body, endpoint) = searchBody(term)
            if (body == null) {
                lastNote = if (endpoint == "legacy-cooling") {
                    "QQ音乐搜索端点暂不可用(旧端点冷却中)"
                } else {
                    "QQ音乐网络不可达或超时"
                }
                continue
            }
            com.mucar.player.data.AppLog.d("QQ搜索", "搜索端点=$endpoint 词=\"$term\"")
            val arr = runCatching {
                JSONObject(body).optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list")
            }.getOrNull()
            if (arr == null || arr.length() == 0) {
                lastNote = "QQ音乐没有这首歌"
                continue
            }
            val (hit, score) = scoreCandidates(arr, wantT, wantA, song.durationMs)
            if (score > bestScore) {
                bestScore = score
                best = hit
            }
            // 歌名 + 歌手双精确（≈150 分以上）基本可确定命中，不必再跑降级查询
            if (best != null && bestScore >= 150) break
        }
        return if (best != null && best.id > 0 && bestScore >= MATCH_MIN_SCORE) {
            com.mucar.player.data.AppLog.i(
                "QQ搜索",
                "命中 ${best.title} / ${best.artist} (songid=${best.id}, 分=${bestScore}) 词=\"$rawTitle|$rawArtist\"",
            )
            SearchOutcome(best, "", bestScore)
        } else {
            val note = when {
                bestScore == Int.MIN_VALUE -> lastNote.ifBlank { "QQ音乐没有可用候选" }
                else -> "QQ音乐候选相似度不足(最高 ${bestScore} 分，低于 $MATCH_MIN_SCORE)"
            }
            com.mucar.player.data.AppLog.w("QQ搜索", "未命中 $note 词=\"$rawTitle|$rawArtist\"")
            SearchOutcome(null, note)
        }
    }

    /**
     * 3.4.6 搜索端点编排：主用实测可用的 search_for_qq_cp(shc)，
     * 旧 client_search_cp 仅作短时后备；两端都失败时熔断旧端点，避免每个降级词都白等 5 秒。
     * 返回「响应正文 或 null」与「实际端点标记」。
     */
    private suspend fun searchBody(term: String): Pair<String?, String> {
        val q = OnlineStore.enc(term)
        val primary = httpGet(
            java.lang.String.format(java.util.Locale.US, SEARCH_PRIMARY, q),
        )
        if (primary != null) {
            legacySearchDisabledUntil = 0L
            return primary to "search_for_qq_cp(shc)"
        }

        if (SystemClock.elapsedRealtime() < legacySearchDisabledUntil) {
            return null to "legacy-cooling"
        }
        val legacy = httpGet(
            java.lang.String.format(java.util.Locale.US, SEARCH_LEGACY, q),
        )
        if (legacy != null) {
            legacySearchDisabledUntil = 0L
            return legacy to "client_search_cp(c.y)"
        }
        legacySearchDisabledUntil = SystemClock.elapsedRealtime() + LEGACY_BACKOFF_MS
        com.mucar.player.data.AppLog.w(
            "QQ搜索",
            "主备搜索端点均不可用，旧端点冷却 ${LEGACY_BACKOFF_MS / 60_000L} 分钟",
        )
        return null to "failed"
    }

    // ---------- 3.4.19：网络关键词搜索（对齐 LX tx/musicSearch） ----------

    /** QQ 关键词搜索，返回多个结果（不做本地匹配打分），供网络搜索页使用 */
    suspend fun keywordSearch(keyword: String, page: Int = 1, limit: Int = 20): List<SourceHit> {
        if (keyword.isBlank() || !Prefs.onlineEnabled) return emptyList()
        val (body, _) = searchBody(keyword)
        if (body.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONObject(body).optJSONObject("data")?.optJSONObject("song")?.optJSONArray("list")
                ?: return emptyList()
            val results = mutableListOf<SourceHit>()
            for (i in 0 until minOf(arr.length(), limit)) {
                val o = arr.optJSONObject(i) ?: continue
                val singers = o.optJSONArray("singer")
                val names = StringBuilder()
                var singerMid = ""
                if (singers != null) {
                    for (j in 0 until singers.length()) {
                        if (j > 0) names.append("、")
                        val so = singers.optJSONObject(j)
                        names.append(so?.optString("name").orEmpty())
                        if (singerMid.isBlank()) singerMid = so?.optString("mid").orEmpty()
                    }
                }
                val albumMid = o.optStringOrNull("albummid") ?: ""
                results.add(
                    SourceHit(
                        source = SourceIds.QQ,
                        label = "QQ音乐",
                        id = o.optLong("songid", 0L).toString(),
                        title = OnlineStore.htmlDecode(o.optString("songname", "")).orEmpty(),
                        artist = OnlineStore.htmlDecode(names.toString()).orEmpty(),
                        album = OnlineStore.htmlDecode(o.optStringOrNull("albumname")),
                        durationMs = o.optLong("interval", 0L) * 1000L,
                        publishTime = o.optLong("pubtime", 0L) * 1000L,
                        coverUrl = if (albumMid.isNotBlank())
                            "https://y.gtimg.cn/music/photo_new/T002R300x300M000$albumMid.jpg" else null,
                        extra = o.optString("songmid", ""),
                        extra2 = albumMid,
                        artistId = singerMid,
                        albumId = albumMid,
                    ),
                )
            }
            results
        }.getOrDefault(emptyList())
    }

    /** 给单次搜索返回的候选打分，返回「最佳候选 + 分数」。 */
    private fun scoreCandidates(
        arr: org.json.JSONArray,
        wantT: String,
        wantA: String,
        durationMs: Long,
    ): Pair<SongHit?, Int> {
        var best: SongHit? = null
        var bestScore = Int.MIN_VALUE
        for (i in 0 until minOf(arr.length(), 12)) {
            val o = arr.optJSONObject(i) ?: continue
            var score = 0
            val t = OnlineStore.normalize(o.optString("songname"))
            val ts = OnlineStore.scoreTitleMatch(wantT, t)
            if (ts == 0) continue
            score += ts
            var names = ""
            var singerMid = ""
            val singers = o.optJSONArray("singer")
            if (singers != null) {
                val sb = StringBuilder()
                for (j in 0 until singers.length()) {
                    if (j > 0) sb.append('、')
                    val so = singers.optJSONObject(j)
                    sb.append(so?.optString("name").orEmpty())
                    if (singerMid.isBlank()) singerMid = so?.optString("mid").orEmpty()
                }
                names = sb.toString()
            }
            val singersMatch = (0 until (singers?.length() ?: 0)).any { j ->
                OnlineStore.normalize(singers?.optJSONObject(j)?.optString("name")) == wantA
            }
            if (wantA.isNotEmpty() && !singersMatch) continue
            if (wantA.isNotEmpty()) score += 60
            val d = o.optLong("interval", 0L) * 1000L
            val diff = if (durationMs > 0 && d > 0) abs(d - durationMs) else -1L
            if (diff >= 0) {
                score += when {
                    diff <= 2_000L -> 50
                    diff <= 5_000L -> 30
                    diff <= 12_000L -> 12
                    else -> -20
                }
            }
            if (score > bestScore) {
                bestScore = score
                best = SongHit(
                    id = o.optLong("songid", 0L),
                    mid = o.optString("songmid", ""),
                    title = o.optString("songname", ""),
                    artist = names,
                    album = o.optStringOrNull("albumname"),
                    albumMid = o.optStringOrNull("albummid"),
                    durationMs = d,
                    publishTime = o.optLong("pubtime", 0L),
                    singerMid = singerMid,
                )
            }
        }
        return best to bestScore
    }

    suspend fun lyric(id: Long, mid: String): LyricResult? {
        if (id <= 0L || mid.isBlank()) return null
        val body = httpGet(
            "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=$mid&musicid=$id&format=json&g_tk=5381",
        ) ?: return null
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return null
        fun text(key: String): String? =
            o.optString(key).takeIf { it.isNotBlank() }
        val lrcB64 = text("lyric") ?: return null
        val lrc = runCatching { String(java.util.Base64.getDecoder().decode(lrcB64), Charsets.UTF_8) }.getOrNull() ?: return null
        val t = runCatching { String(java.util.Base64.getDecoder().decode(text("trans") ?: ""), Charsets.UTF_8) }.getOrNull()
            ?.takeIf { it.isNotBlank() }
        return LyricResult(lrc, t)
    }

    /**
     * 专辑封面 URL。
     *
     * 3.4.14：旧的 `img.y.qq.com/music/p/album/{mid}_600.jpg` 已失效——无论 albumMid
     * 是什么、请求什么尺寸，恒定返回同一张 120x120 占位图（MD5 fee9458c29cd…，约 5KB）。
     * 日志里多首不同的歌封面都是 120x120 / 1907B，就是这个端点骗过了 1024B 的校验。
     * GitHub 上 QQ 音乐 API（wp_MusicApi / QQMusicApi）一致确认现行端点是
     * `y.gtimg.cn/music/photo_new/T002R500x500M000{albummid}.jpg`，实测返回真实
     * 500x500 JPEG（约 110KB）。这里不再预下载验证（占位图也能骗过字节门槛），
     * 直接返回 URL，交给 OnlineStore.ensureCover 统一下载 + 占位图尺寸校验。
     */
    suspend fun coverUrl(albumMid: String?): String? {
        if (albumMid.isNullOrBlank()) return null
        return "https://y.gtimg.cn/music/photo_new/T002R500x500M000${albumMid.trim()}.jpg"
    }

    // ---------------- 歌曲评论（QQ音乐公开 H5 接口，2026-11-26 实测可用） ----------------

    data class CommentItem(
        val id: String,
        val nick: String,
        /** 已把 http:// 换成 https://，避免 Android 9+ 明文流量被系统拦截 */
        val avatarUrl: String?,
        val content: String,
        val likeCount: Int,
        /** 秒级 Unix 时间戳 */
        val timeSec: Long,
        val isHot: Boolean,
        /** 被回复的昵称，没有则为 null */
        val replyTo: String?,
        /** 3.4.6 多平台评论：评论来源，UI 会显示在时间旁边 */
        val platform: String = "QQ音乐",
    )

    data class CommentPage(
        /** 顶层 hot_comment.commentlist，只在第一页返回 */
        val hot: List<CommentItem>,
        /** comment.commentlist，按 pagenum 分页 */
        val latest: List<CommentItem>,
        val total: Int,
        val page: Int,
        val hasMore: Boolean,
    )

    /**
     * 取一首歌的评论。
     *
     * 接口：`fcg_global_comment_h5.fcg?biztype=1&topid=<songid>&cmd=8&pagenum=&pagesize=`
     * 明文 GET、无需登录、无需 g_tk；沿用本文件已有的 UA / Referer / 800ms 串行限速。
     * 非官方公开接口，失败一律返回 null 由上层降级，不影响播放。
     */
    suspend fun comments(topid: Long, pagenum: Int = 0, pageSize: Int = 25): CommentPage? {
        if (topid <= 0L || pagenum < 0) return null
        val url = "https://c.y.qq.com/base/fcgi-bin/fcg_global_comment_h5.fcg" +
            "?biztype=1&topid=$topid&cmd=8&pagenum=$pagenum&pagesize=$pageSize"
        val body = httpGet(url) ?: return null
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (o.optInt("code", -1) != 0) return null
        val c = o.optJSONObject("comment") ?: return null
        val total = c.optInt("commenttotal", 0)
        val hot = parseComments(
            o.optJSONObject("hot_comment")?.optJSONArray("commentlist"),
            hot = true,
        )
        val latest = parseComments(c.optJSONArray("commentlist"), hot = false)
        val consumed = (pagenum.toLong() + 1L) * pageSize
        return CommentPage(
            hot = hot,
            latest = latest,
            total = total,
            page = pagenum,
            hasMore = consumed < total && latest.isNotEmpty(),
        )
    }

    private fun parseComments(arr: org.json.JSONArray?, hot: Boolean): List<CommentItem> {
        if (arr == null || arr.length() == 0) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val x = arr.optJSONObject(i) ?: continue
                val content = cleanComment(x.optString("rootcommentcontent"))
                if (content.isBlank()) continue
                val nick = x.optString("nick").trim().ifBlank { "QQ音乐用户" }
                val avatar = x.optString("avatarurl").takeIf { it.isNotBlank() }
                    ?.replaceFirst("http://", "https://")
                val reply = x.optString("rootcommentnick").trim()
                    .takeIf { it.isNotBlank() && it != nick }
                add(
                    CommentItem(
                        id = "qq:" + x.optString("commentid")
                            .ifBlank { x.optString("rootcommentid") },
                        nick = nick,
                        avatarUrl = avatar,
                        content = content,
                        likeCount = x.optInt("praisenum", 0),
                        timeSec = x.optLong("time", 0L),
                        isHot = hot || x.optInt("is_hot", 0) > 0,
                        replyTo = reply,
                        platform = "QQ音乐",
                    )
                )
            }
        }
    }

    /** 去掉评论里的 [em] 表情标签与多余空白 */
    private fun cleanComment(raw: String): String = raw
        .replace(Regex("""\[em\].*?\[/em\]"""), "")
        .replace(Regex("""\s+"""), " ")
        .trim()

    private suspend fun httpGet(url: String): String? {
        if (!Prefs.onlineEnabled) return null
        gate.withLock {
            val wait = MIN_GAP_MS - (SystemClock.elapsedRealtime() - lastAt)
            if (wait > 0) delay(wait)
            lastAt = SystemClock.elapsedRealtime()
        }
        return withContext(Dispatchers.IO) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT
                    readTimeout = READ_TIMEOUT
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", UA)
                    setRequestProperty("Referer", REFERER)
                    setRequestProperty("Accept", "application/json, text/plain, */*")
                }
                val code = conn.responseCode
                if (code == 429 || code !in 200..299) return@withContext null
                conn.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
    }

    // ---------- 3.4.18：歌手 / 专辑 信息（QQ v8 公开接口） ----------

    /** QQ 歌手信息。artistId 为 singermid，name 为歌手名（兜底）。 */
    suspend fun artistInfo(artistId: String, name: String): ArtistInfo? {
        if (artistId.isBlank() || !Prefs.onlineEnabled) return null
        val body = httpGet(
            "https://c.y.qq.com/v8/fcg-bin/fcg_v8_singer_detail.fcg?singermid=$artistId&format=json",
        ) ?: return null
        return runCatching {
            val o = JSONObject(body)
            val d = o.optJSONObject("data") ?: return null
            ArtistInfo(
                source = SourceIds.QQ,
                artistId = artistId,
                name = d.optString("singer_name").ifBlank { name },
                picUrl = d.optString("singer_pic").ifBlank { null },
                songCount = d.optInt("song_num", 0),
                albumCount = d.optInt("album_num", 0),
            )
        }.getOrNull()
    }

    /** QQ 专辑信息。albumId 为 albummid。 */
    suspend fun albumInfo(albumId: String, name: String, artist: String): AlbumInfo? {
        if (albumId.isBlank() || !Prefs.onlineEnabled) return null
        val body = httpGet(
            "https://c.y.qq.com/v8/fcg-bin/fcg_v8_album_info_cache.fcg?albummid=$albumId&format=json",
        ) ?: return null
        return runCatching {
            val o = JSONObject(body)
            val d = o.optJSONObject("data") ?: return null
            AlbumInfo(
                source = SourceIds.QQ,
                albumId = albumId,
                name = d.optString("album_name").ifBlank { name },
                artist = d.optString("singer_name").ifBlank { artist },
                picUrl = d.optString("album_pic").ifBlank { null },
                publishTime = parseQqTime(d.optString("publish_time")),
                songCount = d.optInt("song_num", 0),
            )
        }.getOrNull()
    }

    /** QQ 专辑歌曲列表。albumId 为 albummid，用于补全专辑缺失歌曲。 */
    suspend fun albumSongs(albumId: String, name: String, artist: String): List<AlbumSong> {
        if (albumId.isBlank() || !Prefs.onlineEnabled) return emptyList()
        val body = httpGet(
            "https://c.y.qq.com/v8/fcg-bin/fcg_v8_album_detail_cp.fcg?albummid=$albumId&num=50&format=json",
        ) ?: return emptyList()
        return runCatching {
            val arr = JSONObject(body).optJSONObject("data")?.optJSONArray("songlist")
                ?: return@runCatching emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val s = arr.optJSONObject(i) ?: return@mapNotNull null
                AlbumSong(
                    songId = s.optLong("songid"),
                    songmid = s.optString("songmid"),
                    title = s.optString("songname").ifBlank { name },
                    artist = s.optString("singername").ifBlank { artist },
                    album = s.optString("albumname").ifBlank { name },
                    durationMs = s.optInt("interval", 0) * 1000L,
                    picUrl = s.optString("albumpic").ifBlank { null },
                )
            }
        }.getOrDefault(emptyList())
    }

    /** QQ 时间戳：秒或毫秒，统一返回毫秒；非法返回 0。 */
    private fun parseQqTime(raw: String): Long = runCatching {
        val n = raw.trim().toLongOrNull() ?: return@runCatching 0L
        when {
            n < 1_000_000_000L -> n * 1000L
            else -> n
        }
    }.getOrDefault(0L)

    private suspend fun httpGetBytes(url: String): ByteArray? {
        if (!Prefs.onlineEnabled) return null
        gate.withLock {
            val wait = MIN_GAP_MS - (SystemClock.elapsedRealtime() - lastAt)
            if (wait > 0) delay(wait)
            lastAt = SystemClock.elapsedRealtime()
        }
        return withContext(Dispatchers.IO) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT
                    readTimeout = READ_TIMEOUT
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", UA)
                    setRequestProperty("Referer", REFERER)
                    setRequestProperty("Accept", "image/*,*/*")
                }
                val code = conn.responseCode
                if (code == 429 || code !in 200..299) return@withContext null
                conn.inputStream.use { it.readBytes() }
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val v = optString(key, "")
        return v.takeIf { it.isNotBlank() }
    }
}
