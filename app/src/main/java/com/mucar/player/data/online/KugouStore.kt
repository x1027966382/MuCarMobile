package com.mucar.player.data.online

import com.mucar.player.data.Prefs
import com.mucar.player.data.Song
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.math.abs

/**
 * 3.4.7 P0：酷狗音乐来源（搜索 / 歌词 / 封面 / 评论）。
 *
 * ## 实测端点（2026-12-04）
 * - 搜索 `songsearch.kugou.com/song_search_v2`：匿名 GET，返回 FileHash / MixSongID /
 *   AlbumName / Duration / Image（封面模板），无需签名。
 * - 歌词两步：`lyrics.kugou.com/v1/search` 拿候选 id + accesskey，
 *   再 `lyrics.kugou.com/download?fmt=lrc` 拿 base64 LRC。两步都要 Android 签名。
 *   注意是 `/download` 不是 `/v1/download`，后者实测返回空。
 * - 评论 `gateway.kugou.com/mcomment/v1/cmtlist`：GET + Android 签名，免登录。
 * - 封面直接把搜索结果的 `Image` 模板 `{size}` 换成 480、http 换成 https。
 *
 * ## 签名（GitHub MakcRe/KuGouMusicApi util/helper.js）
 * `signature = MD5(SALT + 按 key 排序拼接的 "k=v" 串 + SALT)`，SALT = OIlwieks28dk2k092lksi2UIkp。
 * 签名用参数原始值，URL 里再 percent-encode。默认参数 dfid / mid / uuid / appid /
 * clientver / clienttime 必须参与签名，且要带同名请求头。
 *
 * 只取元数据，不取播放地址、不登录、不高频抓取。
 */
object KugouStore : OnlineSource {

    override val id: String = SourceIds.KUGOU
    override val label: String = "酷狗音乐"
    override val priority: Int = 2

    private const val SALT = "OIlwieks28dk2k092lksi2UIkp"
    private const val APPID = "1005"
    private const val CLIENTVER = "20489"
    private const val COMMENT_CODE = "fc4be23b4e972707f36b8a828a93ba8a"
    private const val MATCH_MIN_SCORE = 100
    private const val REFERER = "https://www.kugou.com/"

    /** 进程内稳定的设备 mid：MD5(uuid) 的 16 进制当大整数转十进制（与官方项目一致） */
    private val mid: String by lazy {
        val hex = md5(UUID.randomUUID().toString())
        BigInteger(hex, 16).toString()
    }

