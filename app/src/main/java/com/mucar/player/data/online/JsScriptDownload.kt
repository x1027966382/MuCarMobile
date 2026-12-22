package com.mucar.player.data.online

import com.mucar.player.data.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * 在线导入 JS 音源脚本的下载（1.4.11）。
 *
 * 只负责把 URL 内容安全地拉下来：仅 http/https、超时各 10s、
 * 响应上限 2MB、UTF-8 解码。下载后必须再走 JsSourceHost.initialize
 * 验证并经用户确认才保存（见设置页在线导入弹窗），这里不落盘。
 * 日志只记 host，不记完整 URL（可能带 token 查询参数）与脚本内容。
 */
object JsScriptDownload {

    private const val TAG = "音源在线导入"
    const val MAX_BYTES = 2 * 1024 * 1024
    private const val TIMEOUT_MS = 10_000

    /** URL 校验：合法返回 null，否则返回可读错误原因。 */
    fun validateUrl(raw: String): String? {
        val url = raw.trim()
        if (url.isEmpty()) return "请输入脚本链接"
        val uri = runCatching { URI(url) }.getOrNull()
            ?: return "链接格式不正确"
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            return "只支持 http/https 链接"
        }
        if (uri.host.isNullOrBlank()) return "链接缺少域名"
        return null
    }

    /** 是否明文 http（UI 额外提示不安全）。 */
    fun isPlainHttp(raw: String): Boolean =
        runCatching { URI(raw.trim()).scheme?.lowercase() == "http" }
            .getOrDefault(false)

    /** 日志用 host（不带路径与查询参数）。 */
    fun hostOf(raw: String): String =
        runCatching { URI(raw.trim()).host.orEmpty() }.getOrDefault("")

    /** 流式读取并限长：超过 [maxBytes] 抛错。纯逻辑可单测。 */
    fun readCapped(input: java.io.InputStream, maxBytes: Int = MAX_BYTES): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(32 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalStateException("脚本文件过大（超过 ${maxBytes / 1024 / 1024}MB 上限）")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    /**
     * 下载脚本内容（UTF-8）。失败抛 IllegalStateException，
     * message 为可直接展示给用户的原因。
     */
    suspend fun fetch(rawUrl: String): String = withContext(Dispatchers.IO) {
        validateUrl(rawUrl)?.let { throw IllegalStateException(it) }
        val url = rawUrl.trim()
        val host = hostOf(url)
        val conn = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: Exception) {
            throw IllegalStateException("链接无法打开：${e.message ?: "未知错误"}")
        }
        try {
            conn.connectTimeout = TIMEOUT_MS
            conn.readTimeout = TIMEOUT_MS
            conn.instanceFollowRedirects = true
            conn.useCaches = false
            conn.setRequestProperty("User-Agent", "MuMusic")
            conn.setRequestProperty("Accept", "text/plain, application/javascript, */*")
            val code = try {
                conn.responseCode
            } catch (e: Exception) {
                AppLog.w(TAG, "下载失败 host=$host ${e.javaClass.simpleName}")
                throw IllegalStateException("网络请求失败：${e.message ?: "请检查网络"}")
            }
            if (code !in 200..299) {
                AppLog.w(TAG, "下载失败 host=$host HTTP $code")
                throw IllegalStateException("服务器返回 HTTP $code")
            }
            if (conn.contentLengthLong > MAX_BYTES) {
                throw IllegalStateException("脚本文件过大（超过 ${MAX_BYTES / 1024 / 1024}MB 上限）")
            }
            val bytes = try {
                conn.inputStream.use { readCapped(it) }
            } catch (e: IllegalStateException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "下载中断 host=$host ${e.javaClass.simpleName}")
                throw IllegalStateException("下载中断：${e.message ?: "请重试"}")
            }
            if (bytes.isEmpty()) throw IllegalStateException("下载到的内容为空")
            AppLog.i(TAG, "下载完成 host=$host ${bytes.size} 字节")
            String(bytes, Charsets.UTF_8)
        } finally {
            conn.disconnect()
        }
    }
}
