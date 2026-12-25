package com.mucar.player.data.online

import android.content.Context
import com.mucar.player.data.Prefs
import com.mucar.player.data.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * 歌曲评论（MusicFree 插件 getMusicComments 优先，其余 QQ音乐 + 网易云 + 酷狗音乐）。
 *
 * ## 3.4.7 为什么重写
 * 3.4.6 把评论写死成 QQ + 网易云两路；加酷狗后如果继续堆分支会很脆。现在：
 * - 曲目 id 统一存在 OnlineStore.Result.hitIds（qq/ne/kg/kw），缓存优先复用；
 * - 缺 id 的来源**并发**搜索，各自带短超时，网络故障按平台熔断；
 * - 评论按来源**并发**请求，任一平台失败不影响其它平台，合并去重并标注来源；
 * - 新增平台只要实现 [OnlineSource.comments] 并注册，评论页自动多一路。
 *
 * 酷我音乐评论端点实测 403/404 且新接口要 Secret，本版不提供评论。
 *
 * ## 使用边界
 * - 只在联网时加载，不落盘：评论是第三方 UGC。命中的曲目 id 属于元数据，可落盘复用。
 * - 只把「歌名 + 歌手」发出去搜索，不上传音频、账号或设备信息。
 * - 非官方公开接口，拿不到就整块降级，绝不影响播放。
 */
object CommentStore {

    const val PAGE_SIZE = 25
    private const val CONNECT_TIMEOUT = 6_000
    private const val READ_TIMEOUT = 8_000

    private data class PlatformResult(
        val name: String,
        val page: QqStore.CommentPage,
    )

    data class Outcome(
        val songId: Long,
        val page: Int,
        val hot: List<QqStore.CommentItem> = emptyList(),
        val latest: List<QqStore.CommentItem> = emptyList(),
        val total: Int = 0,
        val hasMore: Boolean = false,
        val fromNetwork: Boolean = false,
        val ok: Boolean = false,
        val note: String = "",
        /** 命中的曲目名，给评论页显示「已匹配到：xxx」 */
        val hitTitle: String = "",
        val hitArtist: String = "",
        /** 命中曲目 id 的来源：cache / search / query */
        val resolvedBy: String = "",
        /** 本次实际使用的检索词，供「改歌名·歌手」输入框回显 */
        val queryTitle: String = "",
        val queryArtist: String = "",
        /** 解析曲目失败的原因（区别于评论接口失败） */
        val resolveNote: String = "",
        /** 本次成功返回评论的平台，UI 展示来源 */
        val sources: String = "",
    )

    /** 头像字节只做进程内短时缓存（不落盘），上限 80 张，超了整体清掉 */
    private val avatarCache = ConcurrentHashMap<String, ByteArray>()

