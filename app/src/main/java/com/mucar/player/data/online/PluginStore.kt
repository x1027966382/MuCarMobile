package com.mucar.player.data.online

import com.mucar.player.data.AppLog
import com.mucar.player.data.Prefs
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * MusicFree 插件的共享层：元数据、持久化、JS 实例闸门、同步 HTTP。
 *
 * 只保留 MusicFree 插件协议（借鉴 maotoumao/MusicFree 的插件协议，
 * 未复制其代码）；旧 LX 脚本记录（protocol=lx 或无 protocol 字段的
 * 旧数据）升级后保留在列表里标记「已不支持」，不执行、不崩溃，
 * 用户可在设置页删除。存储键沿用旧 jsSources/jsSourceEnabled，
 * 保证覆盖升级不丢已导入插件与开关状态。
 */
object PluginStore {

    private const val TAG = "插件"
    internal const val SCRIPT_TIMEOUT_MS = 12_000L
    // 官方安卓版 axios 默认超时 2s，插件耗时请求显式传 timeout；
    // 此前固定 8s+重试3次，慢请求把被放弃实例拖在闸门里数分钟
    private const val HTTP_TIMEOUT_MS = 2_000

    /** 每次运行收集的插件控制台日志（诊断用，最多 20 行） */
    val lastConsole = java.util.concurrent.ConcurrentLinkedQueue<String>()

    /** 插件请求日志节流：同 URL（去 query）60 秒只记一次。 */
    private val requestLogThrottle = ScriptRequestLogThrottle()

    /**
     * 全局 JS 实例闸门：竞速窗口 4 + 预热 + 插件测试 + 导入校验并发时，
     * 被硬超时放弃的实例仍在后台跑同步 HTTP，上限 6 个，超限排队快速
     * 失败，避免 native 实例无限堆积。预留 4 个名额给当前曲目竞速，
     * 后台（预热/补全/测试/导入）最多占 2 个。
     */
    internal val instanceGate = JsInstanceGate(6, reservedForPriority = 4)

    /** 后台排队上限：快速跳过，不占竞速/补全预算干等。 */
    internal const val GATE_WAIT_MS = 800L

    /** 优先通道排队上限：等被放弃的慢实例释放，头部插件必须真正执行。 */
    internal const val GATE_WAIT_PRIORITY_MS = 8_000L

    /**
     * 导入校验排队上限：导入是用户主动操作且全局串行（见 [importMutex]），
     * 走优先通道借 1 个预留名额、长排队等慢实例释放；后台通道只剩
     * 2 个名额 + 800ms 快跳，订阅整批导入会被预热/补全堵到全报繁忙。
     */
    internal const val GATE_WAIT_IMPORT_MS = 15_000L

    /**
     * 被放弃实例的闸门名额回收宽限：evaluate 超时放弃后实例仍占名额
     * 等自然结束；插件卡在永不 resolve 的 Promise/慢滴 HTTP 时名额
     * 永不释放，闸门被占满后所有竞速全报繁忙。宽限后只回收名额
     * （不 close 引擎，避开 native 并发关闭风险），实例晚结束时
     * cleanup 仍会 close，名额只回收一次。
     */
    internal const val GATE_RECLAIM_GRACE_MS = 30_000L

    /** 导入校验繁忙重试轮数（含首轮）：每轮长排队后仍繁忙才重试。 */
    internal const val IMPORT_BUSY_ATTEMPTS = 3

    /** 导入校验全局串行：订阅/多文件/在线/粘贴同时导入也不互相抢闸门。 */
    private val importMutex = Mutex()

    /** 插件声明的 userVariables 一项（设置页填写 UI 用）。 */
    data class UserVariable(
        val key: String,
        val name: String = "",
        val hint: String = "",
    )

