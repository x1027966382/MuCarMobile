package com.mucar.player.data.online

import android.content.Context
import com.mucar.player.data.AppLog
import com.mucar.player.data.Prefs
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.function
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 3.4.18：LX 自定义音源脚本宿主（对齐 lx-music-mobile 官方 preload 能力）。
 *
 * 脚本执行时通过 globalThis.lx 与宿主交互，本轮按官方协议把宿主能力补齐：
 *  - lx.on / lx.send 返回 Promise（脚本可能是 await lx.send(...)）
 *  - lx.request(url, opts, cb) 同步 HTTP，cb 三参 (err, resp, body)
 *  - lx.utils.buffer.from / bufToString 操作真实字节数组
 *  - lx.utils.crypto.md5 采用 encodeURIComponent 语义（LX 官方 preload 行为）
 *  - lx.utils.crypto.aesEncrypt 支持 aes-128-cbc / aes-128-ecb
 *
 * 修复要点：初始化阶段必须放行网络请求——不少音源脚本执行时会先
 * lx.request 拉远程配置，拿到后才 send('inited')。早期版本在导入校验
 * 阶段把 request 掐断，导致脚本永远拿不到配置、发不出 inited。
 *
 * 线程模型：每次调用独立建 QuickJs 实例，执行完即释放；HTTP 在宿主
 * 绑定函数里同步执行并把响应返回 JS，回调由 JS 侧触发。
 *
 * 引擎选择（1.4.10 换）：旧 taoweiji quickjs-android 的 JNI 从不调用
 * JS_ExecutePendingJob，脚本 async/await 的 Promise 续体永远不执行，
 * musicUrl 必然超时——在线歌曲能搜到却播不了。dokar3 quickjs-kt 的
 * evaluate 会推进并等待 Promise 落定，async 脚本才能真正跑完。
 */
object JsSourceHost {

    private const val TAG = "JS音源"
    internal const val SCRIPT_TIMEOUT_MS = 12_000L
    private const val HTTP_TIMEOUT_MS = 8_000

    /** 每次运行收集的脚本控制台日志（诊断用，最多 20 行） */
    val lastConsole = java.util.concurrent.ConcurrentLinkedQueue<String>()

    /** 脚本请求日志节流：同 URL（去 query）60 秒只记一次（1.4.13）。 */
    private val requestLogThrottle = ScriptRequestLogThrottle()

    /**
     * 全局 JS 实例闸门（1.4.15 闪退修复）：竞速窗口 4 + 预热 + 音源测试 +
     * 导入校验并发时，被硬超时放弃的实例仍在后台跑同步 HTTP，上限 6 个，
     * 超限排队 5s 后快速失败，避免 native 实例无限堆积。
     */
    // 预留 4 个名额给当前曲目竞速（=竞速窗口），后台（预热/补全/测试/
    // 导入）最多占 2 个，慢脚本再多也占不满头部音源的位置。
    internal val instanceGate = JsInstanceGate(6, reservedForPriority = 4)
    /** 后台排队上限：快速跳过，不占竞速/补全预算干等。 */
    internal const val GATE_WAIT_MS = 800L
    /** 优先通道排队上限：等被放弃的慢实例释放，头部音源必须真正执行。 */
    internal const val GATE_WAIT_PRIORITY_MS = 4_000L

    /** 已导入的脚本元信息 */
    data class Meta(
        val id: String,
        val name: String,
        val version: String,
        val author: String,
        val description: String,
        val content: String,
        val enabled: Boolean = true,
        /** 脚本内容 SHA-256，用于校验完整性 / 检测篡改 */
        val sha256: String = "",
        /** 音源优先级（0=最高），resolveUrl 按此排序 */
        val priority: Int = 0,
        /** 脚本 inited 声明的平台源（kw/kg/tx/wy/mg） */
        val sources: List<String> = emptyList(),
        /** 脚本 inited 声明的所有 actions（musicUrl/lyric/pic 等），用于能力路由 */
        val actions: List<String> = emptyList(),
        /** 脚本 inited 按平台源声明的音质（qualitys），下载选档用；旧脚本为空 */
        val qualitys: Map<String, List<String>> = emptyMap(),
        /** 手动/自动关闭的平台（lx）；竞速与旧解析路径跳过这些平台 */
        val disabledPlatforms: List<String> = emptyList(),
        /** 其中被自动关闭的平台（连续解析失败达阈值），设置页标注区分 */
        val autoDisabledPlatforms: List<String> = emptyList(),
        /** true = 全部平台自动关闭后音源整体被自动关闭（手动开启恢复） */
        val autoDisabled: Boolean = false,
        /** 协议：lx（默认，旧数据）/ musicfree，双协议并存 */
        val protocol: String = "lx",
        /** MusicFree env.userVariables 用户变量值（LX 为空） */
        val userVars: Map<String, String> = emptyMap(),
    ) {
        /** 该平台当前是否可用（音源启用且平台未关）。 */
        fun platformEnabled(lx: String): Boolean = enabled && lx !in disabledPlatforms
    }

