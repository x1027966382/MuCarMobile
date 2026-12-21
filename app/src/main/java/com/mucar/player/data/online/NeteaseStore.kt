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

/**
 * 网易云音乐匿名公开接口，给在线补全当「第二/第三源」。
 *
 * ## 为什么要接它（GitHub 调研 + 本机实测）
 *
 * - [LRCLIB#127](https://github.com/tranxuanthang/lrclib/issues/127)：LRCLIB 官方目前**不托管翻译歌词**，
 *   理由是译文主观、审核成本高、且属于衍生作品。所以译文只能另找源。
 * - [dsh-music-player 可行性报告](https://github.com/kendu76/dsh-music-player/blob/main/docs/netease-integration-research.md)：
 *   `GET /api/song/lyric?id=&lv=-1&kv=-1&tv=-1` 匿名可拿 `lrc.lyric`（原文）、
 *   `tlyric.lyric`（逐句翻译）、`romalrc.lyric`（罗马音），「歌词是所有能力里最稳定的一类，
 *   无频控级反爬、无需登录」。
 * - [StarryPlayer 插件文档](https://github.com/Mrs4s/StarryPlayer/blob/main/docs/plugin-development.md)：
 *   译文的通行契约是**独立带时间戳的 LRC**（`translation?` 字段），不是把两语塞进同一行。
 * - 本机实测：`ブルーバード いきものがかり` → `id=718765`、218453ms（本地 218613ms，差 160ms），
 *   返回 39 行原文 + 36 行中文译文，时间戳逐行对齐；`/api/song/detail` 可取 600×600 封面。
 *
 * ## 使用边界
 *
 * 这是**非官方公开接口**，可能变动；在线补全作为 QQ音乐 之外的第二源，
 * 3.4.6 起评论页也会并发请求它的公开评论端点。全部请求带 UA + Referer、
 * 串行最小间隔 800ms、不登录、不取播放地址、不碰任何付费内容。
 * 标题/歌手/时长三项打分与 [OnlineStore] 共用同一套清洗规则，宁可不配也不贴错歌。
 */
object NeteaseStore {

    private const val UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
    private const val REFERER = "https://music.163.com"
    private const val CONNECT_TIMEOUT = 6_000
    private const val READ_TIMEOUT = 8_000
    private const val MIN_GAP_MS = 800L
    private const val MATCH_MIN_SCORE = 100

    private val gate = Mutex()
    private var lastAt = 0L

    data class SongHit(
        val id: Long,
        val title: String,
        val artist: String,
        val album: String?,
        val durationMs: Long,
        val publishTime: Long,
        /** 3.4.18：平台歌手 id（网易 artistId），用于查歌手信息 */
        val artistId: String = "",
        /** 3.4.18：平台专辑 id（网易 albumId），用于查专辑信息 */
        val albumId: String = "",
    )

    data class SearchOutcome(val hit: SongHit?, val note: String, val score: Int = 0)

    data class LyricResult(
        /** 原文 LRC */
        val lrc: String?,
        /** 翻译 LRC：独立时间轴，逐句与原文对应 */
        val translation: String?,
        /** 罗马音 LRC（本版暂不展示，留作后续） */
        val romanization: String?,
    )

