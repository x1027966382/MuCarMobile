package com.mucar.player.data.online

import android.content.Context
import android.graphics.Bitmap
import com.mucar.player.data.LrcLine
import com.mucar.player.data.LrcParser
import com.mucar.player.data.Prefs
import com.mucar.player.data.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * 在线补全：歌词 + 封面 + 歌曲详情。
 *
 * ## 数据源：四个国内平台（3.4.7 可插拔）
 *
 * | 源 | 提供 | 说明 |
 * | --- | --- | --- |
 * | QQ音乐 | 同步歌词 LRC + 专辑封面 + 评论 | 公开接口，曲库最全 |
 * | 网易云音乐 | 原文 LRC / 600×600 封面 + 评论 | 公开接口，匿名可取 |
 * | 酷狗音乐 | LRC 歌词 + 480 封面 + 评论（Android 签名，免登录） | 补 DJ / Remix / 老歌 |
 * | 酷我音乐 | LRC 歌词 + 500 封面（匿名 r.s + H5） | 老接口，补外语 / 冷门 |
 *
 * 通过 [OnlineSource] / [SourceRegistry] 统一契约，新增平台只需实现接口并注册。
 * 3.4.7 起四个来源**并发**搜索、单平台短超时、网络故障按平台熔断冷却 10 分钟，
 * 避免某个源超时把整条补全链路拖到 5-12 秒（3.4.6 日志里的真实问题）。
 *
 * ## 链路
 *
 * - 歌词：QQ音乐 → 网易云 → 酷狗音乐 → 酷我音乐
 * - 封面/专辑/年份/时长：网易云 → QQ音乐 → 酷狗音乐 → 酷我音乐
 * - 评论：见 CommentStore（QQ + 网易云 + 酷狗）
 *
 * ## 关键坑（GitHub 调研 + 实测）
 *
 * 1. QQ 音乐搜索**不能带 `new_json=1`**，否则上游返回空列表
 *    （[Rain120/qq-music-api](https://github.com/Rain120/qq-music-api) 2026-08-14 的修复提交）。
 * 2. QQ 音乐歌词 `lyric` 字段是 **Base64 编码的标准 LRC**；无歌词时 `retcode: 1101`。
 * 3. QQ 音乐封面 `_600.jpg` 实测返回 120×120 PNG，尺寸固定，够用。
 *
 * ## 缓存
 *
 * 结果按歌曲 id 存 SharedPreferences；封面存 filesDir/online_cover/<id>.jpg。
 * 查不到时写负缓存，6 小时内不自动重试（手动「重新匹配」可忽略）。
 */
object OnlineStore {

    data class Result(
        val lyricsLrc: String? = null,
        val synced: Boolean = false,
        val instrumental: Boolean = false,
        val coverUrl: String? = null,
        val album: String? = null,
        val year: String? = null,
        val genre: String? = null,
        val durationMs: Long = 0L,
        val lyricSource: String? = null,
        val metaSource: String? = null,
        /** 命中的国内源（163 / QQ），诊断用 */
        val storefront: String? = null,
        /** 命中的 QQ音乐 songid（评论接口用），0 = 未命中 */
        val hitQqId: Long = 0L,
        /** 命中的网易云歌曲 id，0 = 未命中 */
        val hitNeId: Long = 0L,
        /** 3.4.7 所有来源命中的曲目 id（qq/ne/kg/kw），评论页按来源取用 */
        val hitIds: Map<String, String> = emptyMap(),
        /** 3.4.11 网络命中的标准歌名/歌手（与本地标签可能不同），详情页展示用 */
        val hitTitle: String? = null,
        val hitArtist: String? = null,
        /** 3.4.18：命中的平台歌手 id（QQ singermid / 网易 artistId），用于查歌手信息 */
        val hitArtistId: String? = null,
        /** 3.4.18：命中的平台专辑 id（QQ albummid / 网易 albumId），用于查专辑信息 */
        val hitAlbumId: String? = null,
        val checkedAt: Long = 0L,
        val fromNetwork: Boolean = false,
        val note: String = "",
        /** 旧缓存年份无效时强制重查详情，不丢弃已有歌词/封面。 */
        val invalidYear: Boolean = false,
        /** 3.4.12：已尝试过元数据抓取。避免「有封面但无年份」的歌每次切过来都重搜。 */
        val metaChecked: Boolean = false,
        /** 上次真正为歌词联网的时间（负缓存按项计时，见 FillNeeds） */
        val lyricsCheckedAt: Long = 0L,
        /** 上次真正为封面/详情联网的时间（负缓存按项计时，见 FillNeeds） */
        val metaCheckedAt: Long = 0L,
        /** 已为译文联网查过（旧缓存无译文时只补查一次） */
        val translationCheckedAt: Long = 0L,
    ) {
        val hasLyrics: Boolean get() = !lyricsLrc.isNullOrBlank()
        val hasMeta: Boolean get() = coverUrl != null || album != null || year != null || genre != null
        val hasAny: Boolean get() = hasLyrics || hasMeta
        /**
         * 3.4.14：旧版 QQ 封面端点 `img.y.qq.com/music/p/album/...` 已失效、
         * 恒定返回 120x120 占位图。缓存里若是这个域名，必须强制重搜封面换新的
         * `y.gtimg.cn/music/photo_new/...` 端点，否则换了实现也不生效。
         */
        val hasStaleCoverUrl: Boolean
            get() = coverUrl?.contains("img.y.qq.com/music/p/album/") == true
    }

    private const val PREFS = "mucar_online_verified_v2"
    const val COVER_DIR_NAME = "online_cover_verified_v2"
    private const val COVER_DIR = COVER_DIR_NAME

    private const val UA = "MuCar/3.4.17 (local music player; android)"
    private const val CONNECT_TIMEOUT = 6_000
    private const val READ_TIMEOUT = 8_000
    // 负缓存时长见 FillNeeds.NEGATIVE_TTL_MS（按歌词/封面分别计时）
    private const val INFLIGHT_WAIT_MS = 25_000L
    private const val CANCELLED_NOTE = "__cancelled__"
    /** 竞速合格线：歌名(≤100)+歌手(60)+时长(≤50) 打分体系下 150≈三者基本吻合 */
    private const val QUALIFIED_SCORE = 150
    /** 首个合格命中后等其余源收尾的宽限，超时取消慢源 */
    private const val RACE_GRACE_MS = 350L
    /** LrcAPI 阶段总预算：NAS 正常应百毫秒级，超了就回退四源，不串行干等 */
    private const val LRCAPI_BUDGET_MS = 3_000L
    /** 四源搜索阶段上限（无合格命中也不等满单源 4.5s 超时） */
    private const val SEARCH_BUDGET_MS = 3_500L
    /** 四源搜索+取歌词/封面总预算，超了用已拿到的部分结果收尾 */
    private const val TOTAL_BUDGET_MS = 6_000L

    private val inFlight = ConcurrentHashMap<Long, CompletableDeferred<Result>>()

    // ---------------- 对外 ----------------

    suspend fun lookup(
        context: Context,
        song: Song,
        wantLyrics: Boolean = true,
        wantCover: Boolean = true,
        wantMeta: Boolean = true,
        force: Boolean = false,
        queryTitle: String? = null,
        queryArtist: String? = null,
    ): Result = withContext(Dispatchers.IO) {
        if (!Prefs.onlineEnabled) return@withContext Result(note = "在线补全已关闭")

        val probe = if (queryTitle.isNullOrBlank() && queryArtist.isNullOrBlank()) song
        else song.copy(
            title = queryTitle?.takeIf { it.isNotBlank() } ?: song.title,
            artist = queryArtist?.takeIf { it.isNotBlank() } ?: song.artist,
        )

        val now = System.currentTimeMillis()
        if (!force) {
            val old = cached(context, song.id)
            // 按缺口判定（FillNeeds）：已满足/负缓存期内的项不联网。
            // 命中 id 不再单独构成缺口——评论页打开时自会解析，
            // 否则本地齐全但平台没命中的歌每次切过来都四源重搜。
            val needs = FillNeeds.decide(
                autoLyrics = wantLyrics,
                autoCover = wantCover,
                wantMeta = wantMeta,
                hasLocalLyrics = false,
                hasLocalCover = false,
                cached = old?.toFillCached(),
                now = now,
            )
            val needTranslation = wantLyrics && Prefs.showLyricTranslation &&
                !old?.lyricsLrc.isNullOrBlank() && "[lang:" !in old?.lyricsLrc.orEmpty() &&
                (old?.translationCheckedAt ?: 0L) == 0L
            if (old != null && !needs.any && !needTranslation) {
                return@withContext old
            }
            if (old == null && !needs.any) {
                return@withContext Result(note = "无需补全")
            }
        }

        val mine = CompletableDeferred<Result>()
        val existing = if (force) {
            inFlight.put(song.id, mine)
        } else {
            inFlight.putIfAbsent(song.id, mine)
        }
        if (existing != null && !force) {
            // 重复搜索合并：同歌已有查询在跑就等它，不再发第二轮四源搜索。
            val waited = withTimeoutOrNull(INFLIGHT_WAIT_MS) { existing.await() }
            if (waited != null && waited.note != CANCELLED_NOTE) return@withContext waited
            if (waited == null) {
                return@withContext cached(context, song.id)
                    ?: Result(note = "在线查询超时，稍后再试")
            }
            // 先行查询被切歌取消：等它收尾后自己接力查一次，
            // 不能把「已取消」当结果返回（会误判为查不到并写负缓存观感）。
            return@withContext lookup(context, song, wantLyrics, wantCover, wantMeta, force, queryTitle, queryArtist)
        }
        if (existing != null && force && !existing.isCompleted) {
            existing.complete(Result(note = "已被手动重新匹配取代"))
        }

        try {
            val r = runCatching {
                query(context, probe, wantLyrics, wantCover, wantMeta, force, now)
            }.getOrElse { t ->
                if (t is CancellationException) throw t
                Result(checkedAt = now, fromNetwork = true, note = "查询异常：" + (t.message ?: t.javaClass.simpleName))
            }
            save(context, song.id, r)
            com.mucar.player.data.AppLog.i(
                "在线补全",
                "歌词=${if (r.hasLyrics) "有" else "无"} 封面=${if (r.coverUrl != null) "有" else "无"} " +
                    "源=${r.storefront ?: "-"} ids=${r.hitIds.entries.joinToString(",") { "${it.key}:${it.value}" }} 网络=${r.fromNetwork} ${r.note}",
            )
            mine.complete(r)
            return@withContext r
        } catch (t: Throwable) {
            // 切歌取消：用哨兵结果唤醒合并等待者让其接力，
            // completeExceptionally(CancellationException) 会毒化等待者与紧随的新查询。
            if (t is CancellationException) mine.complete(Result(note = CANCELLED_NOTE))
            else mine.completeExceptionally(t)
            throw t
        } finally {
            inFlight.remove(song.id, mine)
        }
    }

    private suspend fun query(
        context: Context,
        song: Song,
        wantLyrics: Boolean,
        wantCover: Boolean,
        wantMeta: Boolean,
        force: Boolean,
        now: Long,
    ): Result {
        val prev = cached(context, song.id)
        var lyricsLrc: String? = prev?.lyricsLrc
        var synced = prev?.synced ?: false
        var instrumental = prev?.instrumental ?: false
        var lyricSource = prev?.lyricSource
        var lyricNote = ""

        var coverUrl: String? = prev?.coverUrl
        var album: String? = prev?.album
        var year: String? = prev?.year
        var invalidYear = prev?.invalidYear == true
        var genre: String? = prev?.genre
        var durationMs: Long = prev?.durationMs ?: 0L
        var metaSource = prev?.metaSource
        var storefront = prev?.storefront
        var metaNote = ""
        var hitTitle: String? = prev?.hitTitle
        var hitArtist: String? = prev?.hitArtist
        var hitArtistId: String? = prev?.hitArtistId
        var hitAlbumId: String? = prev?.hitAlbumId

        val prevChecked = prev?.metaChecked == true || (prev?.checkedAt ?: 0L) > 0L
        val needs = FillNeeds.decide(
            autoLyrics = wantLyrics,
            autoCover = wantCover,
            wantMeta = wantMeta,
            hasLocalLyrics = false,
            hasLocalCover = false,
            cached = prev?.toFillCached(),
            now = now,
        )
        // 旧缓存歌词无译文且没查过译文：补查一次（查过无译文不再重复联网）
        val needTranslation = wantLyrics && Prefs.showLyricTranslation &&
            !lyricsLrc.isNullOrBlank() && "[lang:" !in lyricsLrc.orEmpty() &&
            (prev?.translationCheckedAt ?: 0L) == 0L
        val needLyrics = force && wantLyrics || needs.lyrics || needTranslation
        val needCover = force && wantCover || needs.cover
        // 详情只搭便车（FillNeeds.meta）或手动 force 时才单独查；
        // 自动补全不为年份/专辑单独跑四源。
        val needMeta = needCover || (force && wantMeta)

        val ids = LinkedHashMap(prev?.hitIds ?: emptyMap())
        // 命中 id 只在手动 force（重新匹配/批量补全）时顺带解析；
        // 自动补全不为 id 单独联网，评论页打开时自会解析（CommentStore）。
        val needIds = force && ids.isEmpty()

        // LrcAPI 优先：用户 NAS 自建服务（快、能读本地目录歌词），命中的项
        // 不再跑四源；只剩真实缺口（歌词/封面）时才四源补那一项。
        // 歌词与封面并发取、整段限时：NAS 不通时不串行干等两个超时。
        var lrcApiCoverDone = false
        val coverMissing = coverUrl == null || prev?.hasStaleCoverUrl == true
        if ((needLyrics || needCover) && LrcApi.enabled) {
            val wantLrcApiLyrics = needLyrics && lyricsLrc.isNullOrBlank()
            val wantLrcApiCover = needCover && coverMissing
            if (wantLrcApiLyrics || wantLrcApiCover) {
                val (text, gotCover) = withTimeoutOrNull(LRCAPI_BUDGET_MS) {
                    coroutineScope {
                        val lyricJob = async {
                            if (wantLrcApiLyrics) LrcApi.fetchLyrics(song) else null
                        }
                        val coverJob = async {
                            if (wantLrcApiCover) LrcApi.fetchCover(song) else null
                        }
                        lyricJob.await() to coverJob.await()
                    }
                } ?: (null to null)
                val lines = text?.let { LrcParser.parse(it).orEmpty() }.orEmpty()
                // 残句防线：少于 5 行不算命中，lyricsLrc 保持空，下面 stillNeedLyrics 回退四源
                if (!text.isNullOrBlank() && lines.size >= 5) {
                    lyricsLrc = text
                    synced = lines.any { it.timeMs > 0 }
                    instrumental = false
                    lyricSource = "LrcAPI"
                    lyricNote = "歌词 ${lines.size} 行(${if (synced) "带时间轴" else "纯文本"} · LrcAPI)"
                }
                if (gotCover != null) {
                    val (bytes, url) = gotCover
                    val dimensions = runCatching {
                        com.mucar.player.data.BitmapDecode.dimensions(bytes)
                    }.getOrNull()
                    if (!isPlaceholder(dimensions)) {
                        val f = coverFile(context, song.id)
                        val written = runCatching {
                            f.parentFile?.mkdirs(); f.writeBytes(bytes); true
                        }.getOrDefault(false)
                        if (written) {
                            coverUrl = url
                            metaSource = "LrcAPI"
                            storefront = "LrcAPI"
                            metaNote = "封面已找到(LrcAPI)"
                            lrcApiCoverDone = true
                        }
                    }
                }
            }
        }
        // force 重新匹配时仍可四源升级歌词质量，但已是逐字(质量3)就不再跑
        val stillNeedLyrics = needLyrics &&
            (lyricsLrc.isNullOrBlank() || needTranslation ||
                (force && lyricQuality(lyricsLrc.orEmpty()) < 3))
        val stillNeedMeta = !lrcApiCoverDone &&
            ((needCover && (coverUrl == null || prev?.hasStaleCoverUrl == true)) ||
                (force && wantMeta && (year == null || genre == null)))

        if (stillNeedLyrics || stillNeedMeta || needIds) {
            val started = android.os.SystemClock.elapsedRealtime()
            // 1.4.4 竞速：四源并发搜索；任一源先给出合格命中（打分≥150，
            // 即歌名+歌手+时长基本吻合）后只再等 350ms 宽限收齐其余已完成结果，
            // 慢源直接取消，不再等最慢的那个。无合格命中时等全部完成（各自短超时+熔断）。
            val outcomes: Map<String, SourceOutcome> = coroutineScope {
                val jobs = SourceRegistry.all.map { src ->
                    src.id to async { guardedSearch(src, song) }
                }
                var graceDeadline = Long.MAX_VALUE
                val searchDeadline = started + SEARCH_BUDGET_MS
                while (jobs.any { !it.second.isCompleted }) {
                    var qualified = false
                    for ((_, job) in jobs) {
                        if (!job.isCompleted) continue
                        val out = runCatching { job.await() }.getOrNull() ?: continue
                        if (out.hit != null && out.score >= QUALIFIED_SCORE) { qualified = true; break }
                    }
                    if (qualified && graceDeadline == Long.MAX_VALUE) {
                        graceDeadline = android.os.SystemClock.elapsedRealtime() + RACE_GRACE_MS
                    }
                    val nowMs = android.os.SystemClock.elapsedRealtime()
                    if (nowMs >= graceDeadline || nowMs >= searchDeadline) break
                    delay(25)
                }
                jobs.mapNotNull { (sid, job) ->
                    if (job.isCompleted) {
                        runCatching { sid to job.await() }.getOrNull()
                    } else {
                        job.cancel()
                        null
                    }
                }.toMap()
            }
            val hits = LinkedHashMap<String, SourceHit>()
            val notes = mutableListOf<String>()
            outcomes.forEach { (sid, out) ->
                out.hit?.let { hits[sid] = it }
                if (out.hit == null && out.note.isNotBlank()) {
                    notes += "${SourceRegistry.labelOf(sid)} ${out.note}"
                }
            }
            hits.forEach { (sid, h) -> ids[sid] = h.id }
            // 3.4.11：记录网络命中的标准歌名/歌手（封面优先级最高的来源为准），详情页展示。
            val primaryHit = COVER_ORDER.asSequence().mapNotNull { hits[it] }.firstOrNull()
                ?: hits.values.firstOrNull()
            if (primaryHit != null) {
                hitTitle = primaryHit.title.takeIf { it.isNotBlank() } ?: hitTitle
                hitArtist = primaryHit.artist.takeIf { it.isNotBlank() } ?: hitArtist
                hitArtistId = primaryHit.artistId.takeIf { it.isNotBlank() } ?: hitArtistId
                hitAlbumId = primaryHit.albumId.takeIf { it.isNotBlank() } ?: hitAlbumId
                // 详情搭便车：反正搜了，年份/专辑顺手填，不为它单独联网
                if (album == null) album = primaryHit.album
                if (year == null) {
                    year = publishYear(primaryHit.publishTime, seconds = false)
                    if (year != null) invalidYear = false
                }
                if (durationMs <= 0L) durationMs = primaryHit.durationMs.takeIf { it > 0 } ?: 0L
            }
            com.mucar.player.data.AppLog.i(
                "在线补全",
                "并发搜索：命中=${hits.keys.joinToString(",").ifBlank { "无" }} " +
                    "耗时=${android.os.SystemClock.elapsedRealtime() - started}ms " +
                    "冷却=${SourceRegistry.all.filter { SourceRegistry.isCooling(it.id) }.joinToString(",") { it.id }.ifBlank { "无" }}",
            )

            // 歌词与封面并发抓取（旧版串行两段，各等一轮慢源）；
            // 两段共享总预算，剩余时间不够就用已拿到的部分结果收尾。
            val fetchBudget = (started + TOTAL_BUDGET_MS -
                android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L)
            val (lrcMap, coverMap) = coroutineScope {
                val lyricJob = async {
                    if (stillNeedLyrics) {
                        withTimeoutOrNull(fetchBudget) {
                            fetchFromSources<String>(hits) { src, h ->
                                guardedFetch<String>(src) { src.lyric(h) }
                            }
                        } ?: emptyMap()
                    } else emptyMap()
                }
                val coverJob = async {
                    if (stillNeedMeta && (coverUrl == null || prev?.hasStaleCoverUrl == true)) {
                        withTimeoutOrNull(fetchBudget) {
                            fetchFromSources<String>(hits) { src, h ->
                                guardedFetch<String>(src) { src.cover(h) }
                            }
                        } ?: emptyMap()
                    } else emptyMap()
                }
                lyricJob.await() to coverJob.await()
            }

            if (stillNeedLyrics) {
                // 1.4.4 逐字优先：按歌词质量选（逐字 > 带时间轴 > 纯文本），
                // 同质量按 LYRIC_ORDER 平台优先级，不再固定顺序先到先得。
                val picked: Pair<String, String>? = lrcMap.entries
                    .filter { it.value.isNotBlank() }
                    .maxWithOrNull(
                        compareBy<Map.Entry<String, String>> { lyricQuality(it.value) }
                            .thenBy { -LYRIC_ORDER.indexOf(it.key).let { i -> if (i < 0) 99 else i } }
                    )?.let { it.key to it.value }
                if (picked != null && (lyricsLrc.isNullOrBlank() ||
                        lyricQuality(picked.second) > lyricQuality(lyricsLrc.orEmpty()) ||
                        ("[lang:" in picked.second && "[lang:" !in lyricsLrc.orEmpty() &&
                            lyricQuality(picked.second) >= lyricQuality(lyricsLrc.orEmpty())))
                ) {
                    val (sid, text) = picked
                    val lines = LrcParser.parse(text).orEmpty()
                    if (lines.isNotEmpty()) {
                        lyricsLrc = text
                        synced = lines.any { it.timeMs > 0 }
                        instrumental = false
                        lyricSource = SourceRegistry.labelOf(sid)
                        lyricNote = "歌词 ${lines.size} 行(${if (synced) "带时间轴" else "纯文本"} · ${SourceRegistry.labelOf(sid)})"
                    }
                }
                if (lyricsLrc.isNullOrBlank()) {
                    lyricNote = notes.take(2).joinToString("；").ifBlank { "四个平台都没有这首歌的歌词" }
                }
            }

            if (stillNeedMeta) {
                var picked: Pair<String, String>? = null
                for (sid in COVER_ORDER) {
                    val v = coverMap[sid]
                    if (!v.isNullOrBlank()) {
                        picked = sid to v
                        break
                    }
                }
                if (picked != null) {
                    val (sid, url) = picked
                    val h = hits[sid]
                    coverUrl = url
                    album = h?.album ?: album
                    year = publishYear(h?.publishTime ?: 0L, seconds = false) ?: year
                    if (year != null) invalidYear = false
                    durationMs = h?.durationMs?.takeIf { it > 0 } ?: durationMs
                    metaSource = SourceRegistry.labelOf(sid)
                    storefront = SourceRegistry.labelOf(sid)
                    metaNote = "封面已找到($metaSource)" + (year?.let { "，$it 年" } ?: "")
                } else if (coverUrl == null || prev?.hasStaleCoverUrl == true) {
                    metaNote = notes.take(2).joinToString("；").ifBlank { "四个平台都没有可用封面" }
                }
            }
        }

        val mergedQq = ids[SourceIds.QQ]?.toLongOrNull() ?: prev?.hitQqId ?: 0L
        val mergedNe = ids[SourceIds.NETEASE]?.toLongOrNull() ?: prev?.hitNeId ?: 0L

        return Result(
            lyricsLrc = lyricsLrc,
            synced = synced,
            instrumental = instrumental,
            coverUrl = coverUrl,
            album = album,
            year = year,
            invalidYear = invalidYear,
            genre = genre,
            durationMs = durationMs,
            lyricSource = lyricSource,
            metaSource = metaSource,
            storefront = storefront,
            hitQqId = mergedQq,
            hitNeId = mergedNe,
            hitIds = ids,
            hitTitle = hitTitle,
            hitArtist = hitArtist,
            hitArtistId = hitArtistId,
            hitAlbumId = hitAlbumId,
            checkedAt = now,
            fromNetwork = true,
            metaChecked = needMeta || prevChecked,
            lyricsCheckedAt = if (needLyrics) now else prev?.lyricsCheckedAt ?: 0L,
            metaCheckedAt = if (needMeta) now else prev?.metaCheckedAt ?: 0L,
            translationCheckedAt = if (needLyrics) now else prev?.translationCheckedAt ?: 0L,
            note = listOfNotNull(
                lyricNote.takeIf { it.isNotBlank() },
                metaNote.takeIf { it.isNotBlank() },
            ).joinToString("；"),
        )
    }

    /** 3.4.7：歌词与封面分别有自己的优先级；并发取回后按序选第一个有效结果 */
    private val LYRIC_ORDER = listOf(SourceIds.QQ, SourceIds.NETEASE, SourceIds.KUGOU, SourceIds.KUWO)
    private val COVER_ORDER = listOf(SourceIds.NETEASE, SourceIds.QQ, SourceIds.KUGOU, SourceIds.KUWO)

    /** 歌词质量分：逐字(3) > 带时间轴(2) > 纯文本(1) > 空(0) */
    private fun lyricQuality(lrc: String): Int {
        val lines = LrcParser.parse(lrc).orEmpty()
        return when {
            lines.isEmpty() -> 0
            lines.any { it.words.isNotEmpty() } -> 3
            lines.any { it.timeMs > 0 } -> 2
            else -> 1
        }
    }

    /** 单来源搜索：冷却跳过 → 短超时 → 网络故障按平台熔断 */
    private suspend fun guardedSearch(src: OnlineSource, song: Song): SourceOutcome {
        if (SourceRegistry.isCooling(src.id)) {
            return SourceOutcome(note = "冷却中(${SourceRegistry.coolingMinutes(src.id)} 分钟)")
        }
        val outcome = withTimeoutOrNull(SourceRegistry.SEARCH_TIMEOUT_MS) {
            try {
                src.search(song)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                SourceOutcome(note = "${src.label}请求异常", failed = true)
            }
        }
        if (outcome == null) {
            SourceRegistry.markFailed(src.id)
            return SourceOutcome(note = "搜索超时(${SourceRegistry.SEARCH_TIMEOUT_MS}ms)", failed = true)
        }
        if (outcome.failed) SourceRegistry.markFailed(src.id) else SourceRegistry.markSuccess(src.id)
        return outcome
    }

    /** 取歌词/封面的短超时包装；取不到内容不熔断（可能只是这个平台没有这首歌） */
    private suspend fun <T> guardedFetch(src: OnlineSource, block: suspend () -> T?): T? {
        if (SourceRegistry.isCooling(src.id)) return null
        return withTimeoutOrNull(SourceRegistry.FETCH_TIMEOUT_MS) {
            try {
                block()
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                null
            }
        }
    }

    /** 并发向所有命中来源取同一类数据，慢源不会拖住快源 */
    private suspend fun <T> fetchFromSources(
        hits: Map<String, SourceHit>,
        block: suspend (OnlineSource, SourceHit) -> T?,
    ): Map<String, T> = coroutineScope {
        val jobs = hits.mapNotNull { (sid, h) ->
            SourceRegistry.all.firstOrNull { it.id == sid }?.let { src ->
                async {
                    val v = try {
                        block(src, h)
                    } catch (t: Throwable) {
                        if (t is CancellationException) throw t
                        null
                    }
                    sid to v
                }
            }
        }
        jobs.mapNotNull { job ->
            val (sid, v) = job.await()
            v?.let { sid to it }
        }.toMap()
    }

    // ---------------- 旧版固定链路（保留供诊断对照，3.4.7 起不再调用） ----------------

    private data class QmHit(
        val lrc: String?,
        val synced: Boolean,
        val instrumental: Boolean,
        val lineCount: Int,
        val source: String,
    )

    private data class LyricOutcome(val hit: QmHit?, val note: String)

    private suspend fun fetchLyrics(
        song: Song,
        qq: QqStore.SearchOutcome,
        ne: NeteaseStore.SearchOutcome,
    ): LyricOutcome {
        val title = cleanTitle(song.title, song.artist)
        if (title.isBlank()) return LyricOutcome(null, "歌名为空")

        // 主源：QQ音乐（曲库最全）
        val qqHit = qq.hit
        if (qqHit != null) {
            val lr = QqStore.lyric(qqHit.id, qqHit.mid)
            val text = lr?.lrc
            if (!text.isNullOrBlank()) {
                val lines = LrcParser.parse(text).orEmpty()
                if (lines.isNotEmpty()) {
                    return LyricOutcome(
                        QmHit(text, lines.any { it.timeMs > 0 }, false, lines.size, "QQ音乐"),
                        "",
                    )
                }
            }
        }

        // 次源：网易云原文 LRC
        val neId = ne.hit?.id
        if (neId != null) {
            val text = NeteaseStore.lyric(neId)?.lrc
            if (!text.isNullOrBlank()) {
                val lines = LrcParser.parse(text).orEmpty()
                if (lines.isNotEmpty()) {
                    return LyricOutcome(
                        QmHit(text, lines.any { it.timeMs > 0 }, false, lines.size, "网易云"),
                        "",
                    )
                }
            }
        }

        return LyricOutcome(
            null,
            when {
                qq.hit == null && ne.hit == null -> "QQ音乐与网易云都没有这首歌"
                qq.hit == null -> "QQ音乐没有歌词；网易云 " + ne.note
                ne.hit == null -> "QQ音乐 " + qq.note
                else -> "QQ音乐/网易云 都没有这首歌的歌词"
            },
        )
    }

    // ---------------- 封面/元数据：网易云 → QQ音乐 ----------------

    private data class MetaHit(
        val coverUrl: String?,
        val album: String?,
        val year: String?,
        val genre: String?,
        val durationMs: Long,
    )

    private data class MetaOutcome(
        val hit: MetaHit?,
        val note: String,
        val storefront: String? = null,
    )

    private suspend fun fetchMeta(
        song: Song,
        ne: NeteaseStore.SearchOutcome,
        qq: QqStore.SearchOutcome,
    ): MetaOutcome {
        val title = cleanTitle(song.title, song.artist)
        val artist = cleanArtist(song.artist)
        if (title.isBlank()) return MetaOutcome(null, "歌名/歌手为空")

        // 先使用分数更高的准确候选；若其封面不可用，再尝试另一来源。
        val neHit = ne.hit
        val qqHit = qq.hit
        if (qqHit != null && qq.score > ne.score && !qqHit.albumMid.isNullOrBlank()) {
            val cover = QqStore.coverUrl(qqHit.albumMid)
            if (cover != null) {
                val year = publishYear(qqHit.publishTime, seconds = true)
                return MetaOutcome(MetaHit(cover, qqHit.album, year, null, qqHit.durationMs), "", "QQ")
            }
        }
        if (neHit != null) {
            val cover = NeteaseStore.coverUrl(neHit.id)
            if (cover != null) {
                val year = publishYear(neHit.publishTime, seconds = false)
                return MetaOutcome(
                    MetaHit(cover, neHit.album, year, null, neHit.durationMs),
                    "",
                    "163",
                )
            }
        }

        // 次源：QQ音乐（搜索结果里带 albummid，直接拼封面 URL）
        if (qqHit != null && !qqHit.albumMid.isNullOrBlank()) {
            val cover = QqStore.coverUrl(qqHit.albumMid)
            if (cover != null) {
                val year = publishYear(qqHit.publishTime, seconds = true)
                return MetaOutcome(
                    MetaHit(cover, qqHit.album, year, null, qqHit.durationMs),
                    "",
                    "QQ",
                )
            }
        }

        return MetaOutcome(
            null,
            "网易云 " + ne.note + "；QQ " + qq.note,
        )
    }

    // QQ 搜索的 pubtime 为秒，网易搜索的 album.publishTime 为毫秒；拒绝单位错乱和异常值。
    fun publishYear(timestamp: Long, seconds: Boolean): String? {
        val millis = if (seconds) {
            if (timestamp !in 1_000_000_000L..9_999_999_999L) return null
            timestamp * 1000L
        } else {
            if (timestamp !in 1_000_000_000_000L..9_999_999_999_999L) return null
            timestamp
        }
        val year = java.text.SimpleDateFormat("yyyy", java.util.Locale.US)
            .format(java.util.Date(millis))
        return year.takeIf { validYear(it) }
    }

    private fun validYear(year: String): Boolean =
        year.length == 4 && year.all { it in '0'..'9' } &&
            year.toInt() in 1900..java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) + 1

    // ---------------- 缓存 ----------------

    fun cached(context: Context, songId: Long): Result? {
        val raw = sp(context).getString("s$songId", null) ?: return null
        val result = runCatching {
            val o = JSONObject(raw)
            val cachedYear = o.optStringOrNull("year")
            Result(
                lyricsLrc = o.optStringOrNull("lrc"),
                synced = o.optBoolean("synced", false),
                instrumental = o.optBoolean("inst", false),
                coverUrl = o.optStringOrNull("cover"),
                album = o.optStringOrNull("album"),
                year = cachedYear?.takeIf { validYear(it) },
                invalidYear = o.optBoolean("invalidYear", false) ||
                    (cachedYear != null && !validYear(cachedYear)),
                metaChecked = o.optBoolean("mc", o.optLong("ts", 0L) > 0L),
                lyricsCheckedAt = o.optLong("lts", 0L),
                metaCheckedAt = o.optLong("mts", 0L),
                translationCheckedAt = o.optLong("tts", 0L),
                genre = o.optStringOrNull("genre"),
                durationMs = o.optLong("dur", 0L),
                lyricSource = o.optStringOrNull("lsrc"),
                metaSource = o.optStringOrNull("msrc"),
                storefront = o.optStringOrNull("sf"),
                hitQqId = o.optLong("qqid", 0L),
                hitNeId = o.optLong("neid", 0L),
                hitIds = SourceRegistry.parseIds(
                    o.optStringOrNull("ids"),
                    o.optLong("qqid", 0L),
                    o.optLong("neid", 0L),
                ),
                hitTitle = o.optStringOrNull("htitle"),
                hitArtist = o.optStringOrNull("hartist"),
                hitArtistId = o.optStringOrNull("hartid"),
                hitAlbumId = o.optStringOrNull("halbid"),
                checkedAt = o.optLong("ts", 0L),
                note = o.optString("note", "本地缓存"),
            )
        }.getOrNull() ?: return null
        // 旧版把 LrcAPI 1 行残句当命中存进了缓存：读时清掉歌词项（封面等保留），
        // 歌词检查时间归零，下次补全重新走 LrcAPI→四源回退，不再被残句挡住。
        val lrc = result.lyricsLrc
        return if (result.lyricSource == "LrcAPI" && !lrc.isNullOrBlank() &&
            LrcApi.lyricLineCount(lrc) < 5
        ) {
            result.copy(
                lyricsLrc = null, synced = false, lyricSource = null, lyricsCheckedAt = 0L,
            )
        } else {
            result
        }
    }

    private fun save(context: Context, songId: Long, r: Result) {
        runCatching {
            val o = JSONObject().apply {
                put("lrc", r.lyricsLrc)
                put("synced", r.synced)
                put("inst", r.instrumental)
                put("cover", r.coverUrl)
                put("album", r.album)
                put("year", r.year)
                put("invalidYear", r.invalidYear)
                put("mc", r.metaChecked)
                put("lts", r.lyricsCheckedAt)
                put("mts", r.metaCheckedAt)
                put("tts", r.translationCheckedAt)
                put("genre", r.genre)
                put("dur", r.durationMs)
                put("lsrc", r.lyricSource)
                put("msrc", r.metaSource)
                put("sf", r.storefront)
                put("qqid", r.hitQqId)
                put("neid", r.hitNeId)
                put("ids", SourceRegistry.idsToJson(r.hitIds))
                put("htitle", r.hitTitle)
                put("hartist", r.hitArtist)
                put("hartid", r.hitArtistId)
                put("halbid", r.hitAlbumId)
                put("ts", r.checkedAt)
                put("note", r.note)
            }
            sp(context).edit().putString("s$songId", o.toString()).apply()
        }
    }

    /**
     * 3.2.1：把「解析到的曲目 id」回写缓存，供评论页取 topid。
     *
     * 旧版只在 `query()` 走完整刮削分支时写 id：本地已有 .lrc + 封面、或命中负缓存时，
     * `lookup()` 会直接返回缓存、根本不搜索 → hitQqId 永远 0 → 评论页拿不到 topid。
     * 现在评论链路（以及任何搜索）都能独立解析，并在这里补写，不覆盖已有的歌词/封面。
     */
    fun saveHitIds(context: Context, songId: Long, qqId: Long = 0L, neId: Long = 0L) {
        val map = mutableMapOf<String, String>()
        if (qqId > 0L) map[SourceIds.QQ] = qqId.toString()
        if (neId > 0L) map[SourceIds.NETEASE] = neId.toString()
        saveHitIds(context, songId, map)
    }

    /** 3.4.7：写入任意来源的曲目 id，不覆盖已有的歌词/封面 */
    fun saveHitIds(context: Context, songId: Long, ids: Map<String, String>) {
        if (ids.isEmpty()) return
        runCatching {
            val old = cached(context, songId) ?: Result()
            val mergedIds = LinkedHashMap(old.hitIds)
            ids.forEach { (k, v) -> if (v.isNotBlank()) mergedIds[k] = v }
            val merged = old.copy(
                hitIds = mergedIds,
                hitQqId = mergedIds[SourceIds.QQ]?.toLongOrNull() ?: old.hitQqId,
                hitNeId = mergedIds[SourceIds.NETEASE]?.toLongOrNull() ?: old.hitNeId,
            )
            save(context, songId, merged)
        }
    }

    /** 3.4.7：用户改歌名/歌手后整体替换曲目 id，避免旧匹配残留 */
    fun saveHitIdsExact(context: Context, songId: Long, ids: Map<String, String>) {
        runCatching {
            val old = cached(context, songId) ?: Result()
            val fresh = LinkedHashMap(ids.filterValues { it.isNotBlank() })
            save(
                context, songId, old.copy(
                    hitIds = fresh,
                    hitQqId = fresh[SourceIds.QQ]?.toLongOrNull() ?: 0L,
                    hitNeId = fresh[SourceIds.NETEASE]?.toLongOrNull() ?: 0L,
                )
            )
        }
    }

    fun clear(context: Context, songId: Long) {
        runCatching { sp(context).edit().remove("s$songId").apply() }
        runCatching { coverFile(context, songId).delete() }
    }

    /**
     * 歌词缓存占用：每首歌缓存 JSON 里歌词字段的字节数（缓存管理统计用）。
     * 只算歌词本身，不把详情/命中 id 算进歌词缓存。
     */
    fun lyricsCacheEntryBytes(context: Context): List<Long> =
        sp(context).all.values.mapNotNull { raw ->
            val text = raw as? String ?: return@mapNotNull null
            val lrc = runCatching { JSONObject(text).optString("lrc", "") }.getOrDefault("")
            lrc.takeIf { it.isNotBlank() }?.toByteArray(Charsets.UTF_8)?.size?.toLong()
        }

    /**
     * 只剥歌词字段（lrc/来源/同步标记），保留详情、封面地址与命中 id：
     * 清歌词缓存不该连带把评论/详情的匹配记录一起毁掉。
     * checkedAt 归零，让下次 lookup 愿意重新查歌词（负缓存不挡路）。
     */
    fun clearLyricsCache(context: Context) {
        runCatching {
            val store = sp(context)
            val editor = store.edit()
            for ((key, raw) in store.all) {
                val text = raw as? String ?: continue
                val o = runCatching { JSONObject(text) }.getOrNull() ?: continue
                if (!o.has("lrc")) continue
                o.remove("lrc"); o.remove("lsrc")
                o.put("synced", false); o.put("inst", false); o.put("ts", 0L)
                editor.putString(key, o.toString())
            }
            editor.apply()
        }
    }

    fun coverFile(context: Context, songId: Long): File =
        File(File(context.filesDir, COVER_DIR), "$songId.jpg")

    /** 本地已有可用在线封面文件（只看尺寸不解码，补全缺口判定用） */
    fun hasCachedCoverFile(context: Context, songId: Long): Boolean {
        val f = coverFile(context, songId)
        if (!f.isFile || f.length() <= 1024) return false
        return !isPlaceholder(runCatching {
            com.mucar.player.data.BitmapDecode.dimensions(f)
        }.getOrNull())
    }

    private fun Result.toFillCached(): FillNeeds.Cached = FillNeeds.Cached(
        hasLyrics = hasLyrics,
        hasCoverUrl = coverUrl != null,
        hasStaleCoverUrl = hasStaleCoverUrl,
        metaChecked = metaChecked || checkedAt > 0L,
        invalidYear = invalidYear,
        lyricsCheckedAt = lyricsCheckedAt,
        metaCheckedAt = metaCheckedAt,
    )

    /**
     * 3.4.14：判定是否为平台返回的「占位图 / 默认封面」。
     *
     * QQ 音乐旧端点 `img.y.qq.com/music/p/album/{mid}_x.jpg` 已失效，恒定返回一张
     * 120x120 的 PNG（约 5KB，MD5 fee9458c29cd…）；网易/酷狗在无封面时也会给
     * 类似的小尺寸默认图。这些图字节数都 >1024，能骗过旧的门槛，被当真封面缓存，
     * 表现为「封面模糊 / 多首歌同一张图 / 通知栏显示暂时无法查看」。
     * 真实专辑封面各平台至少 300x300，故以 120 为阈值：正方形且宽高 <=120 一律视为占位图。
     */
    // 只看尺寸不解码像素：验占位图没必要把整张封面解进内存
    private fun isPlaceholder(dimensions: Pair<Int, Int>?): Boolean {
        if (dimensions == null) return true
        return dimensions.first <= 120 && dimensions.second <= 120
    }

    suspend fun ensureCover(
        context: Context,
        songId: Long,
        url: String?,
        refresh: Boolean = false,
    ): File? = withContext(Dispatchers.IO) {
        val f = coverFile(context, songId)
        // 3.4.14：旧缓存也要过占位图校验，命中占位图就当不存在，允许重下真封面。
        val old = f.takeIf {
            it.isFile && it.length() > 1024 && !isPlaceholder(runCatching {
                com.mucar.player.data.BitmapDecode.dimensions(it)
            }.getOrNull())
        }
        if (!refresh && old != null) return@withContext old
        if (url.isNullOrBlank()) return@withContext old
        val bytes = httpGetBytes(url) ?: return@withContext old
        if (bytes.size < 1024) return@withContext old
        // 3.4.14：下载完先验尺寸（只读 bounds 不解码），占位图不落盘。
        val dimensions = runCatching {
            com.mucar.player.data.BitmapDecode.dimensions(bytes)
        }.getOrNull()
        if (isPlaceholder(dimensions)) {
            com.mucar.player.data.AppLog.w(
                "封面",
                "拒绝占位图 songId=$songId url=${url.take(80)} size=${bytes.size} " +
                    "dim=${dimensions?.first}x${dimensions?.second}",
            )
            return@withContext old
        }
        runCatching {
            f.parentFile?.mkdirs()
            f.writeBytes(bytes)
            f
        }.getOrNull() ?: old
    }

    fun cachedCover(context: Context, songId: Long): Bitmap? {
        val f = coverFile(context, songId)
        if (!f.isFile || f.length() <= 1024) return null
        // 3.4.14：旧版本缓存的 120x120 占位图不认，触发重新补全真封面。
        if (isPlaceholder(runCatching {
                com.mucar.player.data.BitmapDecode.dimensions(f)
            }.getOrNull())) return null
        return runCatching {
            com.mucar.player.data.BitmapDecode.decodeSampled(f, 512)
        }.getOrNull()
    }

    /** 把在线歌词转成 App 内部的（行, 是否带时间轴） */
    fun toLyricLines(lrc: String): Pair<List<LrcLine>, Boolean> {
        val lines = LrcParser.parse(lrc).orEmpty()
        if (lines.isNotEmpty()) return lines to lines.any { it.timeMs > 0 }
        val plain = lrc.lineSequence().map { it.trim() }.filter { it.isNotBlank() }.toList()
        return plain.map { LrcLine(0L, it) } to false
    }

    private fun sp(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------------- HTTP（仅用于下载封面字节） ----------------

    private suspend fun httpGetBytes(url: String): ByteArray? {
        if (!Prefs.onlineEnabled) return null
        return withContext(Dispatchers.IO) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = CONNECT_TIMEOUT
                    readTimeout = READ_TIMEOUT
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", UA)
                    setRequestProperty("Accept", "image/*,*/*")
                    // LrcAPI 封面刷新下载要带鉴权头（key 不进 URL/日志）
                    val lrcBase = LrcApi.normalizeBase(Prefs.lrcApiBase)
                    if (lrcBase != null && url.startsWith(lrcBase) && Prefs.lrcApiAuth.isNotBlank()) {
                        setRequestProperty("Authorization", Prefs.lrcApiAuth)
                    }
                }
                val code = conn.responseCode
                if (code !in 200..299) return@withContext null
                conn.inputStream.use { it.readBytes() }
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
    }

    // ---------------- 文本归一化 / 检索词 ----------------
    //
    // 3.2.1：本地文件名是「人写的」不是「机器写的」——LDDC / 163MusicLyrics / 拾音 PickUpMusic
    // 的共识都是先强清洗、再多查询降级、最后用标题+歌手+时长给候选打分。旧版有两个实打实的 bug：
    //   1. cleanArtist 里 `ft\.?` 没有词边界，命中 "Taylor Swift" 的 "ft" → 裁成 "Taylor Swi"；
    //   2. cleanTitle 不去扩展名 / 音轨号 / 音质标记，`<unknown>` 之类占位歌手还被拼进检索词。
    // 再加上「只发一条查询、不命中就整首放弃」，本地库稍脏就大面积匹配失败。

    fun enc(s: String): String = runCatching { URLEncoder.encode(s, "UTF-8") }.getOrDefault(s)

    /** 3.4.19：解码 HTML 实体（&#xXXXX; / &#NNNN;），部分平台搜索结果含此编码 */
    fun htmlDecode(s: String?): String? {
        if (s.isNullOrBlank()) return s
        return s
            .replace(Regex("&#x([0-9a-fA-F]+);")) { m ->
                runCatching { m.groupValues[1].toInt(16).toChar().toString() }.getOrDefault(m.value)
            }
            .replace(Regex("&#(\\d+);")) { m ->
                runCatching { m.groupValues[1].toInt().toChar().toString() }.getOrDefault(m.value)
            }
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
    }

    /** 3.4.19：检测 GBK 乱码——如果字符串含大量替换字符（U+FFFD）或无效 UTF-8 序列，尝试用 GBK 重解码 */
    fun fixGbkGarble(s: String?): String? {
        if (s.isNullOrBlank()) return s
        // 含大量 U+FFFD 说明 UTF-8 解码失败
        val fffdCount = s.count { it == '\uFFFD' }
        if (fffdCount == 0 && s.any { it.code in 0xFFFD..0xFFFF }) {
            // 可能是 GBK 字节被错误解读
        } else if (fffdCount == 0) {
            return s // 正常
        }
        // 尝试把当前字符串的 bytes 当 GBK 重新解码
        return runCatching {
            val gbkBytes = s.toByteArray(Charsets.ISO_8859_1)
            String(gbkBytes, charset("GBK"))
        }.getOrDefault(s)
    }

    /** 占位/未知歌手。拼进检索词会把结果带偏，必须整段丢掉。 */
    private val PLACEHOLDER_ARTISTS = setOf(
        "unknown", "unknownartist", "未知", "未知艺术家", "未知歌手", "群星",
        "variousartists", "various", "va", "none", "null", "na", "n_a", "<unknown>",
    )

    fun isPlaceholderArtist(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return true
        val n = normalize(raw)
        return n.isEmpty() || n in PLACEHOLDER_ARTISTS
    }

    /** 裸后缀词表（长词优先，大小写不敏感，可带空格/破折号/下划线分隔也可直接粘连） */
    private val BARE_SUFFIX = Regex(
        """(?i)[\s\-_·.]*(演唱会版|录音室版|现场版|伴奏版|纯音乐版|完整版|原唱版|翻唱版|钢琴版|吉他版|慢摇版|加速版|合唱版|独唱版|重制版|母带版|无损版|高清版|试听版|剪辑版|女生版|男生版|live版|dj版|remix版|新版|旧版|伴奏|纯音乐|完整版|无损|高清|超清|高品质|现场|翻唱|live|remix|instrumental|acoustic|karaoke|explicit|deluxe|remaster(ed)?|hi-?res|hires|flac|320k|128k|sq|hq|dj|版)$"""
    )

    /** 常见繁体字→简体（歌名/歌手高频字，normalize 时统一，防 周杰倫≠周杰伦 硬拒） */
    private val TRAD_TO_SIMP: Map<Char, Char> =
        "倫傑華國愛夢風雲淚傷離別還這裡個們時來過為麼點開關門聽說話語誰認識讓給從後長樂歡雙飛鳥魚馬龍鳳蘭蓮櫻楓樹葉陽陰圓滿劉張陳楊黃趙吳鄭謝韓馮鄧蕭蘇盧蔣蔡賈閻餘鍾譚鄒陸顧邵萬錢湯賀賴龔龐樊顏嚴溫蘆魯韋畢聶叢邢齊莊塗穀時耿詹關凌費紀歐項遊衛鮑覃寧閔豐廖湯蔡蕭傅葉閻戀憂懷憶願歲歷歸遙遠邊鄉鎮島橋燈煙霧電靜聲響韻詩詞戲劇畫書寫讀記慮驚懼緣約誓諾誠虛實靈魂聖賢眾軍戰鬥勝敗榮耀輝燦爛絢麗豔嬌媚剛強堅韌輕緩閒鬧熱涼暖寒濕乾淨潔髒亂齊整聚會慶禮儀節".zip("伦杰华国爱梦风云泪伤离别还这里个们时来过为什么点开关门听说语谁认识让给从后长乐欢双飞鸟鱼马龙凤兰莲樱枫树叶阳阴圆满刘张陈杨黄赵吴郑谢韩冯邓萧苏卢蒋蔡贾阎余钟谭邹陆顾邵万钱汤贺赖龚庞樊颜严温芦鲁韦毕聂丛邢齐庄涂谷时耿詹关凌费纪欧项游卫鲍覃宁闵丰廖汤蔡萧傅叶阎恋忧怀忆愿岁历归遥远边乡镇岛桥灯烟雾电静声响韵诗词戏剧画书写读记虑惊惧缘约誓诺诚虚实灵魂圣贤众军战斗胜败荣耀辉灿烂绚丽艳娇媚刚强坚韧轻缓闲闹热凉暖寒湿干净洁脏乱齐整聚会庆礼仪节").toMap()

    fun cleanTitle(raw: String, artist: String = ""): String {
        var s = raw.trim()
        // 1) 扩展名（本地文件标题常把 .mp3/.flac 带进来）
        s = s.replace(Regex("""(?i)\.(mp3|flac|m4a|wav|ape|ogg|aac|wma|opus|dsf|dff)$"""), " ")
        // 2) 开头音轨号：01. / 01 - / 01_ / 2、
        s = s.replace(Regex("""^\s*\d{1,3}\s*[.\-_、]\s*"""), " ")
        // 3) 括号与方括号内容：(Live) / 【Hi-Res】/ [MQ] / （伴奏）
        s = s.replace(Regex("""[\(\（\[【].*?[\)\）\]】]"""), " ")
        // 4) 破折号引出的版本后缀（含中文破折号）
        s = s.replace(
            Regex("""(?i)\s*[-–—]\s*(remaster(ed)?|live|radio edit|explicit|deluxe|hi-?res|hires|cover|instrumental|acoustic|remix|dj|伴奏|纯音乐|现场|翻唱|完整|原唱|无损|高清|版).*$"""),
            " ",
        )
        // 5) feat / ft / featuring：空格或汉字后都算（晴天feat.梁静茹），词边界防吃 "Swift"
        s = s.replace(Regex("""(?i)(?<=\s|[\u4e00-\u9fff）】\]])(feat\.?|ft\.?|featuring)\b.*$"""), " ")
        // 5b) 裸版本后缀（无括号无破折号，本地文件名最常见）：晴天Live版 / 晴天DJ / 晴天伴奏 /
        //     晴天完整版 / 晴天无损。循环剥，剥完不能为空（歌名本身叫 Live 的不动）。
        var stripped = true
        while (stripped) {
            stripped = false
            val m = BARE_SUFFIX.find(s.trimEnd())
            if (m != null && m.range.first >= 1) {
                val rest = s.substring(0, m.range.first).trimEnd(' ', '-', '–', '—', '_', '.', '·')
                if (rest.isNotBlank()) { s = rest; stripped = true }
            }
        }
        // 6) 下划线、全角破折号统一成空格/半角
        s = s.replace('_', ' ').replace('—', '-').replace('–', '-')

        // 7) 「歌名 - 歌手」拆尾：只在歌手是真实歌手时做，避免把 <unknown> 当歌名的一部分
        if (!isPlaceholderArtist(artist)) {
            val a = normalize(cleanArtist(artist))
            if (a.isNotEmpty()) {
                val cut = s.lastIndexOf(" - ")
                if (cut > 0) {
                    val tail = normalize(s.substring(cut + 3))
                    if (tail.isNotEmpty() && (tail == a || tail.contains(a) || a.contains(tail))) {
                        s = s.substring(0, cut)
                    }
                }
            }
        }
        return s.replace(Regex("""\s+"""), " ").trim()
    }

    fun cleanArtist(raw: String): String {
        if (isPlaceholderArtist(raw)) return ""
        var s = raw.trim()
        // 同样加词边界，防止 "Swift" / "Gift" 被截断
        s = s.replace(Regex("""(?i)\s+(feat\.?|ft\.?|featuring)\b.*$"""), " ")
        // 多歌手取第一位；分隔符必须出现在词之间，不能切坏 "AC/DC" 之外的正常名
        s = Regex("""\s*[&、,;；/]\s*""").split(s).firstOrNull().orEmpty()
        return s.replace(Regex("""\s+"""), " ").trim()
    }

    /**
     * 多路降级检索词（命中即停，最多 3 条查询）：
     * 「歌手 + 歌名」→「纯歌名」→「歌名片段」。
     * 占位歌手/脏文件名下，「歌手 + 歌名」那条往往搜不到，后两条是主要救命路径。
     */
    fun searchTerms(rawTitle: String, rawArtist: String): List<String> {
        val title = cleanTitle(rawTitle, rawArtist)
        if (title.isBlank()) return emptyList()
        val artist = cleanArtist(rawArtist)
        val out = LinkedHashSet<String>()
        if (artist.isNotBlank()) out.add("$artist $title".trim())
        out.add(title)
        if (title.length > 8) {
            out.add(title.take((title.length * 0.6f).toInt().coerceAtLeast(4)).trim())
        }
        return out.filter { it.isNotBlank() }
    }

    fun normalize(s: String?): String =
        (s ?: "").lowercase()
            .map { TRAD_TO_SIMP[it] ?: it }.joinToString("")
            .replace(Regex("""[^\p{L}\p{N}]"""), "")
            .trim()

    /** 候选标题归一：与本地同走 cleanTitle，平台返回的 (Live)/DJ版 后缀同样剥掉再比 */
    fun normalizedTitle(raw: String?): String = normalize(cleanTitle(raw.orEmpty()))

    /** 歌手名集合：多歌手拆分（&、,;/ feat），逐个 clean+normalize，占位歌手丢弃 */
    fun artistKeys(raw: String?): Set<String> {
        if (raw.isNullOrBlank() || isPlaceholderArtist(raw)) return emptySet()
        val noFeat = raw.replace(Regex("""(?i)\s+(feat\.?|ft\.?|featuring)\b.*$"""), " ")
        return Regex("""\s*[&、,;；/+]\s*""").split(noFeat)
            .map { normalize(it) }
            .filter { it.isNotEmpty() && it !in PLACEHOLDER_ARTISTS }
            .toSet()
    }

    /**
     * 歌手是否命中：任一本地歌手与任一候选歌手相等，或一方包含另一方且短边>=2
     * （周杰伦 vs 周杰伦JayChou）。同名不同歌手（want 有值、候选全对不上）返回 false 拦串歌。
     */
    fun artistMatches(want: Set<String>, candidateRaw: String?): Boolean {
        if (want.isEmpty()) return true
        val got = artistKeys(candidateRaw)
        if (got.isEmpty()) return false
        return want.any { w -> got.any { g -> g == w || (minOf(g.length, w.length) >= 2 && (g.contains(w) || w.contains(g))) } }
    }

    /**
     * 标题相似度（0..1）。normalize 后：
     * - 完全相等 -> 1.0（精确命中，最高优先）
     * - 一方包含另一方且长度比 >=0.75 -> 0.75~0.9（副标题/尾缀差异，常见于文件名带 (Live) 没清干净的）
     * - 编辑距离归一 -> 剩余
     * 低于 [TITLE_FUZZY_MIN] 视为不匹配（宁可搜不到，也别把名字差很多的歌张冠李戴）。
     */
    const val TITLE_FUZZY_MIN = 0.82

    fun titleSimilarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        val (long, short) = if (a.length >= b.length) a to b else b to a
        if (long.contains(short)) {
            val ratio = short.length.toDouble() / long.length
            if (ratio >= 0.75) return 0.75 + (ratio - 0.75)
            // 歌名后多几个字（未知后缀没被词表剥掉）：前缀相同且多出<=4字算模糊命中，
            // 只给 65 分档，必须再靠歌手(+60)佐证才过线；精确候选在列表里时仍优先。
            if (short.length >= 2 && long.startsWith(short) && long.length - short.length <= 4) return 0.82
            return 0.0
        }
        // 长度差太大直接否，省得编辑距离误合
        if (long.length - short.length > maxOf(4, (long.length * 0.3).toInt())) return 0.0
        return 1.0 - (levenshtein(a, b).toDouble() / long.length)
    }

    /** 标题是否算命中：精确或相似度达标 */
    fun titleMatches(want: String, got: String): Boolean =
        titleSimilarity(want, got) >= TITLE_FUZZY_MIN

    /**
     * 统一标题打分：精确命中 100，模糊达标 65，否则 0（不匹配）。
     * 模糊命中需要歌手匹配（+60）或时长接近（最高 +50）来佐证才能越过各家 MATCH_MIN_SCORE，
     * 避免「歌名相近但其实是另一首」被误命中。
     */
    fun scoreTitleMatch(wantT: String, gotT: String): Int = when {
        wantT.isEmpty() || gotT.isEmpty() -> 0
        wantT == gotT -> 100
        titleMatches(wantT, gotT) -> 65
        else -> 0
    }

    /** 标准 Levenshtein 编辑距离（滚动数组，长度都已被 cleanTitle 收敛，量级小） */
    private fun levenshtein(x: String, y: String): Int {
        val n = x.length; val m = y.length
        if (n == 0) return m
        if (m == 0) return n
        var prev = IntArray(m + 1) { it }
        var curr = IntArray(m + 1)
        for (i in 1..n) {
            curr[0] = i
            for (j in 1..m) {
                val cost = if (x[i - 1] == y[j - 1]) 0 else 1
                curr[j] = minOf(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = curr; curr = t
        }
        return prev[m]
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val v = optString(key, "")
        return v.ifBlank { null }
    }
}
