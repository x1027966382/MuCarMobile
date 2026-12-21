package com.mucar.player.data.online

import com.mucar.player.data.Prefs
import com.mucar.player.data.Song
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

/**
 * 3.4.7 P0：酷我音乐来源（搜索 / 歌词 / 封面）。
 *
 * ## 实测端点（2026-12-04）
 * - 搜索 `search.kuwo.cn/r.s`（HTTPS）：匿名 GET，返回 SONGNAME / ARTIST /
 *   MUSICRID / DURATION / ALBUM / web_albumpic_short，无需 Cookie、无需 Secret。
 *   注意 `www.kuwo.cn/api/www/...` 那套新接口现在返回 `The request is illegal!`，
 *   必须走 r.s 老接口；GitHub MusicFree 的「元力 KW」源也是这么做的。
 * - 歌词 `m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=<rid>`：匿名返回
 *   `data.lrclist[]`（lineLyric + 秒级 time），转成标准 LRC。
 *   实测约 1/4 概率返回 `status=301 / data=null`，因此这里做 3 次重试。
 *   另外不要带 `httpStatus=1`，带上反而更容易 301。
 * - 封面：把 `web_albumpic_short` 的 `120/` 换成 `500/` 拼到
 *   `https://img4.kuwo.cn/star/albumcover/` 后面，实测 200。
 *
 * 评论端点（comment.kuwo.cn / wapi.kuwo.cn）实测 403/404 且新接口要 Secret，
 * 本版不接，由 QQ音乐 + 网易云 + 酷狗三家提供评论。
 *
 * 只取元数据，不取播放地址、不登录、不高频抓取。
 */
object KuwoStore : OnlineSource {

    override val id: String = SourceIds.KUWO
    override val label: String = "酷我音乐"
    override val priority: Int = 3

