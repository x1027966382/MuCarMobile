package com.mucar.player.data.online

import android.content.Context
import com.mucar.player.data.AppLog
import com.mucar.player.data.Prefs
import com.quickjs.JavaCallback
import com.quickjs.JavaVoidCallback
import com.quickjs.JSArray
import com.quickjs.JSContext
import com.quickjs.JSFunction
import com.quickjs.JSObject
import com.quickjs.JSValue
import com.quickjs.QuickJS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
 * 线程模型：QuickJS 引擎非线程安全，每次调用独立建 runtime/context，
 * 同步上下文执行完即释放；HTTP 在宿主线程同步执行再回调进 JS，用
 * CountDownLatch 等待 Promise 落定，全程有超时保护。
 */
object JsSourceHost {

    private const val TAG = "JS音源"
    private const val SCRIPT_TIMEOUT_MS = 12_000L
    private const val HTTP_TIMEOUT_MS = 8_000

    /** 每次运行收集的脚本控制台日志（诊断用，最多 20 行） */
    val lastConsole = java.util.concurrent.ConcurrentLinkedQueue<String>()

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
    )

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
        val error: String = "",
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
                    .put("actions", JSONArray(it.actions)),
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
    suspend fun initialize(content: String): InitResult = withContext(Dispatchers.IO) {
        val rt = QuickJS.createRuntime() ?: return@withContext InitResult(
            false, "", "", "", "", emptyList(), emptyList(), "无法创建 JS 引擎",
        )
        val ctx = rt.createContext()
        lastConsole.clear()
        try {
            val header = parseHeader(content)
            val inited = AtomicReference<String>()
            val initedLatch = CountDownLatch(1)
            installHost(ctx, object : RequestSink {
                override fun onRequest(json: String): HttpResponse = httpRequest(json)
                override fun onInited(sourcesJson: String) {
                    inited.set(sourcesJson)
                    initedLatch.countDown()
                }
            })
            val execErr = AtomicReference<String>()
            runCatching { ctx.executeVoidScript(content, "lx-source.js") }
                .onFailure { t -> execErr.set(t.message ?: "未知错误") }
            val ok = initedLatch.await(SCRIPT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (!ok) {
                val detail = execErr.get()?.let { "脚本执行抛错：$it" }
                    ?: consoleLog().joinToString(" | ").takeIf { it.isNotBlank() }?.take(200)
                    ?: "脚本未调用 lx.send('inited')"
                val hint = if (execErr.get() != null) {
                    "脚本在初始化阶段就抛异常，可能依赖宿主未提供的运行时。"
                } else {
                    "脚本未发 inited。常见原因：脚本执行时会先 lx.request 拉远程配置，收到配置后才发 inited，若服务端校验失败(如完整性/时间签名验证)脚本不会继续初始化。请检查脚本来源与服务端是否可用。"
                }
                AppLog.w(TAG, "导入校验失败: $detail")
                return@withContext InitResult(
                    false, header.name, header.version, header.author, header.description,
                    emptyList(), emptyList(), "脚本未发送 inited 事件($detail)。$hint",
                )
            }
            val initData = runCatching { JSONObject(inited.get() ?: "{}") }.getOrNull()
            val sourcesObj = initData?.optJSONObject("sources") ?: initData
            val sources = runCatching {
                sourcesObj?.keys()?.asSequence()?.toList() ?: emptyList()
            }.getOrDefault(emptyList())
            val actions = mutableSetOf<String>()
            runCatching {
                sourcesObj?.keys()?.forEach { sid ->
                    val src = sourcesObj.optJSONObject(sid)
                    val arr = src?.optJSONArray("actions")
                    (0 until (arr?.length() ?: 0)).forEach { i ->
                        arr?.optString(i)?.takeIf { it.isNotBlank() }?.let { actions.add(it) }
                    }
                }
            }
            InitResult(true, header.name, header.version, header.author, header.description, sources, actions.toList())
        } catch (t: Throwable) {
            AppLog.w(TAG, "初始化失败: ${t.message}")
            InitResult(false, "", "", "", "", emptyList(), emptyList(), t.message ?: "未知错误")
        } finally {
            runCatching { ctx.close() }
            runCatching { rt.close() }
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
    ): FetchResult = withContext(Dispatchers.IO) {
        callAction(content, "local", action, mapOf(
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
    ): FetchResult = withContext(Dispatchers.IO) {
        callAction(content, source, "musicUrl", mapOf(
            "songmid" to songmid, "type" to "320k", "id" to songmid,
            // LX 各平台惯用字段名一并给出：酷狗读 hash、酷我读 rid、咪咕读 copyrightId，
            // 只给 songmid/id 时按惯用字段取 ID 的脚本会拿到空值。
            "hash" to songmid, "rid" to songmid, "copyrightId" to songmid,
            "name" to title, "singer" to artist, "artist" to artist,
            "album" to album, "title" to title,
        ))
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
    ): FetchResult = withContext(Dispatchers.IO) {
        val rt = QuickJS.createRuntime() ?: return@withContext FetchResult(null, "JS 引擎不可用")
        val ctx = rt.createContext()
        try {
            val result = AtomicReference<String>()
            val latch = CountDownLatch(1)
            val initedSeen = java.util.concurrent.atomic.AtomicBoolean(false)
            installHost(ctx, object : RequestSink {
                override fun onRequest(json: String): HttpResponse = httpRequest(json)

                override fun onInited(sourcesJson: String) {
                    initedSeen.set(true)
                }
            })

            ctx.set("__mucarResolve", JSFunction(ctx, JavaCallback { _, args ->
                val v = args.getString(0)
                result.set(v)
                latch.countDown()
                null
            }))

            ctx.executeVoidScript(content, "lx-source.js")
            if (!initedSeen.get()) {
                AppLog.w(TAG, "脚本未声明 inited，跳过调用")
                return@withContext FetchResult(null, "脚本未初始化")
            }

            val infoObj = JSONObject()
            musicInfo.forEach { (k, v) -> infoObj.put(k, v) }
            // LX 协议：musicUrl 的 info.type 在 musicInfo 同级，不是在 musicInfo 里面
            val info = JSONObject().put("musicInfo", infoObj)
            if (action == "musicUrl") {
                info.put("type", musicInfo["type"] ?: "320k")
            }
            ctx.executeVoidScript(
                "__mucarCall('$source', '$action', ${info.toString().toJsLiteral()})",
                "call.js",
            )

            val done = latch.await(SCRIPT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (!done) {
                AppLog.w(TAG, "$action($source) 超时(${SCRIPT_TIMEOUT_MS}ms)")
                return@withContext FetchResult(null, "JS 音源超时")
            }
            val raw = result.get()
            if (raw.isNullOrBlank()) {
                return@withContext FetchResult(null, "JS 音源无返回")
            }
            FetchResult(raw, "JS 音源")
        } catch (t: Throwable) {
            AppLog.w(TAG, "$action($source) 异常: ${t.message}")
            FetchResult(null, "JS 音源异常: ${t.message ?: "未知"}")
        } finally {
            runCatching { ctx.close() }
            runCatching { rt.close() }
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
     */
    private fun installHost(ctx: JSContext, sink: RequestSink) {
        // lx.request(url, opts, cb) —— cb 三参 (err, resp, body)
        ctx.set("__mucarRequest", JSFunction(ctx, JavaVoidCallback { _, args ->
            val url = args.getString(0) ?: return@JavaVoidCallback
            val opts = args.getString(1) ?: "{}"
            val cb = args.getObject(2)
            val httpResp = sink.onRequest(
                JSONObject().put("url", url).put("options", opts).toString(),
            )
            val resp = JSONObject()
                .put("body", httpResp.body)
                .put("statusCode", httpResp.statusCode)
            ctx.set("__mucarResp", resp.toString().toJsLiteral())
            ctx.set("__mucarBody", httpResp.body.toJsLiteral())
            if (cb != null) {
                ctx.executeVoidScript(
                    "__mucarCb && __mucarCb(null, JSON.parse(__mucarResp), __mucarBody)",
                    "cb.js",
                )
            }
        }))

        // 底层算法函数。JS 侧统一把 Uint8Array 先转成 base64 字符串再传入，
        // Java 侧统一返回「逗号分隔十进制字符串」供 JS bytesFromCsv 构造 Uint8Array。
        ctx.set("__mucarMd5", JSFunction(ctx, JavaCallback { _, args ->
            md5Encode(args.getString(0) ?: "")
        }))
        ctx.set("__mucarAes", JSFunction(ctx, JavaCallback { _, args ->
            aesEncrypt(
                b64Decode(args.getString(0) ?: ""),
                args.getString(1) ?: "",
                b64Decode(args.getString(2) ?: ""),
                b64Decode(args.getString(3) ?: ""),
            )
        }))
        ctx.set("__mucarRandomBytes", JSFunction(ctx, JavaCallback { _, args ->
            bytesToCsv(randomBytes(runCatching { args.getInteger(0) }.getOrDefault(16)))
        }))
        ctx.set("__mucarB64ToBytes", JSFunction(ctx, JavaCallback { _, args ->
            b64ToBytesJson(args.getString(0) ?: "")
        }))

        // 宿主引导脚本：构造 lx 对象；能力委托 Java 函数，utils 用纯 JS 操作字节数组。
        val bootstrap = """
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
                  __mucarCb = cb || null;
                  __mucarRequest(url, JSON.stringify(opts || {}));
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
              globalThis.__mucarCall = function(source, action, infoJson){
                if (!reqHandler) { __mucarResolve && __mucarResolve(''); return; }
                var info = JSON.parse(infoJson);
                var p;
                try { p = reqHandler({ source: source, action: action, info: info }); }
                catch(e){ __mucarResolve && __mucarResolve(''); return; }
                Promise.resolve(p).then(function(r){
                  __mucarResolve && __mucarResolve(r == null ? '' : (typeof r === 'string' ? r : JSON.stringify(r)));
                }, function(e){
                  __mucarResolve && __mucarResolve('');
                });
              };
            })();
        """.trimIndent()

        ctx.set("__mucarInited", JSFunction(ctx, JavaVoidCallback { _, args ->
            sink.onInited(args.getString(0) ?: "{}")
        }))
        ctx.set("__mucarLog", JSFunction(ctx, JavaVoidCallback { _, args ->
            val line = args.getString(0) ?: return@JavaVoidCallback
            while (lastConsole.size >= 20) lastConsole.poll()
            lastConsole.offer(line)
        }))
        ctx.executeVoidScript(bootstrap, "bootstrap.js")
    }

    /** 取回本次/上次运行的脚本 console 日志（诊断用） */
    fun consoleLog(): List<String> = lastConsole.toList()

    // ---------- 同步 HTTP（脚本 lx.request 用） ----------

    /** 同步 HTTP（脚本 lx.request 用）：返回真实状态码，5xx/网络异常自动重试（共 3 次请求） */
    private fun httpRequest(json: String): HttpResponse = runCatching {
        val o = JSONObject(json)
        val url = o.optString("url")
        if (url.isBlank()) return@runCatching HttpResponse(0, "")
        val opt = o.optJSONObject("options") ?: JSONObject()
        val method = opt.optString("method", "GET").uppercase()

        var lastCode = 0
        var lastBody = ""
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
                conn.disconnect()
                if (code !in 500..599 || attempt == maxAttempts) break
            } catch (t: Throwable) {
                lastCode = 0
                lastBody = ""
                if (attempt == maxAttempts) break
            }
        }
        AppLog.w(
            TAG,
            "脚本请求 $url -> HTTP $lastCode(${if (lastCode in 500..599) "服务端故障，已重试" else "正常"})",
        )
        HttpResponse(lastCode, lastBody)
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

    /** 把 Kotlin 字符串转成 JS 字符串字面量（JSON 转义即可） */
    private fun String.toJsLiteral(): String = JSONObject.quote(this)
}
