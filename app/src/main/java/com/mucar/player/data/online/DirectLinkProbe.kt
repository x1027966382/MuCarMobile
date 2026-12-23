package com.mucar.player.data.online

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * 直链探活（1.4.13）。
 *
 * 此前竞速「解析出 URL」就算命中：最快脚本给的直链若被 CDN 拒绝
 * （403/过期/防盗链），播放流失败换源，下一轮又命中同一脚本的其他平台，
 * 循环失败，慢一点但能播的脚本没机会。现在每路解析出 URL 后先探活，
 * 探活通过才算命中，失败记状态码并继续竞速下一路。
 */
object DirectLinkProbe {

    const val PROBE_TIMEOUT_MS = 4_000

    data class Result(
        val usable: Boolean,
        /** HTTP 状态码；0 = 网络错误/超时（无响应）。 */
        val statusCode: Int,
        val error: String = "",
        /** 响应 Content-Type（估实际音质用）；空 = 未知。 */
        val contentType: String = "",
        /** 文件总字节数（Content-Range 总长或 200 的 Content-Length）；-1 = 未知。 */
        val contentLength: Long = -1L,
    ) {
        /** 给日志/状态文案用的失败原因，如「直链不可用 HTTP 403」。 */
        fun failureReason(): String = when {
            usable -> ""
            statusCode > 0 -> "直链不可用 HTTP $statusCode"
            error.isNotBlank() -> "直链探活失败：$error"
            else -> "直链探活失败"
        }
    }

    /** 纯函数：状态码分类。200/206 可用，其余（含 403/404/5xx）不可用。 */
    fun isUsableStatus(statusCode: Int): Boolean = statusCode == 200 || statusCode == 206

    /**
     * 纯函数：从探活响应头解析文件总长。206 的 Content-Range
     * （bytes 0-1/123456）优先；200 时 Content-Length 即总长；
     * 206 的 Content-Length 只是分片长，不能用。解析不出返回 -1。
     */
    fun totalLength(statusCode: Int, contentRange: String?, contentLength: Long): Long {
        val total = contentRange
            ?.substringAfterLast('/', "")
            ?.trim()
            ?.toLongOrNull()
        if (total != null && total > 0) return total
        return if (statusCode == 200 && contentLength > 0) contentLength else -1L
    }

    /**
     * 带脚本返回的 headers 发 Range: bytes=0-1 的 GET 探活，拿到状态码
     * 立即断开，不下载正文。超时 [PROBE_TIMEOUT_MS]。
     */
    suspend fun probe(url: String, headers: Map<String, String> = emptyMap()): Result =
        withContext(Dispatchers.IO) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = PROBE_TIMEOUT_MS
                    readTimeout = PROBE_TIMEOUT_MS
                    instanceFollowRedirects = true
                    headers.forEach { (k, v) ->
                        if (!k.equals("Range", ignoreCase = true)) {
                            setRequestProperty(k, v)
                        }
                    }
                    setRequestProperty("Range", "bytes=0-1")
                }
                val code = conn.responseCode
                Result(
                    usable = isUsableStatus(code),
                    statusCode = code,
                    contentType = conn.contentType.orEmpty(),
                    contentLength = totalLength(
                        code,
                        conn.getHeaderField("Content-Range"),
                        conn.contentLengthLong,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Result(false, 0, (t.message ?: t.javaClass.simpleName).take(60))
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
}