    private const val REFERER = "https://m.kuwo.cn/"
    private const val MATCH_MIN_SCORE = 100
    private const val LRC_RETRY = 3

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
            val url = "https://search.kuwo.cn/r.s" +
                "?client=kt&all=${OnlineStore.enc(term)}&pn=0&rn=12" +
                "&uid=0&ver=MUSIC_9.1.1.2_BCS2&vipver=1&ft=music&cluster=0" +
                "&strategy=2012&encoding=utf8&rformat=json&vermerge=1&mobi=1"
            val body = SourceHttp.get(url, REFERER)
            if (body == null) {
                networkFailures++
                continue
            }
            val arr = runCatching { JSONObject(body).optJSONArray("abslist") }.getOrNull()
            if (arr == null || arr.length() == 0) continue
            val (hit, score) = scoreCandidates(arr, wantT, wantA, song.durationMs)
            if (score > bestScore) {
                bestScore = score
                best = hit
            }
            if (best != null && bestScore >= 150) break
        }
        if (networkFailures == terms && terms > 0) {
            return SourceOutcome(note = "酷我音乐网络不可达或超时", failed = true)
        }
        val o = best
        if (o == null || bestScore < MATCH_MIN_SCORE) {
            val note = if (bestScore == Int.MIN_VALUE) "酷我音乐没有可用候选" else
                "酷我音乐候选相似度不足(最高 $bestScore 分)"
            com.mucar.player.data.AppLog.w("酷我搜索", "未命中 $note 词=\"$rawTitle|$rawArtist\"")
            return SourceOutcome(note = note)
        }
        val rid = o.optString("MUSICRID").removePrefix("MUSIC_")
        if (rid.isBlank()) return SourceOutcome(note = "酷我音乐曲目 id 缺失")
        val hit = SourceHit(
            source = id,
            label = label,
            id = rid,
            title = o.optString("SONGNAME"),
            artist = o.optString("ARTIST"),
            album = o.optString("ALBUM").takeIf { it.isNotBlank() },
            durationMs = (o.optString("DURATION").toLongOrNull() ?: 0L) * 1000L,
            publishTime = 0L,
            coverUrl = coverFromPic(o.optString("web_albumpic_short")),
            extra = o.optString("web_albumpic_short"),
            score = bestScore,
        )
        com.mucar.player.data.AppLog.i(
            "酷我搜索",
            "命中 ${hit.title} / ${hit.artist} (rid=$rid, 分=${hit.score}) 词=\"$rawTitle|$rawArtist\"",
        )
        return SourceOutcome(hit, "", hit.score)
    }

    // ---------- 3.4.19：网络关键词搜索 ----------

    override suspend fun keywordSearch(keyword: String, page: Int, limit: Int): List<SourceHit> {
        if (keyword.isBlank() || !Prefs.onlineEnabled) return emptyList()
        val pn = (page - 1) * limit
        val url = "https://search.kuwo.cn/r.s" +
            "?client=kt&all=${OnlineStore.enc(keyword)}&pn=$pn&rn=$limit" +
            "&uid=0&ver=MUSIC_9.1.1.2_BCS2&vipver=1&ft=music&cluster=0" +
            "&strategy=2012&encoding=utf8&rformat=json&vermerge=1&mobi=1"
        val body = SourceHttp.get(url, REFERER) ?: return emptyList()
        return runCatching {
            val arr = JSONObject(body).optJSONArray("abslist") ?: return emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val rid = o.optString("MUSICRID").removePrefix("MUSIC_")
                if (rid.isBlank()) return@mapNotNull null
                SourceHit(
                    source = id,
                    label = label,
                    id = rid,
                    title = OnlineStore.htmlDecode(o.optString("SONGNAME")).orEmpty(),
                    artist = OnlineStore.htmlDecode(o.optString("ARTIST")).orEmpty(),
                    album = OnlineStore.htmlDecode(o.optString("ALBUM").takeIf { it.isNotBlank() }),
                    durationMs = (o.optString("DURATION").toLongOrNull() ?: 0L) * 1000L,
                    coverUrl = coverFromPic(o.optString("web_albumpic_short")),
                    extra = o.optString("web_albumpic_short"),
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
            val t = OnlineStore.normalize(o.optString("SONGNAME"))
            val ts = OnlineStore.scoreTitleMatch(wantT, t)
            if (ts == 0) continue
            var score = ts
            val names = OnlineStore.normalize(o.optString("ARTIST"))
            if (wantA.isNotEmpty()) {
                if (names.isEmpty()) continue
                if (names != wantA && !names.contains(wantA) && !wantA.contains(names)) continue
                score += 60
            }
            val d = (o.optString("DURATION").toLongOrNull() ?: 0L) * 1000L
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

    private fun coverFromPic(raw: String): String? {
        if (raw.isBlank()) return null
        val path = raw.replaceFirst("120/", "500/")
        return "https://img4.kuwo.cn/star/albumcover/$path"
    }

    override suspend fun lyric(hit: SourceHit): String? {
        val url = "https://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=${hit.id}"
        repeat(LRC_RETRY) { attempt ->
            val body = SourceHttp.get(url, REFERER)
            if (body != null) {
                val arr = runCatching {
                    JSONObject(body).optJSONObject("data")?.optJSONArray("lrclist")
                }.getOrNull()
                if (arr != null && arr.length() > 0) {
                    val lrc = toLrc(arr)
                    if (lrc.isNotBlank()) return lrc
                }
            }
            com.mucar.player.data.AppLog.d(
                "酷我歌词",
                "第 ${attempt + 1}/$LRC_RETRY 次未取到歌词 rid=${hit.id}",
            )
        }
        return null
    }

    /** lrclist 的 time 是「秒.小数」，转成 [mm:ss.xx] 标准 LRC */
    private fun toLrc(arr: JSONArray): String = buildString {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val text = o.optString("lineLyric").trim()
            if (text.isEmpty()) continue
            val sec = o.optString("time").toDoubleOrNull() ?: 0.0
            val ms = (sec * 1000.0).toLong().coerceAtLeast(0L)
            val m = ms / 60_000L
            val s = (ms % 60_000L) / 1000L
            val cs = (ms % 1000L) / 10L
            append(
                java.lang.String.format(
                    Locale.US, "[%02d:%02d.%02d]%s", m, s, cs, text,
                )
            )
            append('\n')
        }
    }.trim()

    override suspend fun cover(hit: SourceHit): String? = hit.coverUrl?.takeIf { it.isNotBlank() }

    // 3.4.8：酷我评论端点实测 403/404，没有可用匿名接口。显式声明不支持，
    // CommentStore 会跳过，避免每首歌都白发一次请求并刷「评论接口失败」日志。
    override val supportsComments: Boolean = false

    override suspend fun comments(hit: SourceHit, page: Int, pageSize: Int): QqStore.CommentPage? = null
}