    suspend fun load(
        context: Context,
        song: Song,
        page: Int = 0,
        queryTitle: String? = null,
        queryArtist: String? = null,
    ): Outcome = withContext(Dispatchers.IO) {
        if (!Prefs.onlineEnabled) {
            return@withContext Outcome(song.id, page, note = "在线补全已关闭，评论需要联网")
        }

        // MusicFree 在线曲目且来源插件声明 getMusicComments：优先走插件评论
        // （原曲目评论最准）；用户手动改词时走四源匹配。插件无评论时回落四源。
        val editedEarly = !queryTitle.isNullOrBlank() || !queryArtist.isNullOrBlank()
        if (!editedEarly && Prefs.pluginEnabled) {
            val ref = OnlineTrack.refOf(song)
            val meta = ref?.mfScriptId?.takeIf { it.isNotBlank() }
                ?.let { PluginCatalog.pluginById(it) }
            if (ref != null && meta != null && "getMusicComments" in meta.actions &&
                ref.mfItemJson.isNotBlank()
            ) {
                val cp = runCatching {
                    PluginCatalog.comments(meta, ref.mfItemJson, page + 1)
                }.getOrNull()
                if (cp != null && cp.comments.isNotEmpty()) {
                    return@withContext Outcome(
                        songId = song.id,
                        page = page,
                        latest = cp.comments,
                        total = cp.comments.size,
                        hasMore = !cp.isEnd,
                        fromNetwork = true,
                        ok = true,
                        hitTitle = song.title,
                        hitArtist = song.artist,
                        resolvedBy = "plugin",
                        queryTitle = song.title,
                        queryArtist = song.artist,
                        sources = meta.name,
                    )
                }
            }
        }

        val qt = queryTitle?.trim().orEmpty()
        val qa = queryArtist?.trim().orEmpty()
        val edited = qt.isNotBlank() || qa.isNotBlank()
        val usedTitle = qt.ifBlank { song.title }
        val usedArtist = qa.ifBlank { song.artist }

        val cached = if (edited && page == 0) null else {
            runCatching { OnlineStore.cached(context, song.id) }.getOrNull()
        }
        val ids = LinkedHashMap(cached?.hitIds ?: emptyMap())
        val hits = LinkedHashMap<String, SourceHit>()
        ids.forEach { (sid, rid) ->
            SourceRegistry.all.firstOrNull { it.id == sid }?.let { src ->
                hits[sid] = SourceHit(
                    source = sid, label = src.label, id = rid,
                    title = "", artist = "",
                )
            }
        }

        var hitTitle = ""
        var hitArtist = ""
        val resolvedBy = mutableListOf<String>()
        val resolveNotes = mutableListOf<String>()
        if (cached != null && ids.isNotEmpty()) resolvedBy += "cache"

        // 缺 id 的来源并发解析（手动改词时会重新解析全部来源）
        val missing = SourceRegistry.all.filter { ids[it.id].isNullOrBlank() }
        if (missing.isNotEmpty()) {
            val outcomes: Map<String, SourceOutcome> = coroutineScope {
                missing.map { src ->
                    async { src.id to guardedResolve(src, song, usedTitle, usedArtist) }
                }.associate { it.await() }
            }
            outcomes.forEach { (sid, out) ->
                val h = out.hit
                if (h != null) {
                    ids[sid] = h.id
                    hits[sid] = h
                    if (hitTitle.isBlank()) {
                        hitTitle = h.title
                        hitArtist = h.artist
                    }
                    resolvedBy += if (edited) "query" else "search"
                } else if (out.note.isNotBlank()) {
                    resolveNotes += "${SourceRegistry.labelOf(sid)}：${out.note}"
                }
            }
            if (ids.isNotEmpty()) {
                if (edited && page == 0) {
                    OnlineStore.saveHitIdsExact(context, song.id, ids)
                } else {
                    OnlineStore.saveHitIds(context, song.id, ids)
                }
            }
        }

        if (hits.isEmpty()) {
            val reason = resolveNotes.joinToString("；").ifBlank { "所有平台都没有匹配到曲目" }
            com.mucar.player.data.AppLog.w(
                "评论",
                "未解析到曲目 id resolveNote=$reason 词=\"$usedTitle|$usedArtist\"",
            )
            return@withContext Outcome(
                song.id, page,
                note = "没匹配到曲目：$reason。可点'改歌名·歌手'换检索词重试",
                queryTitle = usedTitle,
                queryArtist = usedArtist,
                resolveNote = reason,
            )
        }
        com.mucar.player.data.AppLog.i(
            "评论",
            "ids=${ids.entries.joinToString(",") { "${it.key}:${it.value}" }} " +
                "via=${resolvedBy.distinct().joinToString("+")} page=$page",
        )

        // 3.4.8：评论请求只看平台是否支持评论，不再被「搜索熔断」误杀。
        // 搜索端点（QQ shc / client_search）与评论端点（fcg_global_comment）是两套，
        // 搜索超时被熔断时评论接口往往仍然可用；旧逻辑用 isCooling 跳过评论，
        // 导致 QQ/网易一进冷却评论页就只剩酷狗，酷狗再偶发失败就整块全空。
        val commentHits = hits.filter { (sid, _) ->
            val src = SourceRegistry.all.firstOrNull { it.id == sid }
            src != null && src.supportsComments
        }
        var successes: List<PlatformResult> = coroutineScope {
            commentHits.map { (sid, h) ->
                val src = SourceRegistry.all.firstOrNull { it.id == sid }
                    ?: return@map null
                async {
                    val p = withTimeoutOrNull(SourceRegistry.FETCH_TIMEOUT_MS) {
                        try {
                            src.comments(h, page, PAGE_SIZE)
                        } catch (t: Throwable) {
                            if (t is CancellationException) throw t
                            null
                        }
                    }
                    if (p == null) {
                        com.mucar.player.data.AppLog.w("评论", "${src.label}评论接口失败 id=${h.id} page=$page")
                        null
                    } else {
                        PlatformResult(src.label, p)
                    }
                }
            }.mapNotNull { it?.await() }
        }

        // 3.4.8 兜底：所有支持的平台都失败时，对处于冷却中的平台豁免一次冷却，
        // 重新解析 id + 取评论。解决「QQ/网易因搜索抖动被熔断 → 只剩酷狗 → 酷狗偶发失败 → 整块全空」。
        // 只重试被冷却且本轮没拿到评论的平台，成本上限 1 次，不影响正常路径。
        if (successes.isEmpty()) {
            val cooled = SourceRegistry.all.filter { src ->
                src.supportsComments && SourceRegistry.isCooling(src.id) &&
                    successes.none { it.name == src.label }
            }
            if (cooled.isNotEmpty()) {
                com.mucar.player.data.AppLog.i(
                    "评论",
                    "全部失败，豁免冷却重试：${cooled.joinToString(",") { "${it.label}(${SourceRegistry.coolingMinutes(it.id)}分)" }} page=$page",
                )
                val rescued = coroutineScope {
                    cooled.map { src ->
                        async {
                            val out = guardedResolve(
                                src, song, usedTitle, usedArtist, ignoreCooling = true,
                            )
                            val h = out.hit
                            if (h == null || out.failed) return@async null
                            ids[src.id] = h.id
                            hits[src.id] = h
                            val p = withTimeoutOrNull(SourceRegistry.FETCH_TIMEOUT_MS) {
                                try {
                                    src.comments(h, page, PAGE_SIZE)
                                } catch (t: Throwable) {
                                    if (t is CancellationException) throw t
                                    null
                                }
                            }
                            p?.let { PlatformResult(src.label, it) }
                        }
                    }.mapNotNull { it.await() }
                }
                if (rescued.isNotEmpty()) {
                    successes = rescued
                    if (ids.isNotEmpty()) OnlineStore.saveHitIds(context, song.id, ids)
                }
            }
        }

        // 只统计「支持评论但本次失败」的平台，不支持评论的（酷我）不再计入失败提示
        val failed = commentHits.keys.filter { sid ->
            successes.none { it.name == SourceRegistry.labelOf(sid) }
        }.map { SourceRegistry.labelOf(it) }

        if (successes.isEmpty()) {
            com.mucar.player.data.AppLog.w("评论", "所有平台评论均失败 page=$page")
            return@withContext Outcome(
                song.id, page,
                note = "评论暂时取不到(平台接口可能限流或改版)，稍后下拉刷新",
                hitTitle = hitTitle, hitArtist = hitArtist,
                resolvedBy = resolvedBy.distinct().joinToString("+"),
                queryTitle = usedTitle, queryArtist = usedArtist,
                resolveNote = resolveNotes.joinToString("；"),
            )
        }

        val sources = successes.joinToString(" + ") { it.name }
        val hot = if (page == 0) {
            successes.flatMap { it.page.hot }
                .distinctBy { it.id }
                .sortedByDescending { it.likeCount }
                .take(PAGE_SIZE * 2)
        } else {
            emptyList()
        }
        val latest = successes.flatMap { it.page.latest }
            .distinctBy { it.id }
            .sortedByDescending { it.timeSec }
        val total = successes.sumOf { it.page.total }
        val hasMore = successes.any { it.page.hasMore }
        val notes = mutableListOf<String>()
        if (failed.isNotEmpty()) notes += "已显示 $sources；${failed.joinToString("、")} 暂时取不到"
        if (resolveNotes.isNotEmpty()) notes += resolveNotes.joinToString("；")
        if (page == 0 && hot.isEmpty() && latest.isEmpty()) notes += "这首歌暂时还没有评论"
        if (page > 0 && latest.isEmpty()) notes += "没有更多评论了"

        com.mucar.player.data.AppLog.i(
            "评论",
            "page=$page 来源=$sources 热评=${hot.size} 最新=${latest.size} 总数=$total",
        )
        Outcome(
            songId = song.id,
            page = page,
            hot = hot,
            latest = latest,
            total = total,
            hasMore = hasMore,
            fromNetwork = true,
            ok = true,
            note = notes.joinToString("；").trim('；', ' '),
            hitTitle = hitTitle,
            hitArtist = hitArtist,
            resolvedBy = resolvedBy.distinct().joinToString("+"),
            queryTitle = usedTitle,
            queryArtist = usedArtist,
            resolveNote = resolveNotes.joinToString("；"),
            sources = sources,
        )
    }