    /** 已导入的插件元信息（旧 LX 记录 protocol=lx，[supported]=false）。 */
    data class Meta(
        val id: String,
        val name: String,
        val version: String,
        val author: String,
        val description: String,
        val content: String,
        val enabled: Boolean = true,
        /** 插件内容 SHA-256，用于校验完整性 / 检测篡改 */
        val sha256: String = "",
        /** 插件优先级（0=最高），竞速按此排序 */
        val priority: Int = 0,
        /** 来源键（MusicFree 为 mf:<platform>，单插件一个） */
        val sources: List<String> = emptyList(),
        /** 插件声明的能力（search/musicUrl/lyric/getTopLists 等），能力路由用 */
        val actions: List<String> = emptyList(),
        /** 按来源键声明的音质档位；MusicFree 导入时填全档位 */
        val qualitys: Map<String, List<String>> = emptyMap(),
        /** 手动/自动关闭的来源键；竞速与搜索跳过这些 */
        val disabledPlatforms: List<String> = emptyList(),
        /** 其中被自动关闭的来源键（连续解析失败达阈值），设置页标注区分 */
        val autoDisabledPlatforms: List<String> = emptyList(),
        /** true = 来源全自动关闭后插件整体被自动关闭（手动开启恢复） */
        val autoDisabled: Boolean = false,
        /** 协议：musicfree（现行）/ lx（旧记录，已不支持） */
        val protocol: String = MusicFreeHost.PROTOCOL,
        /** env.userVariables 用户填写值 */
        val userVars: Map<String, String> = emptyMap(),
        /** 插件声明的 userVariables 定义（设置页填写 UI） */
        val userVariables: List<UserVariable> = emptyList(),
        /** 插件声明的更新地址 srcUrl（更新全部时拉取，空 = 未声明） */
        val srcUrl: String = "",
        /** 插件声明的 appVersion 要求（设置页不匹配提示用） */
        val appVersionReq: String = "",
    ) {
        /** 是否为现行支持的 MusicFree 插件（旧 LX 记录为 false）。 */
        val supported: Boolean get() = protocol == MusicFreeHost.PROTOCOL

        /** 可参与搜索/竞速/补全：支持 + 启用 + 有内容。 */
        val usable: Boolean get() = supported && enabled && content.isNotBlank()

        /** 该来源键当前是否可用（插件启用且未关）。 */
        fun platformEnabled(sourceKey: String): Boolean =
            enabled && sourceKey !in disabledPlatforms
    }

    /** 插件初始化（导入校验）结果 */
    data class InitResult(
        val ok: Boolean,
        val name: String,
        val version: String,
        val author: String,
        val description: String,
        val sources: List<String>,
        val actions: List<String> = emptyList(),
        val qualitys: Map<String, List<String>> = emptyMap(),
        val error: String = "",
        val protocol: String = MusicFreeHost.PROTOCOL,
        /** 插件声明的 userVariables 定义 */
        val userVariables: List<UserVariable> = emptyList(),
        /** 插件声明的更新地址 srcUrl */
        val srcUrl: String = "",
        /** 插件声明的 appVersion 要求 */
        val appVersionReq: String = "",
        /** 非拦截提示（appVersion 不匹配等），导入汇总展示 */
        val warning: String = "",
    )

    /** 插件调用结果（直链/歌词等文本 + 说明） */
    data class FetchResult(
        val text: String?,
        val note: String,
    )

    /** 同步 HTTP 响应：真实状态码 + 响应体（插件按 statusCode 判断成败） */
    data class HttpResponse(
        val statusCode: Int,
        val body: String,
        val headers: Map<String, String> = emptyMap(),
        /** 响应体原始字节的 Base64（webdav 二进制文件用，body 为其 UTF-8 解码） */
        val bodyBase64: String = "",
    )

    // ---------- 插件持久化 ----------

