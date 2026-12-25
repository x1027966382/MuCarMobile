package com.mucar.player.data.online

import com.mucar.player.data.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * 在线导入 MusicFree 插件的下载。
 *
 * 只负责把 URL 内容安全地拉下来：仅 http/https、超时各 10s、
 * 响应上限 4MB、UTF-8 解码。下载后必须再走 PluginStore.initialize
 * 验证并经用户确认才保存（见设置页在线导入弹窗），这里不落盘。
 * 支持订阅清单：.json 含 plugins 数组时批量展开每个插件 URL。
 * 日志只记 host，不记完整 URL（可能带 token 查询参数）与插件内容。
 */
object PluginDownload {

    private const val TAG = "插件在线导入"
    const val MAX_BYTES = 4 * 1024 * 1024
    private const val TIMEOUT_MS = 20_000

    /** 订阅清单上限：防恶意/误填清单一次拉上千个插件。 */
    const val MAX_SUBSCRIPTION_PLUGINS = 100

    /** 订阅清单一条：插件名（可空）+ 插件 URL。 */
    data class SubscriptionEntry(val name: String, val url: String)

    /**
     * 解析 MusicFree 订阅清单（纯函数）：{"plugins":[{name,url},...]}
     * 条目也兼容字符串 URL 与 srcUrl/downloadUrl/href 字段名；
     * 顶层数组同形。不是清单返回 null；是清单但无有效条目返回空列表。
     * 无效 URL 过滤、按 URL 去重、截断到上限。
     */
    fun parseSubscription(text: String): List<SubscriptionEntry>? {
        val trimmed = text.trim().removePrefix("\uFEFF").trim()
        if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return null
        val arr: org.json.JSONArray = runCatching {
            if (trimmed.startsWith("[")) {
                org.json.JSONArray(trimmed)
            } else {
                val o = org.json.JSONObject(trimmed)
                if (!o.has("plugins")) return null
                o.optJSONArray("plugins") ?: return emptyList()
            }
        }.getOrNull() ?: return null
        val out = LinkedHashMap<String, SubscriptionEntry>()
        for (i in 0 until arr.length()) {
            if (out.size >= MAX_SUBSCRIPTION_PLUGINS) break
            val obj = arr.optJSONObject(i)
            val (name, url) = if (obj != null) {
                val u = listOf("url", "srcUrl", "downloadUrl", "href")
                    .firstNotNullOfOrNull { k ->
                        obj.optString(k).takeIf { it.isNotBlank() }
                    }.orEmpty()
                obj.optString("name") to u
            } else {
                "" to arr.optString(i)
            }
            val clean = url.trim()
            if (clean.isBlank() || validateUrl(clean) != null) continue
            out.putIfAbsent(clean, SubscriptionEntry(name.trim(), clean))
        }
        return out.values.toList()
    }

