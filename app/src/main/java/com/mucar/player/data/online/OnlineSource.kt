package com.mucar.player.data.online

import android.os.SystemClock
import com.mucar.player.data.Prefs
import com.mucar.player.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * 3.4.7：在线补全的「可插拔来源」契约。
 *
 * 之前 QQ / 网易两套 Store 各有各的 SongHit / SearchOutcome，OnlineStore 里写死了
 * 两次搜索 + 两条固定链路，加第三个平台就要改一堆分支。现在统一成 [OnlineSource]：
 * 每个平台自己负责 search / lyric / cover / comments，OnlineStore 只按优先级编排。
 *
 * 新增平台只需：实现接口 → 加进 [SourceRegistry.all]，补全与评论会自动接入。
 *
 * ## 使用边界
 * 全部为非官方公开接口，只取元数据（歌词 / 封面 / 评论 / 年份），
 * 不取播放地址、不登录、不高频抓取；失败一律降级，绝不影响播放。
 */
object SourceIds {
    const val QQ = "qq"
    const val NETEASE = "ne"
    const val KUGOU = "kg"
    const val KUWO = "kw"
}

/** 统一命中结果。id 用字符串是为了同时容纳数字 id（QQ/网易/酷我）和混合 id（酷狗 hash）。 */
data class SourceHit(
    val source: String,
    val label: String,
    val id: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long = 0L,
    /** 统一为毫秒时间戳；没有则 0 */
    val publishTime: Long = 0L,
    /** 搜索阶段就能直接拿到的封面 URL；为空表示该源需要再查一次详情 */
    val coverUrl: String? = null,
    /** 平台私有附加参数（QQ 的 mid / 酷狗的 FileHash 等） */
    val extra: String = "",
    /** 第二个附加参数（QQ 的 albumMid，用于拼封面） */
    val extra2: String = "",
    /** 3.4.18：平台歌手 id（QQ singermid / 网易 artistId），用于查歌手信息 */
    val artistId: String = "",
    /** 3.4.18：平台专辑 id（QQ albummid / 网易 albumId），用于查专辑信息 */
    val albumId: String = "",
    val score: Int = 0,
    /** MusicFree 插件命中：脚本 id + 原始 item JSON（getMediaSource 原样回传） */
    val mfScriptId: String = "",
    val mfItemJson: String = "",
)

data class SourceOutcome(
    val hit: SourceHit? = null,
    val note: String = "",
    val score: Int = 0,
    /** true = 网络/接口故障（超时、5xx、异常），会触发平台级熔断；「没搜到」不算故障 */
    val failed: Boolean = false,
)

interface OnlineSource {
    val id: String
    val label: String
    /** 数值越小越优先；歌词与封面各自有编排顺序，见 OnlineStore */
    val priority: Int

    suspend fun search(song: Song, queryTitle: String? = null, queryArtist: String? = null): SourceOutcome

    /** 返回标准 LRC 文本；没有歌词或接口失败返回 null */
    suspend fun lyric(hit: SourceHit): String?

    /** 返回可直接下载的封面 URL；没有则返回 null */
    suspend fun cover(hit: SourceHit): String?

    /**
     * 3.4.8：该平台是否提供评论。false 的来源在 CommentStore 里直接跳过，不发请求、
     * 不记「评论接口失败」日志，也不计入失败列表。酷我评论端点实测 403/404，故为 false。
     */
    val supportsComments: Boolean get() = true

    /** 返回统一结构的评论页；平台不支持评论时返回 null */
    suspend fun comments(hit: SourceHit, page: Int, pageSize: Int): QqStore.CommentPage?

    // ---------- 3.4.19：网络关键词搜索（对齐 LX musicSearch） ----------

    /**
     * 按关键词搜索网络歌曲（对齐 LX 各平台 musicSearch）。
     * [keyword] 搜索词；[page] 页码（从 1 开始）；[limit] 每页条数。
     * 返回匹配的多个结果（不像 [search] 只返回单个最佳匹配）。
     * 默认返回空列表（平台未实现），由上层降级。
     */
    open suspend fun keywordSearch(keyword: String, page: Int = 1, limit: Int = 20): List<SourceHit> = emptyList()

    // ---------- 3.4.18：歌手 / 专辑 信息（默认降级，平台按需实现） ----------

    /**
     * 查询歌手信息。默认返回 null（平台未实现或不支持），由上层降级到其他来源。
     * [artistId] 是平台歌手 id，[name] 是歌手名（兜底匹配用）。
     */
    open suspend fun artistInfo(artistId: String, name: String): ArtistInfo? = null

