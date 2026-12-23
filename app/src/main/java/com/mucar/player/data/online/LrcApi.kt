package com.mucar.player.data.online

import com.mucar.player.data.AppLog
import com.mucar.player.data.Prefs
import com.mucar.player.data.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * LrcAPI（HisAtri/LrcApi）自建歌词/封面服务接入。
 *
 * 接口约定（官方 README + 公开实例实测惯例）：
 * - `GET {base}/lyrics?title=&artist=&album=&path=` 返回 LRC 纯文本；
 * - `GET {base}/jsonapi?...` 返回 JSON（歌词在 lyrics/lrc 字段）；
 * - `GET {base}/cover?...` 返回封面图片字节；
 * - 鉴权：请求头 `Authorization: <key>`，服务端未设 --auth 时可不带，错 key 返回 403。
 *
 * 地址为空 = 不启用，补全链路完全走原四源。鉴权 key 只进请求头，
 * 不进 URL、不进日志（日志只记 HTTP 状态与有无结果）。
 */
object LrcApi {

    private const val CONNECT_TIMEOUT = 5_000
    private const val READ_TIMEOUT = 10_000
    private const val UA = "MuMusic (local music player; android)"

    val enabled: Boolean get() = normalizeBase(Prefs.lrcApiBase) != null

    /**
     * 归一化用户填的地址：补 scheme（无 scheme 按 http，NAS 局域网常见）、
     * 去尾斜杠、剥掉误填的 /lyrics /jsonapi /cover 后缀。非法返回 null（= 不启用）。
     */
    fun normalizeBase(raw: String?): String? {
        var s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) {
            s = "http://$s"
        }
        s = s.trimEnd('/')
        for (suffix in listOf("/lyrics", "/jsonapi", "/cover")) {
            if (s.endsWith(suffix, true)) {
                s = s.dropLast(suffix.length).trimEnd('/')
                break
            }
        }
        val url = runCatching { URL(s) }.getOrNull() ?: return null
        if (url.host.isNullOrBlank()) return null
        if (url.protocol != "http" && url.protocol != "https") return null
        return s
    }

    /** 拼接口 URL：空参数不传，值 URL 编码。endpoint = lyrics/jsonapi/cover。 */
    fun buildUrl(
        base: String,
        endpoint: String,
        title: String,
        artist: String,
        album: String,
        path: String,
    ): String {
        val params = listOf(
            "title" to title, "artist" to artist, "album" to album, "path" to path,
        ).filter { it.second.isNotBlank() }
            .joinToString("&") { "${it.first}=${enc(it.second)}" }
        return if (params.isEmpty()) "$base/$endpoint" else "$base/$endpoint?$params"
    }

    /**
     * 解析歌词响应：纯文本直接用；JSON 取 lyrics/lrc/data 字段（兼容 /jsonapi）。
     * 空/无时间轴也原样返回上层判定，这里只判空与明显错误页。
     */
    fun parseLyricsResponse(body: String?): String? {
        val text = body?.trim().orEmpty()
        if (text.isEmpty()) return null
        if (text.startsWith("{")) {
            val o = runCatching { JSONObject(text) }.getOrNull() ?: return null
            for (key in listOf("lyrics", "lrc", "data", "text")) {
                val v = o.optString(key, "").trim()
                if (v.isNotEmpty()) return v
            }
            return null
        }
        // 服务端错误页/HTML 不是歌词
        if (text.startsWith("<")) return null
        return text
    }

    private fun enc(s: String): String =
        runCatching { URLEncoder.encode(s, "UTF-8") }.getOrDefault(s)

    private fun paramsOf(song: Song): Array<String> = arrayOf(
        OnlineStore.cleanTitle(song.title, song.artist).ifBlank { song.title },
        OnlineStore.cleanArtist(song.artist),
        song.album.trim(),
        // path 只传服务端能懂的绝对路径（Navidrome 同目录映射时读同名 lrc/内嵌歌词）；
        // content:// 与相对路径传过去无意义还可能误匹配。
        song.path.trim().takeIf { it.startsWith("/") }.orEmpty(),
    )

    /** 取歌词：先 /jsonapi，失败/空再 /lyrics 纯文本。null = 没取到（上层回退四源）。 */
    suspend fun fetchLyrics(song: Song): String? {
        val base = normalizeBase(Prefs.lrcApiBase) ?: return null
        val (title, artist, album, path) = paramsOf(song)
        if (title.isBlank()) return null
        for (endpoint in listOf("jsonapi", "lyrics")) {
            val body = httpGetText(buildUrl(base, endpoint, title, artist, album, path))
            val lrc = parseLyricsResponse(body)
            if (!lrc.isNullOrBlank()) {
                AppLog.i("LrcAPI", "歌词命中 endpoint=$endpoint 行数=${lrc.lineSequence().count()}")
                return lrc
            }
        }
        AppLog.i("LrcAPI", "歌词未命中，回退四源")
        return null
    }

    /** 取封面字节 + 对应 URL（URL 不含鉴权，刷新下载时由 OnlineStore 补请求头）。 */
    suspend fun fetchCover(song: Song): Pair<ByteArray, String>? {
        val base = normalizeBase(Prefs.lrcApiBase) ?: return null
        val (title, artist, album, path) = paramsOf(song)
        if (title.isBlank() && artist.isBlank() && album.isBlank()) return null
        val url = buildUrl(base, "cover", title, artist, album, path)
        val bytes = httpGetBytes(url) ?: return null
        if (bytes.size < 1024) return null
        AppLog.i("LrcAPI", "封面命中 bytes=${bytes.size}")
        return bytes to url
    }

    /** 设置页测试连接：用一首占位歌查 /lyrics，区分通/鉴权错/连不上。 */
    suspend fun testConnection(baseRaw: String, authKey: String): Pair<Boolean, String> {
        val base = normalizeBase(baseRaw)
            ?: return false to "地址格式不对，填如 http://192.168.1.5:28883"
        return withContext(Dispatchers.IO) {
            val started = System.currentTimeMillis()
            try {
                val conn = open(buildUrl(base, "lyrics", "晴天", "周杰伦", "", ""), authKey)
                val code = conn.responseCode
                runCatching { conn.disconnect() }
                val ms = System.currentTimeMillis() - started
                when {
                    code in 200..299 -> true to "连接正常（${ms}ms）"
                    code == 403 -> false to "鉴权失败（403），检查鉴权 key"
                    code == 404 -> true to "服务可达（${ms}ms，测试歌无歌词返回 404 属正常）"
                    else -> false to "服务返回 HTTP $code"
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                false to "连不上：${t.javaClass.simpleName}，检查地址/端口/网络"
            }
        }
    }

    private fun open(url: String, authKey: String = Prefs.lrcApiAuth): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT
            readTimeout = READ_TIMEOUT
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            if (authKey.isNotBlank()) setRequestProperty("Authorization", authKey)
        }

    private suspend fun httpGetText(url: String): String? = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = open(url)
            val code = conn.responseCode
            if (code !in 200..299) {
                AppLog.w("LrcAPI", "请求失败 HTTP $code")
                return@withContext null
            }
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            AppLog.w("LrcAPI", "请求异常 ${t.javaClass.simpleName}")
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private suspend fun httpGetBytes(url: String): ByteArray? = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            conn = open(url)
            val code = conn.responseCode
            if (code !in 200..299) {
                AppLog.w("LrcAPI", "封面请求失败 HTTP $code")
                return@withContext null
            }
            conn.inputStream.use { it.readBytes() }
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            AppLog.w("LrcAPI", "封面请求异常 ${t.javaClass.simpleName}")
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }
}
