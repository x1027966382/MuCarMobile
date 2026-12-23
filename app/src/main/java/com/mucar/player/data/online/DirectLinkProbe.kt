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
        /** 文件头魔数识别的容器格式（FLAC/MP3/AAC…）；空 = 未识别。 */
        val format: String = "",
    ) {
        /** 给日志/状态文案用的失败原因，如「直链不可用 HTTP 403」。 */
        fun failureReason(): String = when {
            usable -> ""
            statusCode > 0 && error.isNotBlank() -> error
            statusCode > 0 -> "直链不可用 HTTP $statusCode"
            error.isNotBlank() -> "直链探活失败：$error"
            else -> "直链探活失败"
        }
    }

    /** 纯函数：状态码分类。200/206 可用，其余（含 403/404/5xx）不可用。 */
    fun isUsableStatus(statusCode: Int): Boolean = statusCode == 200 || statusCode == 206

    /**
     * 纯函数：按文件头魔数识别音频容器，识别不出返回空。
     * 真机 19:02 日志：酷我直链探活 206 通过、竞速命中，ExoPlayer 却报
     * 3003 PARSING_CONTAINER_UNSUPPORTED——旧探活只看状态码（Range 0-1），
     * 加密/伪装/HTML 错误页只要回 206 就能赢下竞速，播放必失败再换源
     * 循环。现在读文件头校验魔数，未知容器直接判不可用继续竞速。
     */
    fun sniffFormat(head: ByteArray): String {
        fun ascii(off: Int, text: String): Boolean {
            if (head.size < off + text.length) return false
            return text.indices.all { head[off + it] == text[it].code.toByte() }
        }
        fun byteAt(i: Int): Int = if (i in head.indices) head[i].toInt() and 0xFF else -1
        return when {
            ascii(0, "fLaC") -> "FLAC"
            ascii(0, "MAC ") -> "APE"
            ascii(0, "OggS") -> "OGG"
            ascii(0, "RIFF") && ascii(8, "WAVE") -> "WAV"
            ascii(0, "FORM") && (ascii(8, "AIFF") || ascii(8, "AIFC")) -> "AIFF"
            ascii(0, "DSD ") -> "DSF"
            ascii(4, "ftyp") -> "AAC" // MP4/M4A 容器
            // ASF/WMA GUID 头
            head.size >= 16 && byteAt(0) == 0x30 && byteAt(1) == 0x26 &&
                byteAt(2) == 0xB2 && byteAt(3) == 0x75 -> "WMA"
            ascii(0, "ID3") -> {
                // ID3 后可能是 MP3，也可能包着 FLAC（ExoPlayer 嗅探不到
                // ID3 后的 fLaC 会报 3003）：解析 ID3v2 大小看其后魔数，
                // 头部样本足够时以实际容器为准。
                val size = if (head.size >= 10) {
                    ((byteAt(6) and 0x7F) shl 21) or ((byteAt(7) and 0x7F) shl 14) or
                        ((byteAt(8) and 0x7F) shl 7) or (byteAt(9) and 0x7F)
                } else -1
                val off = 10 + size
                when {
                    size < 0 || off >= head.size -> "MP3"
                    ascii(off, "fLaC") -> "FLAC"
                    ascii(off, "OggS") -> "OGG"
                    else -> "MP3"
                }
            }
            // MP3 帧同步：0xFF Ex/Fx 且 layer 位非保留
            byteAt(0) == 0xFF && (byteAt(1) and 0xE6) == 0xE2 -> "MP3"
            // ADTS AAC 帧同步：0xFFF 且 layer 位为 0
            byteAt(0) == 0xFF && (byteAt(1) and 0xF6) == 0xF0 -> "AAC"
            else -> ""
        }
    }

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
     * 带脚本返回的 headers 发 Range: bytes=0-65535 的 GET 探活，
     * 只读文件头（最多 64KB，够跨过 ID3 标签看实际容器）校验魔数后断开，
     * 不下载正文。超时 [PROBE_TIMEOUT_MS]。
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
                    setRequestProperty("Range", "bytes=0-65535")
                }
                val code = conn.responseCode
                val head = if (isUsableStatus(code)) {
                    runCatching {
                        conn.inputStream.use { input ->
                            val buf = ByteArray(65_536)
                            var n = 0
                            while (n < buf.size) {
                                val r = input.read(buf, n, buf.size - n)
                                if (r <= 0) break
                                n += r
                                // 魔数在文件头，读够判定即可，别等满 64KB
                                if (n >= 4_096 && sniffFormat(buf.copyOf(n)).isNotEmpty()) break
                            }
                            buf.copyOf(n)
                        }
                    }.getOrDefault(ByteArray(0))
                } else ByteArray(0)
                val format = sniffFormat(head)
                Result(
                    // 状态码可用且容器可识别才算可用：未知容器播放必 3003
                    usable = isUsableStatus(code) && format.isNotEmpty(),
                    statusCode = code,
                    error = if (isUsableStatus(code) && format.isEmpty()) {
                        "直链容器无法识别（播放会失败），已跳过"
                    } else "",
                    contentType = conn.contentType.orEmpty(),
                    contentLength = totalLength(
                        code,
                        conn.getHeaderField("Content-Range"),
                        conn.contentLengthLong,
                    ),
                    format = format,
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