    /**
     * 按「歌名 + 歌手」搜一首歌。手动匹配时可用 [queryTitle]/[queryArtist] 覆盖检索词。
     * 打分规则与 QQ音乐 那套一致：文字一分没有时，必须时长差 ≤2 秒才放行。
     */
    suspend fun search(
        song: Song,
        queryTitle: String? = null,
        queryArtist: String? = null,
    ): SearchOutcome {
        val rawArtist = queryArtist?.takeIf { it.isNotBlank() } ?: song.artist
        val rawTitle = queryTitle?.takeIf { it.isNotBlank() } ?: song.title
        val title = OnlineStore.cleanTitle(rawTitle, rawArtist)
        if (title.isBlank()) return SearchOutcome(null, "歌名为空")
        val artist = OnlineStore.cleanArtist(rawArtist)
        val wantT = OnlineStore.normalize(title)
        val wantA = OnlineStore.normalize(artist)
        val wantDur = song.durationMs

        var best: SongHit? = null
        var bestScore = Int.MIN_VALUE
        var lastNote = ""
        // 3.2.1：与 QQ 一致的多路降级，命中即停
        for (term in OnlineStore.searchTerms(rawTitle, rawArtist)) {
            val body = httpGet(
                "https://music.163.com/api/search/get/web?s=${OnlineStore.enc(term)}&type=1&offset=0&limit=12",
            ) ?: run { lastNote = "网易云网络不可达或超时"; continue }
            val arr = runCatching {
                JSONObject(body).optJSONObject("result")?.optJSONArray("songs")
            }.getOrNull()
            if (arr == null || arr.length() == 0) {
                lastNote = "网易云没有这首歌"
                continue
            }
            val (hit, score) = scoreCandidates(arr, wantT, wantA, wantDur)
            if (score > bestScore) {
                bestScore = score
                best = hit
            }
            if (best != null && bestScore >= 150) break
        }

        return if (best != null && best.id > 0 && bestScore >= MATCH_MIN_SCORE) {
            com.mucar.player.data.AppLog.i("网易搜索", "命中 ${best.title} / ${best.artist} (id=${best.id}, 分=${bestScore})")
            SearchOutcome(best, "", bestScore)
        } else {
            val note = when {
                bestScore == Int.MIN_VALUE -> lastNote.ifBlank { "网易云没有可用候选" }
                else -> "网易云候选相似度不足(最高 ${bestScore} 分，低于 $MATCH_MIN_SCORE)"
            }
            com.mucar.player.data.AppLog.w("网易搜索", "未命中 $note 词=\"$rawTitle|$rawArtist\"")
            SearchOutcome(null, note)
        }
    }

    // ---------- 3.4.19：网络关键词搜索（对齐 LX ne/musicSearch） ----------