    /** 脚本初始化结果 */
    data class InitResult(
        val ok: Boolean,
        val name: String,
        val version: String,
        val author: String,
        val description: String,
        val sources: List<String>,
        /** 脚本 inited 声明的所有 actions（musicUrl/lyric/pic 等） */
        val actions: List<String> = emptyList(),
        /** 脚本 inited 按平台源声明的音质（qualitys） */
        val qualitys: Map<String, List<String>> = emptyMap(),
        val error: String = "",
        /** 协议：lx / musicfree（导入时自动识别） */
        val protocol: String = "lx",
        /** MusicFree 插件声明的 userVariables key（LX 为空） */
        val userVariableKeys: List<String> = emptyList(),
    )

    /** 歌词/封面/播放地址查询结果 */
    data class FetchResult(
        val text: String?,
        val note: String,
    )

    /** 同步 HTTP 响应：真实状态码 + 响应体（脚本按 statusCode 判断成败） */
    data class HttpResponse(
        val statusCode: Int,
        val body: String,
        val headers: Map<String, String> = emptyMap(),
    )

    // ---------- 脚本持久化 ----------

    fun all(): List<Meta> = runCatching {
        val arr = JSONArray(Prefs.jsSources)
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
                sources = runCatching {
                    val arr = o.optJSONArray("sources") ?: JSONArray()
                    (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
                }.getOrDefault(emptyList()),
                actions = runCatching {
                    val arr = o.optJSONArray("actions") ?: JSONArray()
                    (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
                }.getOrDefault(emptyList()),
                qualitys = runCatching {
                    val qo = o.optJSONObject("qualitys") ?: JSONObject()
                    qo.keys().asSequence().associateWith { sid ->
                        val arr = qo.optJSONArray(sid) ?: JSONArray()
                        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { q -> q.isNotBlank() } }
                    }
                }.getOrDefault(emptyMap()),
                disabledPlatforms = runCatching {
                    val arr = o.optJSONArray("disabledPlatforms") ?: JSONArray()
                    (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
                }.getOrDefault(emptyList()),
                autoDisabledPlatforms = runCatching {
                    val arr = o.optJSONArray("autoDisabledPlatforms") ?: JSONArray()
                    (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
                }.getOrDefault(emptyList()),
                autoDisabled = o.optBoolean("autoDisabled", false),
                protocol = o.optString("protocol", "lx").ifBlank { "lx" },
                userVars = runCatching {
                    val uo = o.optJSONObject("userVars") ?: JSONObject()
                    uo.keys().asSequence().associateWith { uo.optString(it) }
                }.getOrDefault(emptyMap()),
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
                    }),
            )
        }
        Prefs.jsSources = arr.toString()
    }

    /** 计算脚本内容 SHA-256（用于校验完整性） */
    fun computeSha256(content: String): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(content.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** 从脚本头注释解析元信息（不执行脚本） */
    fun parseHeader(content: String): InitResult {
        fun grab(key: String): String {
            val re = Regex("@$key\\s+([^\\r\\n*]+)")
            return re.find(content)?.groupValues?.get(1)?.trim() ?: ""
        }
        return InitResult(
            ok = true,
            name = grab("name").ifBlank { "未命名音源" },
            version = grab("version"),
            author = grab("author"),
            description = grab("description"),
            sources = emptyList(),
        )
    }

    // ---------- JS 引擎 ----------

    /**
     * 初始化脚本：跑一遍脚本，捕获 inited 事件，返回它声明的 sources。
     * 导入时用，验证脚本能被引擎正确执行。
     *
     * 关键：放行初始化阶段的网络请求。脚本执行时可能先 lx.request 拉
     * 远程配置，拿到后才 send('inited')，掐断请求会导致脚本永远不发 inited。
     */
    suspend fun initialize(content: String): InitResult {
        // 双协议并存：自动识别 LX / MusicFree，分别走各自宿主校验
        if (ScriptProtocol.detect(content) == MusicFreeHost.PROTOCOL) {
            return MusicFreeHost.initialize(content)
        }
        return initializeLx(content)
    }

    private suspend fun initializeLx(content: String): InitResult = withContext(Dispatchers.IO) {
        val header = parseHeader(content)
        lastConsole.clear()
        val inited = AtomicReference<String>()
        val execErr = AtomicReference<String>()
        // 1.4.15：与 callAction 共用全局实例闸门，名额等 evaluate 结束才释放
        if (!instanceGate.acquire(GATE_WAIT_MS)) {
            return@withContext InitResult(
                false, header.name, header.version, header.author, header.description,
                emptyList(), emptyList(), error = "JS 引擎繁忙，请稍后重试",
            )
        }
        val qjs = runCatching { QuickJs.create(Dispatchers.IO) }.getOrNull()
        if (qjs == null) {
            instanceGate.release()
            return@withContext InitResult(
                false, header.name, header.version, header.author, header.description,
                emptyList(), emptyList(), error = "无法创建 JS 引擎",
            )
        }
        val evalStarted = java.util.concurrent.atomic.AtomicBoolean(false)
        try {
            installHost(qjs, object : RequestSink {
                override fun onRequest(json: String): HttpResponse = httpRequest(json)
                override fun onInited(sourcesJson: String) { inited.set(sourcesJson) }
            })
            qjs.evaluate<Any?>(BOOTSTRAP, "bootstrap.js")
            // 1.4.12：收到 inited 立即返回，不等 evaluate 全部跑完。脚本发完
            // inited 后挂起的异步任务（如初始化 lx.request 同步阻塞 HTTP）不应
            // 拖住导入进度。evaluate 放独立作用域后台跑，close 等它自然结束
            // 后再执行（invokeOnCompletion），避免与 evaluate 并发 close 的
            // native 风险；提前返回时引擎在后台自行释放。
            val evalJob = CoroutineScope(Dispatchers.IO + SupervisorJob()).async {
                runCatching { qjs.evaluate<Any?>(content, "lx-source.js") }
                    .onFailure { t -> execErr.set(t.message ?: "未知错误") }
            }
            evalStarted.set(true)
            evalJob.invokeOnCompletion {
                runCatching { qjs.close() }
                instanceGate.release()
            }
            val deadline = System.currentTimeMillis() + SCRIPT_TIMEOUT_MS
            var outcome = InitWait.outcome(
                inited = inited.get() != null,
                evalDone = evalJob.isCompleted,
                timedOut = false,
            )
            while (outcome == InitWait.Outcome.WAITING) {
                delay(100)
                outcome = InitWait.outcome(
                    inited = inited.get() != null,
                    evalDone = evalJob.isCompleted,
                    timedOut = System.currentTimeMillis() >= deadline,
                )
            }
            if (outcome != InitWait.Outcome.READY) {
                val detail = execErr.get()?.let { "脚本执行抛错：$it" }
                    ?: if (outcome == InitWait.Outcome.TIMEOUT) "脚本初始化超时(${SCRIPT_TIMEOUT_MS}ms)"
                    else consoleLog().joinToString(" | ").takeIf { it.isNotBlank() }?.take(200)
                    ?: "脚本未调用 lx.send('inited')"
                val hint = if (execErr.get() != null) {
                    "脚本在初始化阶段就抛异常，可能依赖宿主未提供的运行时。"
                } else {
                    "脚本未发 inited。常见原因：脚本执行时会先 lx.request 拉远程配置，收到配置后才发 inited，若服务端校验失败(如完整性/时间签名验证)脚本不会继续初始化。请检查脚本来源与服务端是否可用。"
                }
                AppLog.w(TAG, "导入校验失败: $detail")
                return@withContext InitResult(
                    false, header.name, header.version, header.author, header.description,
                    emptyList(), emptyList(), error = "脚本未发送 inited 事件($detail)。$hint",
                )
            }
            val initData = runCatching { JSONObject(inited.get() ?: "{}") }.getOrNull()
            val sourcesObj = initData?.optJSONObject("sources") ?: initData
            val sources = runCatching {
                sourcesObj?.keys()?.asSequence()?.toList() ?: emptyList()
            }.getOrDefault(emptyList())
            val actions = mutableSetOf<String>()
            val qualitys = mutableMapOf<String, List<String>>()
            runCatching {
                sourcesObj?.keys()?.forEach { sid ->
                    val src = sourcesObj.optJSONObject(sid)
                    val arr = src?.optJSONArray("actions")
                    (0 until (arr?.length() ?: 0)).forEach { i ->
                        arr?.optString(i)?.takeIf { it.isNotBlank() }?.let { actions.add(it) }
                    }
                    // LX 协议：sources.<id>.qualitys 声明该源支持的音质档位
                    val qarr = src?.optJSONArray("qualitys")
                    val qs = (0 until (qarr?.length() ?: 0)).mapNotNull { i ->
                        qarr?.optString(i)?.takeIf { it.isNotBlank() }?.lowercase()
                    }
                    if (qs.isNotEmpty()) qualitys[sid] = qs
                }
            }
            InitResult(
                true, header.name, header.version, header.author, header.description,
                sources, actions.toList(), qualitys,
            )
        } catch (t: CancellationException) {
            throw t // 外层硬超时/取消要能打断等待，不要吞成普通失败
        } catch (t: Throwable) {
            AppLog.w(TAG, "初始化失败: ${t.message}")
            InitResult(false, header.name, header.version, header.author, header.description,
                emptyList(), emptyList(), error = t.message ?: "未知错误")
        } finally {
            // evaluate 已启动时 close 交给 invokeOnCompletion（等它自然结束），
            // 这里再 close 会与后台 evaluate 并发；未启动（bootstrap 抛错）才直接关。
            if (!evalStarted.get()) {
                runCatching { qjs.close() }
                instanceGate.release()
            }
        }
    }

    /**
     * 调用脚本的 local 源 action。action = lyric | pic。
     * 本地歌曲没有平台 ID，info.musicInfo 传 name/singer/album。
     */
    suspend fun fetch(
        content: String,
        action: String,
        title: String,
        artist: String,
        album: String,
        source: String = "local",
    ): FetchResult = withContext(Dispatchers.IO) {
        callAction(content, source, action, mapOf(
            "name" to title, "singer" to artist, "artist" to artist,
            "album" to album, "title" to title,
        ))
    }

    /**
     * 调用脚本的 musicUrl，取在线播放直链。
     * source 是脚本声明的平台源（kw/kg/tx/wy/mg），musicInfo 携带该平台曲目 id。
     */
    suspend fun resolveMusicUrl(
        content: String,
        source: String,
        songmid: String,
        title: String,
        artist: String,
        album: String,
        quality: String = DownloadQuality.DEFAULT,
        priority: Boolean = false,
    ): FetchResult = withContext(Dispatchers.IO) {
        callAction(content, source, "musicUrl", mapOf(
            "songmid" to songmid, "type" to DownloadQuality.normalize(quality), "id" to songmid,
            // LX 各平台惯用字段名一并给出：酷狗读 hash、酷我读 rid、咪咕读 copyrightId，
            // 只给 songmid/id 时按惯用字段取 ID 的脚本会拿到空值。
            "hash" to songmid, "rid" to songmid, "copyrightId" to songmid,
            "name" to title, "singer" to artist, "artist" to artist,
            "album" to album, "title" to title,
        ), priority = priority)
    }

    /**
     * 通用脚本 action 调用：source + action + 任意 musicInfo。
     * 供歌手/专辑等脚本声明的能力走脚本执行，脚本不支持时由上层降级到平台 API。
     * [source] 脚本声明的平台源；[action] 脚本声明的 action（如 artistInfo/albumInfo/albumSongs）；
     * [musicInfo] 传给脚本的参数。
     */
    suspend fun callScriptAction(
        content: String,
        source: String,
        action: String,
        musicInfo: Map<String, String>,
    ): FetchResult = withContext(Dispatchers.IO) {
        callAction(content, source, action, musicInfo)
    }

    /** 通用 action 调用：source + action + musicInfo，返回脚本 resolve 的字符串 */
    private suspend fun callAction(
        content: String,
        source: String,
        action: String,
        musicInfo: Map<String, String>,
        priority: Boolean = false,
    ): FetchResult = withContext(Dispatchers.IO) {
        // 全局实例闸门：当前曲目竞速走优先通道（预留名额+排队优先），
        // 后台超限 800ms 快速跳过，不再排队 5s 耗竞速预算（真机日志：
        // 脚本多时闸门被慢脚本占满，头部音源排队超时、40s 预算耗尽）。
        val gateWait = if (priority) GATE_WAIT_PRIORITY_MS else GATE_WAIT_MS
        if (!instanceGate.acquire(gateWait, priority)) {
            AppLog.w(TAG, "$action($source) JS 引擎繁忙，跳过")
            return@withContext FetchResult(null, "JS 引擎繁忙")
        }
        val qjs = runCatching { QuickJs.create(Dispatchers.IO) }.getOrNull()
        if (qjs == null) {
            instanceGate.release(priority)
            return@withContext FetchResult(null, "JS 引擎不可用")
        }
        // 1.4.15 闪退修复：整个 evaluate 序列（bootstrap+脚本+调用）放独立
        // 作用域，超时/取消只放弃等待，close 与闸门名额等 evaluate 真正
        // 结束后才释放。旧实现超时后 finally 立即 close，与仍在同步 HTTP
        // 阻塞中的 native evaluate 并发关闭，疑似 native 闪退（use-after-free）；
        // 且旧实现脚本初始化 evaluate 根本没有超时。
        val outcome = AbandonableEval.run(
            timeoutMs = SCRIPT_TIMEOUT_MS,
            cleanup = {
                runCatching { qjs.close() }
                instanceGate.release(priority)
            },
        ) {
            val initedSeen = java.util.concurrent.atomic.AtomicBoolean(false)
            installHost(qjs, object : RequestSink {
                override fun onRequest(json: String): HttpResponse = httpRequest(json)
                override fun onInited(sourcesJson: String) { initedSeen.set(true) }
            })
            qjs.evaluate<Any?>(BOOTSTRAP, "bootstrap.js")
            qjs.evaluate<Any?>(content, "lx-source.js")
            if (!initedSeen.get()) {
                AppLog.w(TAG, "脚本未声明 inited，跳过调用")
                return@run FetchResult(null, "脚本未初始化")
            }
            val infoObj = JSONObject()
            musicInfo.forEach { (k, v) -> infoObj.put(k, v) }
            // LX 协议：musicUrl 的 info.type 在 musicInfo 同级，不是在 musicInfo 里面
            val info = JSONObject().put("musicInfo", infoObj)
            if (action == "musicUrl") {
                info.put("type", musicInfo["type"] ?: "320k")
            }
            // evaluate 会推进 Promise 任务并等待落定；脚本 reject 时抛 QuickJsException
            val raw = qjs.evaluate<String?>(
                "await __mucarCall(${JSONObject.quote(source)}, ${JSONObject.quote(action)}, ${JSONObject.quote(info.toString())})",
                "call.js",
            )
            if (raw.isNullOrBlank()) FetchResult(null, "JS 音源无返回")
            else FetchResult(raw, "JS 音源")
        }
        when (outcome) {
            is AbandonableEval.Outcome.Completed -> outcome.value
            is AbandonableEval.Outcome.TimedOut -> {
                AppLog.w(TAG, "$action($source) 超时(${SCRIPT_TIMEOUT_MS}ms)，后台实例自然收尾")
                FetchResult(null, "JS 音源超时")
            }
            is AbandonableEval.Outcome.Failed -> {
                val msg = outcome.error.message?.take(160) ?: "未知"
                AppLog.w(TAG, "$action($source) 异常: $msg")
                FetchResult(null, "JS 音源异常: $msg")
            }
        }
    }

    /** 宿主回调出口：脚本 inited 通知 + request 请求 */
    private interface RequestSink {
        fun onRequest(json: String): HttpResponse
        fun onInited(sourcesJson: String)
    }

    /**
     * 注入 globalThis.lx 与辅助函数，构成 LX 自定义源的完整宿主环境。
     * 对齐 lx-music-mobile 官方 preload：send/on 返回 Promise、utils 操作真实字节数组。
     * 宿主函数只传字符串/数字值：request 同步返回响应 JSON，JS 侧再触发回调。
     */
    private fun installHost(qjs: QuickJs, sink: RequestSink) {
        qjs.function("__mucarRequest") { args ->
            val url = args.getOrNull(0) as? String ?: ""
            val opts = args.getOrNull(1) as? String ?: "{}"
            val resp = sink.onRequest(JSONObject().put("url", url).put("options", opts).toString())
            JSONObject()
                .put("statusCode", resp.statusCode)
                .put("body", resp.body)
                .apply { if (resp.statusCode == 0) put("error", "网络请求失败") }
                .toString()
        }
        qjs.function("__mucarInited") { args ->
            sink.onInited(args.getOrNull(0) as? String ?: "{}")
            null
        }
        qjs.function("__mucarLog") { args ->
            val line = args.getOrNull(0) as? String
            if (line != null) {
                while (lastConsole.size >= 20) lastConsole.poll()
                lastConsole.offer(line)
            }
            null
        }
        // 底层算法函数。JS 侧统一把 Uint8Array 先转成 base64 字符串再传入，
        // Java 侧统一返回「逗号分隔十进制字符串」供 JS bytesFromCsv 构造 Uint8Array。
        qjs.function("__mucarMd5") { args -> md5Encode(args.getOrNull(0) as? String ?: "") }
        qjs.function("__mucarAes") { args ->
            aesEncrypt(
                b64Decode(args.getOrNull(0) as? String ?: ""),
                args.getOrNull(1) as? String ?: "",
                b64Decode(args.getOrNull(2) as? String ?: ""),
                b64Decode(args.getOrNull(3) as? String ?: ""),
            )
        }
        qjs.function("__mucarRandomBytes") { args ->
            bytesToCsv(randomBytes((args.getOrNull(0) as? Number)?.toInt() ?: 16))
        }
        qjs.function("__mucarB64ToBytes") { args -> b64ToBytesJson(args.getOrNull(0) as? String ?: "") }
    }

    /** 宿主引导脚本：构造 lx 对象；能力委托宿主函数，utils 用纯 JS 操作字节数组。 */
    private val BOOTSTRAP = """
            (function(){
              var EVENT_NAMES = { inited:'inited', request:'request', updateAlert:'updateAlert' };
              var reqHandler = null;

              function bytesToString(bytes){
                var result = '', i = 0;
                while (i < bytes.length) {
                  var byte = bytes[i];
                  if (byte < 128) { result += String.fromCharCode(byte); i++; }
                  else if (byte >= 192 && byte < 224) { result += String.fromCharCode(((byte & 31) << 6) | (bytes[i + 1] & 63)); i += 2; }
                  else { result += String.fromCharCode(((byte & 15) << 12) | ((bytes[i + 1] & 63) << 6) | (bytes[i + 2] & 63)); i += 3; }
                }
                return result;
              }
              function stringToBytes(input){
                var bytes = [];
                for (var i = 0; i < input.length; i++) {
                  var c = input.charCodeAt(i);
                  if (c < 128) bytes.push(c);
                  else if (c < 2048) { bytes.push((c >> 6) | 192); bytes.push((c & 63) | 128); }
                  else { bytes.push((c >> 12) | 224); bytes.push(((c >> 6) & 63) | 128); bytes.push((c & 63) | 128); }
                }
                return bytes;
              }

              function toBytesArray(u){
                if (Array.isArray(u)) return u;
                if (ArrayBuffer.isView(u)) { var a = []; for (var i = 0; i < u.length; i++) a.push(u[i]); return a; }
                return [];
              }

              function bytesFromCsv(csv){
                if (!csv) return new Uint8Array(0);
                return new Uint8Array(csv.split(',').map(Number));
              }

              function bytesToB64(bytes){
                var chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
                var out = '';
                for (var i = 0; i < bytes.length; i += 3) {
                  var b0 = bytes[i];
                  var b1 = i + 1 < bytes.length ? bytes[i + 1] : 0;
                  var b2 = i + 2 < bytes.length ? bytes[i + 2] : 0;
                  out += chars[b0 >> 2];
                  out += chars[((b0 & 3) << 4) | (b1 >> 4)];
                  out += i + 1 < bytes.length ? chars[((b1 & 15) << 2) | (b2 >> 6)] : '=';
                  out += i + 2 < bytes.length ? chars[b2 & 63] : '=';
                }
                return out;
              }

              globalThis.lx = {
                version: '2.0.0',
                env: 'mobile',
                EVENT_NAMES: EVENT_NAMES,
                currentScriptInfo: { name:'', version:'', author:'', description:'', homepage:'', rawScript:'' },
                on: function(name, handler){
                  if (name === EVENT_NAMES.request && typeof handler === 'function') reqHandler = handler;
                  return Promise.resolve();
                },
                send: function(name, data){
                  if (name === EVENT_NAMES.inited) __mucarInited(JSON.stringify(data || {}));
                  return Promise.resolve();
                },
                request: function(url, opts, cb){
                  if (typeof opts === 'function'){ cb = opts; opts = {}; }
                  // 宿主同步执行 HTTP 并返回响应 JSON，回调在 JS 侧触发，
                  // 不需要把 JS 函数传进 Kotlin（新引擎绑定只传值）。
                  var raw = __mucarRequest(url, JSON.stringify(opts || {}));
                  var r;
                  try { r = JSON.parse(raw); } catch(e){ r = { statusCode: 0, body: '', error: String(e && e.message || e) }; }
                  if (cb) {
                    if (r.error) cb(new Error(r.error), { statusCode: r.statusCode || 0, body: r.body || '', headers: {} }, r.body || '');
                    else cb(null, { statusCode: r.statusCode || 0, body: r.body || '', headers: {} }, r.body || '');
                  }
                },
                utils: {
                  buffer: {
                    from: function(input, encoding){
                      if (typeof input === 'string') {
                        if (encoding === 'base64') return bytesFromCsv(__mucarB64ToBytes(input));
                        if (encoding === 'hex') return new Uint8Array(input.match(/.{1,2}/g).map(function(b){ return parseInt(b, 16); }));
                        return new Uint8Array(stringToBytes(input));
                      } else if (Array.isArray(input)) {
                        return new Uint8Array(input);
                      } else if (ArrayBuffer.isView(input)) {
                        return new Uint8Array(input);
                      } else {
                        throw new Error('Unsupported input type: ' + input);
                      }
                    },
                    bufToString: function(buf, format){
                      if (Array.isArray(buf) || ArrayBuffer.isView(buf)) {
                        var arr = Array.from(buf);
                        if (format === 'hex') return arr.reduce(function(s, b){ return s + b.toString(16).padStart(2, '0'); }, '');
                        if (format === 'base64') return bytesToB64(arr);
                        return bytesToString(arr);
                      }
                      throw new Error('Input is not a valid buffer');
                    }
                  },
                  crypto: {
                    md5: function(str){ return __mucarMd5(String(str)); },
                    randomBytes: function(n){ return bytesFromCsv(__mucarRandomBytes(n)); },
                    aesEncrypt: function(buffer, mode, key, iv){
                      var ivB64 = bytesToB64(toBytesArray(iv));
                      return bytesFromCsv(__mucarAes(bytesToB64(toBytesArray(buffer)), mode, bytesToB64(toBytesArray(key)), ivB64));
                    }
                  },
                  zlib: {
                    inflate: function(){ return Promise.resolve(null); },
                    deflate: function(){ return Promise.resolve(null); }
                  }
                }
              };
              globalThis.console = {
                log:function(){ __mucarLog(Array.prototype.slice.call(arguments).join(' ')); },
                warn:function(){ __mucarLog('[warn] '+Array.prototype.slice.call(arguments).join(' ')); },
                error:function(){ __mucarLog('[error] '+Array.prototype.slice.call(arguments).join(' ')); },
                info:function(){ __mucarLog('[info] '+Array.prototype.slice.call(arguments).join(' ')); }
              };
              globalThis.setTimeout = function(fn, ms){ try{ fn && fn(); }catch(e){ __mucarLog('[setTimeout err] '+(e&&e.message)); } return 0; };
              globalThis.clearTimeout = function(){};
              globalThis.__mucarCall = async function(source, action, infoJson){
                if (!reqHandler) return '';
                var info = JSON.parse(infoJson);
                var r = await reqHandler({ source: source, action: action, info: info });
                return r == null ? '' : (typeof r === 'string' ? r : JSON.stringify(r));
              };
            })();

    """.trimIndent()

    /** 取回本次/上次运行的脚本 console 日志（诊断用） */
    fun consoleLog(): List<String> = lastConsole.toList()

    // ---------- 同步 HTTP（脚本 lx.request 用） ----------

    /** 同步 HTTP（脚本 lx.request 用）：返回真实状态码，5xx/网络异常自动重试（共 3 次请求） */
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
                conn.setRequestProperty(
                    "User-Agent",
                    "lx-music-mobile/2.0.0",
                )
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
        // 日志脱敏：脚本请求 URL 常带 key/token 查询参数，调试日志会被复制外发
        val safeUrl = url.replace(
            Regex("(?i)([?&](?:key|token|secret|password|auth|sign|signature)=)[^&]*"),
            "$1***",
        )
        // 日志节流：脚本每次求值狂刷同一配置 URL 会淹没诊断日志
        val suppressed = requestLogThrottle.check(
            safeUrl.substringBefore('?'), System.currentTimeMillis(),
        )
        if (suppressed >= 0) {
            AppLog.w(
                TAG,
                "脚本请求 $safeUrl -> HTTP $lastCode(${if (lastCode in 500..599) "服务端故障，已重试" else "正常"})" +
                    if (suppressed > 0) "（60秒内同URL已省略 $suppressed 次）" else "",
            )
        }
        HttpResponse(lastCode, lastBody, lastHeaders)
    }.getOrDefault(HttpResponse(0, ""))

    // ---------- 工具 ----------

    /** LX 官方 preload：md5(encodeURIComponent(str))，脚本签名链依赖该语义 */
    private fun md5Encode(s: String): String = runCatching {
        MessageDigest.getInstance("MD5")
            .digest(java.net.URLEncoder.encode(s, "UTF-8").toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }.getOrDefault("")

    private fun randomBytes(n: Int): ByteArray {
        val b = ByteArray(n.coerceIn(1, 64))
        java.util.Random().nextBytes(b)
        return b
    }

    /** AES-128-CBC/ECB 加密，返回逗号分隔十进制字符串供 JS bytesFromCsv 构造 Uint8Array */
    private fun aesEncrypt(data: ByteArray, mode: String, key: ByteArray, iv: ByteArray): String = runCatching {
        val cipher = if (mode == "aes-128-ecb") {
            Cipher.getInstance("AES/ECB/NoPadding")
                .apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES")) }
        } else {
            Cipher.getInstance("AES/CBC/PKCS7Padding")
                .apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv)) }
        }
        bytesToCsv(cipher.doFinal(data))
    }.getOrDefault("")

    /** base64 字符串解码成字节数组 */
    private fun b64Decode(s: String): ByteArray = runCatching {
        Base64.getDecoder().decode(s)
    }.getOrDefault(ByteArray(0))

    private fun bytesToB64(b: ByteArray): String = Base64.getEncoder().encodeToString(b)

    /** 字节数组转逗号分隔十进制字符串（供 JS bytesFromCsv 构造 Uint8Array） */
    private fun bytesToCsv(b: ByteArray): String =
        b.joinToString(",") { (it.toInt() and 0xFF).toString() }

    /** base64 解码成逗号分隔十进制字符串（供 JS bytesFromCsv 构造 Uint8Array） */
    private fun b64ToBytesJson(s: String): String = runCatching {
        bytesToCsv(Base64.getDecoder().decode(s))
    }.getOrDefault("[]")

}