    fun all(): List<Meta> = runCatching {
        val arr = JSONArray(Prefs.pluginListJson)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Meta(
                id = o.optString("id"),
                name = o.optString("name"),
                version = o.optString("version"),
                author = o.optString("author"),
                description = o.optString("description"),
                content = o.optString("content"),
                enabled = o.optBoolean("enabled", true),
                sha256 = o.optString("sha256", ""),
                priority = o.optInt("priority", 0),
                sources = stringList(o.optJSONArray("sources")),
                actions = stringList(o.optJSONArray("actions")),
                qualitys = runCatching {
                    val qo = o.optJSONObject("qualitys") ?: JSONObject()
                    qo.keys().asSequence().associateWith { sid ->
                        stringList(qo.optJSONArray(sid))
                    }
                }.getOrDefault(emptyMap()),
                disabledPlatforms = stringList(o.optJSONArray("disabledPlatforms")),
                autoDisabledPlatforms = stringList(o.optJSONArray("autoDisabledPlatforms")),
                autoDisabled = o.optBoolean("autoDisabled", false),
                // 无 protocol 字段 = LX 时代旧数据，标记 lx 待设置页提示不支持
                protocol = o.optString("protocol", "lx").ifBlank { "lx" },
                userVars = runCatching {
                    val uo = o.optJSONObject("userVars") ?: JSONObject()
                    uo.keys().asSequence().associateWith { uo.optString(it) }
                }.getOrDefault(emptyMap()),
                userVariables = runCatching {
                    val ua = o.optJSONArray("userVariables") ?: JSONArray()
                    (0 until ua.length()).mapNotNull { j ->
                        val u = ua.optJSONObject(j) ?: return@mapNotNull null
                        val key = u.optString("key").takeIf { it.isNotBlank() }
                            ?: return@mapNotNull null
                        UserVariable(key, u.optString("name"), u.optString("hint"))
                    }
                }.getOrDefault(emptyList()),
                srcUrl = o.optString("srcUrl"),
                appVersionReq = o.optString("appVersionReq"),
            )
        }
    }.getOrDefault(emptyList())

    fun save(list: List<Meta>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject()
                    .put("id", it.id)
                    .put("name", it.name)
                    .put("version", it.version)
                    .put("author", it.author)
                    .put("description", it.description)
                    .put("content", it.content)
                    .put("enabled", it.enabled)
                    .put("sha256", it.sha256)
                    .put("priority", it.priority)
                    .put("sources", JSONArray(it.sources))
                    .put("actions", JSONArray(it.actions))
                    .put("qualitys", JSONObject().apply {
                        it.qualitys.forEach { (sid, qs) -> put(sid, JSONArray(qs)) }
                    })
                    .put("disabledPlatforms", JSONArray(it.disabledPlatforms))
                    .put("autoDisabledPlatforms", JSONArray(it.autoDisabledPlatforms))
                    .put("autoDisabled", it.autoDisabled)
                    .put("protocol", it.protocol)
                    .put("userVars", JSONObject().apply {
                        it.userVars.forEach { (k, v) -> put(k, v) }
                    })
                    .put("srcUrl", it.srcUrl)
                    .put("appVersionReq", it.appVersionReq)
                    .put("userVariables", JSONArray().apply {
                        it.userVariables.forEach { u ->
                            put(
                                JSONObject().put("key", u.key)
                                    .put("name", u.name).put("hint", u.hint),
                            )
                        }
                    }),
            )
        }
        Prefs.pluginListJson = arr.toString()
        // 同步常驻实例池：删除/内容/变量变化退役实例并清源缓存
        MusicFreeHost.onPluginsSaved(list)
    }

    private fun stringList(arr: JSONArray?): List<String> = runCatching {
        val a = arr ?: JSONArray()
        (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } }
    }.getOrDefault(emptyList())

    /** 启用且支持的插件（搜索/竞速/补全/发现的统一入口过滤）。 */
    fun usablePlugins(): List<Meta> =
        all().filter { it.usable }.sortedBy { it.priority }

    /** 计算插件内容 SHA-256（用于校验完整性） */
    fun computeSha256(content: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(content.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /**
     * 导入校验：只认 MusicFree 插件。
     * 混淆插件文本里找不到 module.exports 字面量，不能靠文本检测拒绝：
     * 除明确 LX 标记外一律执行后验 exports.platform/search/getMediaSource，
     * 执行失败/缺方法再拒绝（require 不支持的依赖会在错误里点名）。
     */
    suspend fun initialize(content: String): InitResult =
        if (ScriptProtocol.detect(content) == "lx") {
            InitResult(
                false, "未命名插件", "", "", "", emptyList(), emptyList(),
                error = "LX 脚本已不支持，仅支持 MusicFree 插件",
            )
        } else {
            // 全局串行：一批订阅逐个验，任何入口并发导入也只占 1 个实例
            importMutex.withLock { MusicFreeHost.initialize(content) }
        }

    /** 取回本次/上次运行的插件 console 日志（诊断用） */
    fun consoleLog(): List<String> = lastConsole.toList()

    // ---------- 同步 HTTP（插件 axios 模拟用） ----------

    /**
     * 单次 evaluate 的 HTTP 总预算截止（宿主闭包捕获传入，不靠线程绑定）。
     * 此前每个请求独立 8s 连接+8s 读、5xx/异常重试 3 次，单个请求最坏
     * ~48s，插件串行多请求时被放弃的实例占闸门数分钟不释放，后续竞速
     * 全报繁忙。预算到点后请求直接失败，实例尽快自然结束释放名额。
     */
    /** 距 HTTP 预算截止的剩余毫秒；deadlineNs=0 表示无预算。 */
    private fun httpRemainingMs(deadlineNs: Long): Long {
        if (deadlineNs == 0L) return Long.MAX_VALUE
        return (deadlineNs - System.nanoTime()) / 1_000_000L
    }

    /** 同步 HTTP：返回真实状态码，5xx/网络异常自动重试（共 3 次请求，受 evaluate 总预算约束） */
    internal fun httpRequest(json: String, deadlineNs: Long = 0L): HttpResponse = runCatching {
        val o = JSONObject(json)
        val url = o.optString("url")
        if (url.isBlank()) return@runCatching HttpResponse(0, "")
        val opt = o.optJSONObject("options") ?: JSONObject()
        val method = opt.optString("method", "GET").uppercase()
        // 请求体：bodyBase64 优先（webdav 二进制上传），否则 body 文本
        val bodyBase64 = opt.optString("bodyBase64", "")
        val requestBytes = if (bodyBase64.isNotBlank()) {
            runCatching { java.util.Base64.getDecoder().decode(bodyBase64) }
                .getOrDefault(ByteArray(0))
        } else {
            opt.optString("body", "").toByteArray(Charsets.UTF_8)
        }
        val requestHeaders = LinkedHashMap<String, String>()
        opt.optJSONObject("headers")?.let { h ->
            h.keys().forEach { k -> requestHeaders[k] = h.optString(k) }
        }
        val requestedTimeoutMs = opt.optLong("timeout", 0L)
            .takeIf { it > 0 } ?: HTTP_TIMEOUT_MS.toLong()
        // PROPFIND/MKCOL/MOVE/COPY 等非标准方法：HttpURLConnection
        // 在部分实现上拒绝，走原始套接字 HTTP（含重定向/分块/HTTPS 校验）
        if (method !in STANDARD_METHODS) {
            val resp = rawHttpRequest(
                url, method, requestHeaders, requestBytes,
                requestedTimeoutMs, deadlineNs, redirectsLeft = 5,
            )
            logHttpRequest(url, resp.statusCode)
            return@runCatching resp
        }

        var lastCode = 0
        var lastBody = ""
        var lastBodyBase64 = ""
        var lastHeaders: Map<String, String> = emptyMap()
        val maxAttempts = 2 // 仅网络异常重试1次，5xx 不重试（官方 axios 无自动重试）
        for (attempt in 1..maxAttempts) {
            // evaluate 总预算耗尽：不再发起/重试，插件尽快收尾释放闸门
            if (httpRemainingMs(deadlineNs) <= 300L) break
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.requestMethod = method
                val requestedMs = opt.optLong("timeout", 0L)
                    .takeIf { it > 0 } ?: HTTP_TIMEOUT_MS.toLong()
                val timeoutMs = minOf(requestedMs, httpRemainingMs(deadlineNs))
                    .coerceAtLeast(300L).toInt()
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "MuMusic")
                requestHeaders.forEach { (k, v) -> conn.setRequestProperty(k, v) }
                if (method !in listOf("GET", "HEAD") &&
                    (requestBytes.isNotEmpty() || method in listOf("PUT", "POST", "PATCH"))
                ) {
                    conn.doOutput = true
                    conn.outputStream.use { it.write(requestBytes) }
                }
                val code = conn.responseCode
                // 限量+限时读：慢滴响应 readTimeout 只管单次读间隔，
                // readBytes 无上限能把实例拖住不释放闸门
                fun readCapped(stream: java.io.InputStream?): ByteArray {
                    if (stream == null) return ByteArray(0)
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    stream.use {
                        while (true) {
                            if (httpRemainingMs(deadlineNs) <= 0L) break
                            val n = it.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            if (out.size() > 4 * 1024 * 1024) break
                        }
                    }
                    return out.toByteArray()
                }
                val bytes = if (code in 200..299) {
                    readCapped(conn.inputStream)
                } else {
                    readCapped(conn.errorStream)
                }
                lastCode = code
                lastBody = if (bytes.isEmpty()) "" else String(bytes, Charsets.UTF_8)
                lastBodyBase64 = if (bytes.isEmpty()) "" else
                    java.util.Base64.getEncoder().encodeToString(bytes)
                lastHeaders = conn.headerFields.entries
                    .filter { it.key != null }
                    .associate { it.key.lowercase() to it.value.joinToString(",") }
                conn.disconnect()
                break // 拿到响应（含5xx）即返回，不重试
            } catch (t: Throwable) {
                lastCode = 0
                lastBody = ""
                if (attempt == maxAttempts) break
            }
        }
        logHttpRequest(url, lastCode)
        HttpResponse(lastCode, lastBody, lastHeaders, lastBodyBase64)
    }.getOrDefault(HttpResponse(0, ""))

    /** HttpURLConnection 可靠支持的方法；其余（WebDAV 等）走原始套接字。 */
    private val STANDARD_METHODS =
        setOf("GET", "HEAD", "POST", "PUT", "DELETE", "OPTIONS", "PATCH")

    /** 插件请求日志：脱敏（query 密钥 + URL userinfo）+ 同 URL 节流。 */
    private fun logHttpRequest(url: String, code: Int) {
        val safeUrl = url
            .replace(Regex("(?i)^([a-z][a-z0-9+.-]*://)[^/@]*@"), "$1***@")
            .replace(
                Regex("(?i)([?&](?:key|token|secret|password|auth|sign|signature)=)[^&]*"),
                "$1***",
            )
        val suppressed = requestLogThrottle.check(
            safeUrl.substringBefore('?'), System.currentTimeMillis(),
        )
        if (suppressed >= 0) {
            AppLog.w(
                TAG,
                "插件请求 $safeUrl -> HTTP $code" +
                    if (suppressed > 0) "（60秒内同URL已省略 $suppressed 次）" else "",
            )
        }
    }

    /** 原始 HTTP 响应解析结果（纯逻辑可单测）。 */
    internal data class RawParsed(
        val statusCode: Int,
        val headers: Map<String, String>,
        val body: ByteArray,
    )

    /** 解码 chunked 传输编码（纯函数）：格式异常时返回已解出部分。 */
    internal fun decodeChunked(data: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var pos = 0
        while (pos < data.size) {
            var lineEnd = -1
            var i = pos
            while (i + 1 < data.size) {
                if (data[i] == '\r'.code.toByte() && data[i + 1] == '\n'.code.toByte()) {
                    lineEnd = i
                    break
                }
                i++
            }
            if (lineEnd < 0) break
            val sizeText = String(data, pos, lineEnd - pos, Charsets.US_ASCII)
                .substringBefore(';').trim()
            val size = sizeText.toIntOrNull(16) ?: break
            if (size <= 0) break
            val start = lineEnd + 2
            val end = minOf(start + size, data.size)
            out.write(data, start, end - start)
            pos = end + 2 // 跳过块尾 CRLF
        }
        return out.toByteArray()
    }

    /** 解析原始 HTTP 响应字节（状态行/头/chunked/gzip/content-length）。 */
    internal fun parseRawResponse(data: ByteArray): RawParsed {
        var headerEnd = -1
        var i = 0
        while (i + 3 < data.size) {
            if (data[i] == '\r'.code.toByte() && data[i + 1] == '\n'.code.toByte() &&
                data[i + 2] == '\r'.code.toByte() && data[i + 3] == '\n'.code.toByte()
            ) {
                headerEnd = i
                break
            }
            i++
        }
        if (headerEnd < 0) return RawParsed(0, emptyMap(), ByteArray(0))
        val head = String(data, 0, headerEnd, Charsets.ISO_8859_1)
        val lines = head.split("\r\n")
        val status = lines.firstOrNull()
            ?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: 0
        val headers = LinkedHashMap<String, String>()
        lines.drop(1).forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                val k = line.substring(0, idx).trim().lowercase()
                val v = line.substring(idx + 1).trim()
                headers[k] = headers[k]?.let { "$it,$v" } ?: v
            }
        }
        var body = data.copyOfRange(headerEnd + 4, data.size)
        if (headers["transfer-encoding"]?.contains("chunked", true) == true) {
            body = decodeChunked(body)
        } else {
            headers["content-length"]?.toLongOrNull()?.let { len ->
                if (body.size > len) body = body.copyOf(len.toInt())
            }
        }
        if (headers["content-encoding"]?.contains("gzip", true) == true &&
            body.isNotEmpty()
        ) {
            body = runCatching {
                java.util.zip.GZIPInputStream(body.inputStream()).use { it.readBytes() }
            }.getOrDefault(body)
        }
        return RawParsed(status, headers, body)
    }

    /**
     * 非标准方法（PROPFIND/MKCOL/MOVE/COPY 等）的原始套接字 HTTP。
     * HTTPS 做主机名校验（凭据不发给冒名服务器）；跟随重定向
     * （301/302/307/308 保留方法，303 转 GET），受 evaluate 总预算约束。
     */
    private fun rawHttpRequest(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: ByteArray,
        requestedTimeoutMs: Long,
        deadlineNs: Long,
        redirectsLeft: Int,
    ): HttpResponse {
        if (httpRemainingMs(deadlineNs) <= 300L) return HttpResponse(0, "")
        val parsed = runCatching { URL(url) }.getOrNull()
            ?: return HttpResponse(0, "")
        val isHttps = parsed.protocol.equals("https", true)
        if (!isHttps && !parsed.protocol.equals("http", true)) {
            return HttpResponse(0, "")
        }
        val port = if (parsed.port > 0) parsed.port else parsed.defaultPort
        val timeoutMs = minOf(requestedTimeoutMs, httpRemainingMs(deadlineNs))
            .coerceAtLeast(300L).toInt()
        val target = parsed.file.ifBlank { "/" }
        val requestHead = buildString {
            append(method).append(' ').append(target).append(" HTTP/1.1\r\n")
            append("Host: ").append(parsed.host)
            if (parsed.port > 0 && parsed.port != parsed.defaultPort) {
                append(':').append(parsed.port)
            }
            append("\r\n")
            append("User-Agent: MuMusic\r\n")
            append("Accept-Encoding: identity\r\n")
            append("Connection: close\r\n")
            headers.forEach { (k, v) ->
                if (k.lowercase() !in setOf(
                        "host", "content-length", "connection", "accept-encoding",
                    )
                ) {
                    append(k).append(": ").append(v).append("\r\n")
                }
            }
            if (body.isNotEmpty() || method in listOf("PUT", "POST", "PATCH", "PROPFIND")) {
                append("Content-Length: ").append(body.size).append("\r\n")
            }
            append("\r\n")
        }
        val rawBytes = runCatching {
            val socket = if (isHttps) {
                (javax.net.ssl.SSLSocketFactory.getDefault()
                    .createSocket() as javax.net.ssl.SSLSocket).apply {
                    sslParameters = sslParameters.apply {
                        endpointIdentificationAlgorithm = "HTTPS"
                    }
                }
            } else {
                java.net.Socket()
            }
            socket.use {
                it.connect(java.net.InetSocketAddress(parsed.host, port), timeoutMs)
                it.soTimeout = timeoutMs
                if (it is javax.net.ssl.SSLSocket) it.startHandshake()
                it.getOutputStream().apply {
                    write(requestHead.toByteArray(Charsets.ISO_8859_1))
                    if (body.isNotEmpty()) write(body)
                    flush()
                }
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                val input = it.getInputStream()
                while (true) {
                    if (httpRemainingMs(deadlineNs) <= 0L) break
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > 5 * 1024 * 1024) break
                }
                out.toByteArray()
            }
        }.getOrNull() ?: return HttpResponse(0, "")
        val resp = parseRawResponse(rawBytes)
        val location = resp.headers["location"]
        if (resp.statusCode in listOf(301, 302, 303, 307, 308) &&
            !location.isNullOrBlank() && redirectsLeft > 0
        ) {
            val nextUrl = runCatching { URL(parsed, location).toString() }
                .getOrNull()
            if (nextUrl != null) {
                return if (resp.statusCode == 303) {
                    rawHttpRequest(
                        nextUrl, "GET", headers, ByteArray(0),
                        requestedTimeoutMs, deadlineNs, redirectsLeft - 1,
                    )
                } else {
                    rawHttpRequest(
                        nextUrl, method, headers, body,
                        requestedTimeoutMs, deadlineNs, redirectsLeft - 1,
                    )
                }
            }
        }
        val capped = if (resp.body.size > 4 * 1024 * 1024) {
            resp.body.copyOf(4 * 1024 * 1024)
        } else {
            resp.body
        }
        return HttpResponse(
            statusCode = resp.statusCode,
            body = if (capped.isEmpty()) "" else String(capped, Charsets.UTF_8),
            headers = resp.headers,
            bodyBase64 = if (capped.isEmpty()) "" else
                java.util.Base64.getEncoder().encodeToString(capped),
        )
    }
}