    /**
     * 解析曲目 id 的单来源包装：冷却跳过 → 短超时 → 网络故障熔断。
     * [ignoreCooling] 供 3.4.8 兜底用：评论整块要空时豁免一次冷却重新解析，
     * 让刚恢复的 QQ/网易有机会补上 id（搜索端点与评论端点独立）。
     */
    private suspend fun guardedResolve(
        src: OnlineSource,
        song: Song,
        title: String,
        artist: String,
        ignoreCooling: Boolean = false,
    ): SourceOutcome {
        if (!ignoreCooling && SourceRegistry.isCooling(src.id)) {
            return SourceOutcome(note = "冷却中(${SourceRegistry.coolingMinutes(src.id)} 分钟)")
        }
        val r = withTimeoutOrNull(SourceRegistry.SEARCH_TIMEOUT_MS) {
            try {
                src.search(song, queryTitle = title, queryArtist = artist)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                SourceOutcome(note = "搜索异常", failed = true)
            }
        }
        if (r == null) {
            SourceRegistry.markFailed(src.id)
            return SourceOutcome(note = "搜索超时", failed = true)
        }
        if (r.failed) SourceRegistry.markFailed(src.id) else SourceRegistry.markSuccess(src.id)
        return r
    }

    /**
     * 评论头像。第三方返回的 avatar 可能是 http://，Android 9+ 默认禁止明文流量，
     * 这里统一换成 https:// 再下载；失败时 UI 回退到昵称首字圆形占位。
     */
    suspend fun avatarBytes(url: String?): ByteArray? = withContext(Dispatchers.IO) {
        if (url.isNullOrBlank()) return@withContext null
        val safe = url.replaceFirst("http://", "https://")
        avatarCache[safe]?.let { return@withContext it }
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(safe).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT
                readTimeout = READ_TIMEOUT
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "MuCar/3.4.17 (local music player; android)")
                setRequestProperty("Accept", "image/*,*/*")
            }
            if (conn.responseCode !in 200..299) return@withContext null
            val bytes = conn.inputStream.use { it.readBytes() }
            if (bytes.isEmpty() || bytes.size > 200_000) return@withContext null
            if (avatarCache.size > 40) avatarCache.clear()
            avatarCache[safe] = bytes
            bytes
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }
}