    /**
     * 查询专辑信息。默认返回 null（平台未实现或不支持），由上层降级到其他来源。
     * [albumId] 是平台专辑 id，[name] 是专辑名，[artist] 是专辑歌手。
     */
    open suspend fun albumInfo(albumId: String, name: String, artist: String): AlbumInfo? = null

    /**
     * 查询专辑歌曲列表，用于补全专辑缺失歌曲。默认返回空列表（平台未实现或不支持）。
     * [albumId] 是平台专辑 id，[name] 是专辑名，[artist] 是专辑歌手。
     */
    open suspend fun albumSongs(albumId: String, name: String, artist: String): List<AlbumSong> = emptyList()
}

object SourceRegistry {
    /** 3.4.7 P0：QQ + 网易 + 酷狗 + 酷我，按顺序接入 */
    val all: List<OnlineSource> by lazy {
        listOf(QqSource, NeteaseSource, KugouStore, KuwoStore)
    }

    private const val COOL_DOWN_MS = 10 * 60_000L
    private val coolUntil = ConcurrentHashMap<String, Long>()

    /** 单平台短超时：搜索阶段 4.5s，取歌词/封面阶段 3s */
    const val SEARCH_TIMEOUT_MS = 4_500L
    const val FETCH_TIMEOUT_MS = 3_000L

    fun isCooling(id: String): Boolean =
        (coolUntil[id] ?: 0L) > SystemClock.elapsedRealtime()

    fun coolingMinutes(id: String): Long {
        val left = (coolUntil[id] ?: 0L) - SystemClock.elapsedRealtime()
        return if (left <= 0L) 0L else (left + 59_999L) / 60_000L
    }

    fun markFailed(id: String) {
        coolUntil[id] = SystemClock.elapsedRealtime() + COOL_DOWN_MS
        com.mucar.player.data.AppLog.w(
            "在线源",
            "$id 请求故障，冷却 ${COOL_DOWN_MS / 60_000L} 分钟",
        )
    }

    fun markSuccess(id: String) {
        coolUntil.remove(id)
    }

    fun labelOf(id: String): String = all.firstOrNull { it.id == id }?.label ?: id

    /** 把缓存里的 ids JSON 还原成 Map；兼容 3.4.6 之前只存 qqid/neid 的旧缓存 */
    fun parseIds(raw: String?, legacyQq: Long = 0L, legacyNe: Long = 0L): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        if (!raw.isNullOrBlank()) {
            runCatching {
                val o = JSONObject(raw)
                o.keys().forEach { k ->
                    val v = o.optString(k, "").orEmpty()
                    if (v.isNotBlank()) out[k] = v
                }
            }
        }
        if (legacyQq > 0L && out[SourceIds.QQ] == null) out[SourceIds.QQ] = legacyQq.toString()
        if (legacyNe > 0L && out[SourceIds.NETEASE] == null) out[SourceIds.NETEASE] = legacyNe.toString()
        return out
    }

    fun idsToJson(ids: Map<String, String>): String = JSONObject().apply {
        ids.forEach { (k, v) -> if (v.isNotBlank()) put(k, v) }
    }.toString()
}

/**
 * 轻量 HTTP 客户端（酷狗 / 酷我共用）。
 * 所有请求带 UA + Referer，短超时；非 2xx 返回 null 由上层降级。
 */
object SourceHttp {
    const val UA_ANDROID =
        "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"
    const val UA_MOBILE =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36"

    suspend fun get(
        url: String,
        referer: String? = null,
        headers: Map<String, String> = emptyMap(),
        connectTimeout: Int = 3_500,
        readTimeout: Int = 3_500,
    ): String? = withContext(Dispatchers.IO) {
        if (!Prefs.onlineEnabled) return@withContext null
        val bytes = getBytes(url, referer, headers, connectTimeout, readTimeout)
        bytes?.let { String(it, Charsets.UTF_8) }
    }

    suspend fun getBytes(
        url: String,
        referer: String? = null,
        headers: Map<String, String> = emptyMap(),
        connectTimeout: Int = 3_500,
        readTimeout: Int = 3_500,
    ): ByteArray? = withContext(Dispatchers.IO) {
        if (!Prefs.onlineEnabled) return@withContext null
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                this.connectTimeout = connectTimeout
                this.readTimeout = readTimeout
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", headers["User-Agent"] ?: UA_MOBILE)
                if (referer != null) setRequestProperty("Referer", referer)
                headers.forEach { (k, v) ->
                    if (!k.equals("User-Agent", ignoreCase = true)) setRequestProperty(k, v)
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
