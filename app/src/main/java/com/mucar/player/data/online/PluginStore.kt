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
    private const val HTTP_TIMEOUT_MS = 8_000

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
    internal const val GATE_WAIT_PRIORITY_MS = 4_000L

    /**
     * 导入校验排队上限：导入是用户主动操作且全局串行（见 [importMutex]），
     * 走优先通道借 1 个预留名额、长排队等慢实例释放；后台通道只剩
     * 2 个名额 + 800ms 快跳，订阅整批导入会被预热/补全堵到全报繁忙。
     */
    internal const val GATE_WAIT_IMPORT_MS = 15_000L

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

    /** 同步 HTTP：返回真实状态码，5xx/网络异常自动重试（共 3 次请求） */
    internal fun httpRequest(json: String): HttpResponse = runCatching {
        val o = JSONObject(json)
        val url = o.optString("url")
        if (url.isBlank()) return@runCatching HttpResponse(0, "")
        val opt = o.optJSONObject("options") ?: JSONObject()
        val method = opt.optString("method", "GET").uppercase()

        var lastCode = 0
        var lastBody = ""
        var lastHeaders: Map<String, String> = emptyMap()
        val maxAttempts = 3
        for (attempt in 1..maxAttempts) {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.requestMethod = method
                conn.connectTimeout = HTTP_TIMEOUT_MS
                conn.readTimeout = HTTP_TIMEOUT_MS
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "MuMusic")
                opt.optJSONObject("headers")?.let { h ->
                    h.keys().forEach { k -> conn.setRequestProperty(k, h.optString(k)) }
                }
                val body = opt.optString("body", "")
                if (body.isNotBlank() && method !in listOf("GET", "HEAD")) {
                    conn.doOutput = true
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = conn.responseCode
                val bytes = if (code in 200..299) {
                    conn.inputStream.use { it.readBytes() }
                } else {
                    conn.errorStream?.use { it.readBytes() } ?: ByteArray(0)
                }
                lastCode = code
                lastBody = if (bytes.isEmpty()) "" else String(bytes, Charsets.UTF_8)
                lastHeaders = conn.headerFields.entries
                    .filter { it.key != null }
                    .associate { it.key.lowercase() to it.value.joinToString(",") }
                conn.disconnect()
                if (code !in 500..599 || attempt == maxAttempts) break
            } catch (t: Throwable) {
                lastCode = 0
                lastBody = ""
                if (attempt == maxAttempts) break
            }
        }
        // 日志脱敏：插件请求 URL 常带 key/token 查询参数，调试日志会被复制外发
        val safeUrl = url.replace(
            Regex("(?i)([?&](?:key|token|secret|password|auth|sign|signature)=)[^&]*"),
            "$1***",
        )
        // 日志节流：插件每次求值狂刷同一配置 URL 会淹没诊断日志
        val suppressed = requestLogThrottle.check(
            safeUrl.substringBefore('?'), System.currentTimeMillis(),
        )
        if (suppressed >= 0) {
            AppLog.w(
                TAG,
                "插件请求 $safeUrl -> HTTP $lastCode(${if (lastCode in 500..599) "服务端故障，已重试" else "正常"})" +
                    if (suppressed > 0) "（60秒内同URL已省略 $suppressed 次）" else "",
            )
        }
        HttpResponse(lastCode, lastBody, lastHeaders)
    }.getOrDefault(HttpResponse(0, ""))
}