    /** URL 校验：合法返回 null，否则返回可读错误原因。 */
    fun validateUrl(raw: String): String? {
        val url = raw.trim()
        if (url.isEmpty()) return "请输入插件链接"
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
                throw IllegalStateException("插件文件过大（超过 ${maxBytes / 1024 / 1024}MB 上限）")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    /**
     * 下载插件内容（UTF-8）。失败抛 IllegalStateException，
     * message 为可直接展示给用户的原因。
     */
    suspend fun fetch(rawUrl: String): String {
        // 代理站首连常超时/重置，网络类失败重试一次（HTTP 状态不重试）
        return try {
            fetchOnce(rawUrl)
        } catch (e: IllegalStateException) {
            if (e.message?.startsWith("网络请求失败") == true ||
                e.message?.startsWith("下载中断") == true
            ) {
                AppLog.w(TAG, "下载重试 host=${hostOf(rawUrl)}")
                fetchOnce(rawUrl)
            } else {
                throw e
            }
        }
    }

    private suspend fun fetchOnce(rawUrl: String): String =
        withContext(Dispatchers.IO) {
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
            // 代理站（gh-proxy 等）对陌生 UA 限流/拦截，用浏览器 UA
            conn.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36",
            )
            conn.setRequestProperty("Accept", "text/plain, application/javascript, */*")
            val code = try {
                conn.responseCode
            } catch (e: Exception) {
                AppLog.w(TAG, "下载失败 host=$host ${e.javaClass.simpleName}")
                throw IllegalStateException(
                    "网络请求失败：${e.javaClass.simpleName} " +
                        (e.message ?: "请检查网络"),
                )
            }
            if (code !in 200..299) {
                AppLog.w(TAG, "下载失败 host=$host HTTP $code")
                throw IllegalStateException("服务器返回 HTTP $code")
            }
            if (conn.contentLengthLong > MAX_BYTES) {
                throw IllegalStateException("插件文件过大（超过 ${MAX_BYTES / 1024 / 1024}MB 上限）")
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

    /** 一次批量获取的结果：成功拉到的插件文本（待 initialize 验证）。 */
    data class Fetched(val url: String, val text: String)

    /**
     * 批量获取插件文本：输入可为单个插件 URL 或订阅清单 URL；
     * 拉到订阅清单（plugins 数组）时展开其中每个插件 URL 再拉取
     * （只展开一层，清单里再套清单按普通插件文本处理、验证时报错）。
     * 并发上限 4；单个失败记入 failures（host to 原因），不中断其余。
     */
    suspend fun fetchAll(
        urls: List<String>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Pair<List<Fetched>, List<Pair<String, String>>> {
        val result = fetchAllDetailed(urls, onProgress)
        return result.fetched to result.failures
    }

    /** fetchAll 详细结果：额外给出被识别为订阅清单的输入 URL。 */
    data class FetchAllResult(
        val fetched: List<Fetched>,
        val failures: List<Pair<String, String>>,
        /** 输入中拉到订阅清单（plugins 数组）的 URL，供保存为订阅源 */
        val manifestUrls: List<String>,
    )

    suspend fun fetchAllDetailed(
        urls: List<String>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): FetchAllResult {
        val failures = mutableListOf<Pair<String, String>>()
        val fetched = mutableListOf<Fetched>()
        val manifestUrls = mutableListOf<String>()
        val seen = mutableSetOf<String>()
        var queue = urls.map { it.trim() }.filter { it.isNotEmpty() && seen.add(it) }
        var done = 0
        var total = queue.size
        var expand = true
        while (queue.isNotEmpty()) {
            val batch = queue
            queue = emptyList()
            val results = coroutineScope {
                val semaphore = Semaphore(4)
                batch.map { url ->
                    async {
                        semaphore.withPermit {
                            val r = try {
                                Result.success(Fetched(url, fetch(url)))
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Throwable) {
                                Result.failure(e)
                            }
                            synchronized(this@PluginDownload) {
                                done++
                                onProgress(done, total)
                            }
                            url to r
                        }
                    }
                }.awaitAll()
            }
            val next = mutableListOf<String>()
            for ((url, r) in results) {
                r.onSuccess { f ->
                    val sub = if (expand) parseSubscription(f.text) else null
                    when {
                        sub == null -> fetched += f
                        sub.isEmpty() -> failures += hostOf(url).ifBlank { url } to
                            "订阅清单里没有有效的插件链接"
                        else -> {
                            manifestUrls += url
                            sub.forEach { e ->
                                if (seen.add(e.url)) next += e.url
                            }
                        }
                    }
                }.onFailure { e ->
                    failures += hostOf(url).ifBlank { url } to
                        (e.message ?: "获取失败").take(80)
                }
            }
            if (next.isNotEmpty()) {
                total += next.size
                onProgress(done, total)
                queue = next
            }
            expand = false
        }
        return FetchAllResult(fetched, failures, manifestUrls)
    }
}