    private fun md5(s: String): String {
        val d = MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun sign(params: Map<String, String>): String {
        val ps = params.keys.sorted().joinToString("") { "$it=${params[it]}" }
        return md5(SALT + ps + SALT)
    }

    private fun defaultParams(): MutableMap<String, String> = mutableMapOf(
        "dfid" to "-",
        "mid" to mid,
        "uuid" to "-",
        "appid" to APPID,
        "clientver" to CLIENTVER,
        "clienttime" to (System.currentTimeMillis() / 1000L).toString(),
    )

    private fun headers(params: Map<String, String>): Map<String, String> = mapOf(
        "User-Agent" to SourceHttp.UA_ANDROID,
        "dfid" to "-",
        "mid" to mid,
        "clienttime" to (params["clienttime"] ?: (System.currentTimeMillis() / 1000L).toString()),
        "kg-rc" to "1",
        "kg-thash" to "5d816a0",
    )

    private fun signedUrl(base: String, params: Map<String, String>): String {
        val all = LinkedHashMap(params)
        all["signature"] = sign(all)
        return base + "?" + all.entries.joinToString("&") { (k, v) ->
            "$k=${OnlineStore.enc(v)}"
        }
    }

    private suspend fun signedGet(base: String, params: Map<String, String>): String? =
        SourceHttp.get(signedUrl(base, params), REFERER, headers(params))

    // ---------------- 搜索 ----------------

    override suspend fun search(
        song: Song,
        queryTitle: String?,
        queryArtist: String?,
    ): SourceOutcome {
        val rawArtist = queryArtist?.takeIf { it.isNotBlank() } ?: song.artist
        val rawTitle = queryTitle?.takeIf { it.isNotBlank() } ?: song.title
        val title = OnlineStore.cleanTitle(rawTitle, rawArtist)
        if (title.isBlank()) return SourceOutcome(note = "歌名为空")
        val artist = OnlineStore.cleanArtist(rawArtist)
        val wantT = OnlineStore.normalize(title)
        val wantA = OnlineStore.normalize(artist)

        var best: JSONObject? = null
        var bestScore = Int.MIN_VALUE
        var networkFailures = 0
        var terms = 0
        for (term in OnlineStore.searchTerms(rawTitle, rawArtist)) {
            terms++
            val url = "https://songsearch.kugou.com/song_search_v2" +
                "?keyword=${OnlineStore.enc(term)}&page=1&pagesize=12" +
                "&userid=0&clientver=&platform=WebFilter&filter=2&iscorrection=1&privilege_filter=0"
            val body = SourceHttp.get(url, REFERER)
            if (body == null) {
                networkFailures++
                continue
            }
            val arr = runCatching {
                JSONObject(body).optJSONObject("data")?.optJSONArray("lists")
            }.getOrNull()
            if (arr == null || arr.length() == 0) continue
            val (hit, score) = scoreCandidates(arr, wantT, wantA, song.durationMs)
            if (score > bestScore) {
                bestScore = score
                best = hit
            }
            if (best != null && bestScore >= 150) break
        }
        if (networkFailures == terms && terms > 0) {
            return SourceOutcome(note = "酷狗音乐网络不可达或超时", failed = true)
        }
        val o = best
        if (o == null || bestScore < MATCH_MIN_SCORE) {
            val note = if (bestScore == Int.MIN_VALUE) "酷狗音乐没有可用候选" else
                "酷狗音乐候选相似度不足(最高 $bestScore 分)"
            com.mucar.player.data.AppLog.w("酷狗搜索", "未命中 $note 词=\"$rawTitle|$rawArtist\"")
            return SourceOutcome(note = note)
        }
        val hit = SourceHit(
            source = id,
            label = label,
            id = o.optString("MixSongID").ifBlank { o.optString("SongID") },
            title = o.optString("SongName"),
            artist = o.optString("SingerName"),
            album = o.optString("AlbumName").takeIf { it.isNotBlank() },
            durationMs = o.optLong("Duration", 0L) * 1000L,
            publishTime = parsePublishTime(o.optString("PublishTime")),
            coverUrl = coverFromTemplate(o.optString("Image")),
            extra = o.optString("FileHash"),
            score = bestScore,
        )
        if (hit.id.isBlank()) return SourceOutcome(note = "酷狗音乐曲目 id 缺失")
        com.mucar.player.data.AppLog.i(
            "酷狗搜索",
            "命中 ${hit.title} / ${hit.artist} (mixSongId=${hit.id}, 分=${hit.score}) 词=\"$rawTitle|$rawArtist\"",
        )
        return SourceOutcome(hit, "", hit.score)
    }

    // ---------- 3.4.19：网络关键词搜索 ----------

    override suspend fun keywordSearch(keyword: String, page: Int, limit: Int): List<SourceHit> {
        if (keyword.isBlank() || !Prefs.onlineEnabled) return emptyList()
        val url = "https://songsearch.kugou.com/song_search_v2" +
            "?keyword=${OnlineStore.enc(keyword)}&page=$page&pagesize=$limit" +
            "&userid=0&clientver=&platform=WebFilter&filter=2&iscorrection=1&privilege_filter=0"
        val body = SourceHttp.get(url, REFERER) ?: return emptyList()
        return runCatching {
            val arr = JSONObject(body).optJSONObject("data")?.optJSONArray("lists")
                ?: return emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                SourceHit(
                    source = id,
                    label = label,
                    id = o.optString("MixSongID").ifBlank { o.optString("SongID") },
                    title = OnlineStore.htmlDecode(o.optString("SongName")).orEmpty(),
                    artist = OnlineStore.htmlDecode(o.optString("SingerName")).orEmpty(),
                    album = OnlineStore.htmlDecode(o.optString("AlbumName").takeIf { it.isNotBlank() }),
                    durationMs = o.optLong("Duration", 0L) * 1000L,
                    publishTime = parsePublishTime(o.optString("PublishTime")),
                    coverUrl = coverFromTemplate(o.optString("Image")),
                    extra = o.optString("FileHash"),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun scoreCandidates(
        arr: JSONArray,
        wantT: String,
        wantA: String,
        durationMs: Long,
    ): Pair<JSONObject?, Int> {
        var best: JSONObject? = null
        var bestScore = Int.MIN_VALUE
        for (i in 0 until minOf(arr.length(), 12)) {
            val o = arr.optJSONObject(i) ?: continue
            val t = OnlineStore.normalize(o.optString("SongName"))
            val ts = OnlineStore.scoreTitleMatch(wantT, t)
            if (ts == 0) continue
            var score = ts
            val names = OnlineStore.normalize(o.optString("SingerName"))
            if (wantA.isNotEmpty()) {
                if (names.isEmpty()) continue
                if (names != wantA && !names.contains(wantA) && !wantA.contains(names)) continue
                score += 60
            }
            val d = o.optLong("Duration", 0L) * 1000L
            val diff = if (durationMs > 0 && d > 0) abs(d - durationMs) else -1L
            if (diff >= 0L) {
                score += when {
                    diff <= 2_000L -> 50
                    diff <= 5_000L -> 30
                    diff <= 12_000L -> 12
                    else -> -20
                }
            }
            if (score > bestScore) {
                bestScore = score
                best = o
            }
        }
        return best to bestScore
    }

    private fun coverFromTemplate(raw: String): String? {
        if (raw.isBlank() || !raw.contains("imge.kugou.com")) return null
        return raw.replace("{size}", "480")
            .replaceFirst("http://", "https://")
            .takeIf { it.startsWith("https://") }
    }

    private fun parsePublishTime(raw: String): Long {
        if (raw.isBlank()) return 0L
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("Asia/Shanghai")
            }.parse(raw)?.time ?: 0L
        }.getOrDefault(0L)
    }

    // ---------------- 歌词 ----------------

    override suspend fun lyric(hit: SourceHit): String? {
        val hash = hit.extra
        if (hash.isBlank()) return null
        val searchParams = mutableMapOf(
            "album_audio_id" to "0",
            "appid" to APPID,
            "clientver" to CLIENTVER,
            "duration" to (hit.durationMs / 1000L).toString(),
            "hash" to hash,
            "keyword" to hit.title,
            "lrctxt" to "1",
            "man" to "no",
        )
        val searchBody = signedGet("https://lyrics.kugou.com/v1/search", searchParams)
            ?: return null
        val candidates = runCatching { JSONObject(searchBody).optJSONArray("candidates") }
            .getOrNull() ?: return null
        var picked: JSONObject? = null
        var bestKey = Long.MAX_VALUE
        for (i in 0 until candidates.length()) {
            val c = candidates.optJSONObject(i) ?: continue
            if (c.optString("accesskey").isBlank() || c.optString("id").isBlank()) continue
            val diff = abs(c.optLong("duration", 0L) - hit.durationMs)
            // 3.4.7：UGC / AI 生成歌词排在官方候选之后，仍以时长接近度为准
            val penalty = if (c.optString("product_from").equals("ugc", ignoreCase = true)) {
                1_000_000L
            } else {
                0L
            }
            val key = diff + penalty
            if (key < bestKey) {
                bestKey = key
                picked = c
            }
        }
        val c = picked ?: return null
        val dl = defaultParams().apply {
            put("ver", "1")
            put("client", "android")
            put("id", c.optString("id"))
            put("accesskey", c.optString("accesskey"))
            put("fmt", "lrc")
            put("charset", "utf8")
        }
        val body = signedGet("https://lyrics.kugou.com/download", dl) ?: return null
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return null
        // contenttype=0 是加密 KRC，本版只取明文 LRC
        if (o.optInt("contenttype", 0) == 0) return null
        val b64 = o.optString("content")
        if (b64.isBlank()) return null
        val lrc = runCatching {
            String(java.util.Base64.getDecoder().decode(b64), Charsets.UTF_8)
        }.getOrNull()?.removePrefix("\uFEFF")?.trim() ?: return null
        return lrc.takeIf { it.isNotBlank() }
    }

    // ---------------- 封面 ----------------

    override suspend fun cover(hit: SourceHit): String? = hit.coverUrl?.takeIf { it.isNotBlank() }

    // ---------------- 评论 ----------------

    override suspend fun comments(hit: SourceHit, page: Int, pageSize: Int): QqStore.CommentPage? {
        val params = defaultParams().apply {
            put("ver", "6")
            put("mixsongid", hit.id)
            put("need_show_image", "1")
            put("p", (page + 1).toString())
            put("pagesize", pageSize.toString())
            put("show_classify", "1")
            put("show_hotword_list", "1")
            put("extdata", "0")
            put("code", COMMENT_CODE)
        }
        val body = signedGet("https://gateway.kugou.com/mcomment/v1/cmtlist", params)
            ?: return null
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return null
        if (o.optInt("status", 0) != 1 || o.optInt("err_code", -1) != 0) return null
        val arr = o.optJSONArray("list") ?: return null
        val items = buildList {
            for (i in 0 until arr.length()) {
                val x = arr.optJSONObject(i) ?: continue
                val content = x.optString("content").replace(Regex("""\s+"""), " ").trim()
                if (content.isBlank()) continue
                add(
                    QqStore.CommentItem(
                        id = "kg:" + x.optLong("id", 0L),
                        nick = x.optString("user_name").trim().ifBlank { "酷狗用户" },
                        avatarUrl = x.optString("user_pic").takeIf { it.isNotBlank() }
                            ?.replaceFirst("http://", "https://"),
                        content = content,
                        likeCount = x.optInt("like", 0),
                        timeSec = parseCommentTime(x.optString("addtime")),
                        isHot = false,
                        replyTo = null,
                        platform = label,
                    )
                )
            }
        }
        if (items.isEmpty()) return null
        val total = o.optInt("count", items.size)
        // p=1 默认是按热度排的；第一页取点赞最高的若干条当「精彩评论」
        val hot = if (page == 0) items.sortedByDescending { it.likeCount }.take(15)
            .map { it.copy(isHot = true) } else emptyList()
        com.mucar.player.data.AppLog.i(
            "酷狗评论",
            "mixSongId=${hit.id} page=$page 条数=${items.size} 总数=$total",
        )
        return QqStore.CommentPage(
            hot = hot,
            latest = items,
            total = total,
            page = page,
            hasMore = (page.toLong() + 1L) * pageSize < total,
        )
    }

    private fun parseCommentTime(raw: String): Long {
        if (raw.isBlank()) return 0L
        return runCatching {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("Asia/Shanghai")
            }.parse(raw)?.let { it.time / 1000L } ?: 0L
        }.getOrDefault(0L)
    }
}