    /** 网易云关键词搜索，返回多个结果（不做本地匹配打分），供网络搜索页使用 */
    suspend fun keywordSearch(keyword: String, page: Int = 1, limit: Int = 20): List<SourceHit> {
        if (keyword.isBlank() || !Prefs.onlineEnabled) return emptyList()
        val offset = (page - 1) * limit
        val body = httpGet(
            "https://music.163.com/api/search/get/web?s=${OnlineStore.enc(keyword)}&type=1&offset=$offset&limit=$limit",
        ) ?: return emptyList()
        return runCatching {
            val arr = JSONObject(body).optJSONObject("result")?.optJSONArray("songs")
                ?: return emptyList()
            val results = mutableListOf<SourceHit>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val artists = o.optJSONArray("artists")
                val names = StringBuilder()
                var firstArtistId = ""
                if (artists != null) {
                    for (j in 0 until artists.length()) {
                        val ao = artists.optJSONObject(j)
                        names.append(ao?.optString("name").orEmpty())
                        if (firstArtistId.isBlank()) firstArtistId = ao?.optLong("id", 0L)?.toString() ?: ""
                    }
                }
                val al = o.optJSONObject("album")
                results.add(
                    SourceHit(
                        source = SourceIds.NETEASE,
                        label = "网易云",
                        id = o.optLong("id", 0L).toString(),
                        title = OnlineStore.htmlDecode(o.optString("name", "")).orEmpty(),
                        artist = OnlineStore.htmlDecode(names.toString()).orEmpty(),
                        album = OnlineStore.htmlDecode(al?.optString("name", "")?.takeIf { it.isNotBlank() }),
                        durationMs = o.optLong("duration", 0L),
                        publishTime = al?.optLong("publishTime", 0L) ?: 0L,
                        coverUrl = al?.optString("picUrl", "")?.takeIf { it.isNotBlank() },
                        artistId = firstArtistId,
                        albumId = al?.optLong("id", 0L)?.takeIf { it > 0L }?.toString() ?: "",
                    ),
                )
            }
            results
        }.getOrDefault(emptyList())
    }

    private fun scoreCandidates(
        arr: org.json.JSONArray,
        wantT: String,
        wantA: String,
        wantDur: Long,
    ): Pair<SongHit?, Int> {
        var best: SongHit? = null
        var bestScore = Int.MIN_VALUE
        for (i in 0 until minOf(arr.length(), 12)) {
            val o = arr.optJSONObject(i) ?: continue
            var score = 0
            val t = OnlineStore.normalize(o.optString("name"))
            val ts = OnlineStore.scoreTitleMatch(wantT, t)
            if (ts == 0) continue
            score += ts

            val artists = o.optJSONArray("artists")
            val names = buildString {
                if (artists != null) {
                    for (j in 0 until artists.length()) {
                        append(artists.optJSONObject(j)?.optString("name").orEmpty())
                    }
                }
            }
            val firstArtistId = artists?.optJSONObject(0)?.optLong("id", 0L) ?: 0L
            val artistMatch = (0 until (artists?.length() ?: 0)).any { j ->
                OnlineStore.normalize(artists?.optJSONObject(j)?.optString("name")) == wantA
            }
            if (wantA.isNotEmpty() && !artistMatch) continue
            if (wantA.isNotEmpty()) score += 60

            val d = o.optLong("duration", 0L)
            val diff = if (wantDur > 0 && d > 0) kotlin.math.abs(d - wantDur) else -1L
            if (diff >= 0) {
                score += when {
                    diff <= 2_000 -> 50
                    diff <= 5_000 -> 30
                    diff <= 12_000 -> 12
                    else -> -20
                }
            }

            if (score > bestScore) {
                bestScore = score
                val al = o.optJSONObject("album")
                best = SongHit(
                    id = o.optLong("id", 0L),
                    title = o.optString("name", ""),
                    artist = names,
                    album = al?.optString("name", "")?.takeIf { it.isNotBlank() },
                    durationMs = d,
                    publishTime = al?.optLong("publishTime", 0L) ?: 0L,
                    artistId = if (firstArtistId > 0L) firstArtistId.toString() else "",
                    albumId = al?.optLong("id", 0L)?.takeIf { it > 0L }?.toString() ?: "",
                )
            }
        }
        return best to bestScore
    }

    /** 取原文 / 翻译 / 罗马音三份独立 LRC；网络失败返回 null（不伪装成「没有歌词」） */
    suspend fun lyric(id: Long): LyricResult? {
        if (id <= 0L) return null
        val body = httpGet(
            "https://music.163.com/api/song/lyric?id=$id&lv=-1&kv=-1&tv=-1"
        ) ?: return null
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return null
        fun text(key: String): String? =
            o.optJSONObject(key)?.optString("lyric", "")?.takeIf { it.isNotBlank() }
        return LyricResult(text("lrc"), text("tlyric"), text("romalrc"))
    }

    /**
     * 3.4.6 多平台评论：网易云公开评论端点（GitHub 163MusicSpider api.md 记录的
     * `/api/v1/resource/comments/R_SO_4_<id>?limit=&offset=`）。
     * 2026-12-04 真机网络实测 HTTP 200，返回 hotComments / comments / total / more，
     * 无需 weapi/eapi 加密参数；这里统一映射成 [QqStore.CommentPage]，由 CommentStore 聚合。
     */
    suspend fun comments(songId: Long, pagenum: Int = 0, pageSize: Int = 25): QqStore.CommentPage? {
        if (songId <= 0L || pagenum < 0) return null
        val offset = pagenum.toLong() * pageSize
        val body = httpGet(
            "https://music.163.com/api/v1/resource/comments/R_SO_4_$songId" +
                "?limit=$pageSize&offset=$offset",
        ) ?: return null
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return null
        val hotArr = o.optJSONArray("hotComments")
        val latestArr = o.optJSONArray("comments")
        if (hotArr == null && latestArr == null) return null

        val hot = parseComments(hotArr, hot = true)
        val latest = parseComments(latestArr, hot = false)
        val total = o.optInt("total", 0)
        val more = o.optBoolean("more", false)
        val consumed = (pagenum.toLong() + 1L) * pageSize
        com.mucar.player.data.AppLog.i(
            "网易评论",
            "id=$songId page=$pagenum 热评=${hot.size} 最新=${latest.size} 总数=$total",
        )
        return QqStore.CommentPage(
            hot = hot,
            latest = latest,
            total = total,
            page = pagenum,
            hasMore = more || (consumed < total && latest.isNotEmpty()),
        )
    }

    private fun parseComments(
        arr: org.json.JSONArray?,
        hot: Boolean,
    ): List<QqStore.CommentItem> {
        if (arr == null || arr.length() == 0) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val x = arr.optJSONObject(i) ?: continue
                val content = cleanComment(x.optString("content"))
                if (content.isBlank()) continue
                val user = x.optJSONObject("user")
                val nick = user?.optString("nickname").orEmpty().trim().ifBlank { "网易云用户" }
                val avatar = user?.optString("avatarUrl").orEmpty().takeIf { it.isNotBlank() }
                    ?.replaceFirst("http://", "https://")
                val replies = x.optJSONArray("beReplied")
                val reply = replies?.optJSONObject(0)
                    ?.optJSONObject("user")
                    ?.optString("nickname").orEmpty().trim()
                    .takeIf { it.isNotBlank() && it != nick }
                add(
                    QqStore.CommentItem(
                        id = "ne:" + x.optLong("commentId", 0L),
                        nick = nick,
                        avatarUrl = avatar,
                        content = content,
                        likeCount = x.optInt("likedCount", 0),
                        timeSec = x.optLong("time", 0L) / 1000L,
                        isHot = hot,
                        replyTo = reply,
                        platform = "网易云",
                    )
                )
            }
        }
    }

    private fun cleanComment(raw: String): String = raw
        .replace(Regex("""\s+"""), " ")
        .trim()

    /** 封面要再查一次 song/detail：搜索结果只有 picId，没有可直接用的 URL */
    suspend fun coverUrl(id: Long): String? {
        if (id <= 0L) return null
        val body = httpGet(
            "https://music.163.com/api/song/detail/?id=$id&ids=%5B$id%5D"
        ) ?: return null
        val songs = runCatching { JSONObject(body).optJSONArray("songs") }.getOrNull() ?: return null
        val pic = songs.optJSONObject(0)
            ?.optJSONObject("album")
            ?.optString("picUrl", "").orEmpty()
        if (pic.isBlank()) return null
        return pic.substringBefore("?") + "?param=600y600"
    }

    // ---------- 3.4.18：歌手 / 专辑 信息（网易云公开接口） ----------

    /** 网易云歌手信息。artistId 为平台歌手 id，name 为歌手名（兜底）。 */
    suspend fun artistInfo(artistId: String, name: String): ArtistInfo? {
        if (artistId.isBlank() || !Prefs.onlineEnabled) return null
        val body = httpGet("https://music.163.com/api/artist/$artistId") ?: return null
        return runCatching {
            val d = JSONObject(body).optJSONObject("artist") ?: return null
            ArtistInfo(
                source = SourceIds.NETEASE,
                artistId = artistId,
                name = d.optString("name").ifBlank { name },
                picUrl = d.optString("picUrl").ifBlank { null },
                description = d.optString("briefDesc").ifBlank { null },
                songCount = d.optInt("songCount", 0),
                albumCount = d.optInt("albumCount", 0),
            )
        }.getOrNull()
    }

    /** 网易云专辑信息。albumId 为平台专辑 id。 */
    suspend fun albumInfo(albumId: String, name: String, artist: String): AlbumInfo? {
        if (albumId.isBlank() || !Prefs.onlineEnabled) return null
        val body = httpGet("https://music.163.com/api/album/$albumId") ?: return null
        return runCatching {
            val d = JSONObject(body).optJSONObject("album") ?: return null
            AlbumInfo(
                source = SourceIds.NETEASE,
                albumId = albumId,
                name = d.optString("name").ifBlank { name },
                artist = d.optString("artistName").ifBlank { artist },
                picUrl = d.optString("picUrl").ifBlank { null },
                publishTime = d.optLong("publishTime", 0L),
                description = d.optString("description").ifBlank { null },
                songCount = d.optInt("size", 0),
            )
        }.getOrNull()
    }

    /** 网易云专辑歌曲列表，用于补全专辑缺失歌曲。 */
    suspend fun albumSongs(albumId: String, name: String, artist: String): List<AlbumSong> {
        if (albumId.isBlank() || !Prefs.onlineEnabled) return emptyList()
        // 专辑详情接口同时返回专辑信息 + 歌曲列表
        val body = httpGet("https://music.163.com/api/album/$albumId") ?: return emptyList()
        return runCatching {
            val arr = JSONObject(body).optJSONObject("album")?.optJSONArray("songs")
                ?: return@runCatching emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val s = arr.optJSONObject(i) ?: return@mapNotNull null
                AlbumSong(
                    songId = s.optLong("id"),
                    songmid = s.optString("id").ifBlank { "" },
                    title = s.optString("name").ifBlank { name },
                    artist = s.optJSONObject("ar")?.optString("name")?.ifBlank { null } ?: artist,
                    album = s.optJSONObject("al")?.optString("name")?.ifBlank { null } ?: name,
                    durationMs = s.optLong("dt", 0L),
                    picUrl = s.optJSONObject("al")?.optString("picUrl")?.ifBlank { null },
                )
            }
        }.getOrDefault(emptyList())
    }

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
                conn.inputStream.use { stream ->
                    String(stream.readBytes(), Charsets.UTF_8)
                }
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
    }
}
