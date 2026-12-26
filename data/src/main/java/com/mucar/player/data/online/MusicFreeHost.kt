package com.mucar.player.data.online

import com.mucar.player.data.AppLog
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.function
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * MusicFree 插件宿主（唯一在线插件协议）。
 *
 * 借鉴 maotoumao/MusicFree（AGPL-3.0）的插件协议，未复制其代码：
 * 插件是 CommonJS 模块，module.exports 导出 platform/search/
 * getMediaSource/getLyric/getTopLists 等方法；宿主注入 require
 * （axios/crypto-js/qs/dayjs/he/big-integer 轻量模拟，cheerio/webdav
 * 为自研最小兼容层，见 PluginRequireCompat）、env.userVariables。
 * 插件由用户自行导入。
 *
 * 对齐官方宿主模型：插件实例常驻复用（每插件一个 QuickJS 实例、
 * 同插件串行调用、不同插件可并发），顶层只在首次调用时求值一次，
 * axios defaults 等插件状态按插件隔离保留；插件内容/userVariables
 * 变化或删除时失效重建。全局闸门只限同时执行的调用数（同步 HTTP
 * 堵线程，与官方异步 axios 的差异），超时放弃等待、close 等
 * evaluate 真正结束（1.4.15 闪退修复模型）。导入校验用临时实例，
 * 不污染常驻池。
 */
object MusicFreeHost {

    private const val TAG = "MusicFree"
    const val PROTOCOL = "musicfree"

    /**
     * 宿主协议版本：env.appVersion 暴露给插件、插件 appVersion
     * 要求也按此判定。不等于 MuMusic 自身 versionName——插件的
     * appVersion 约束的是 MusicFree 宿主协议代际。
     */
    const val HOST_APP_VERSION = "1.0.0"

    /** 插件搜索命中（原始 item JSON 保留，getMediaSource 原样回传）。 */
    data class Hit(
        val id: String,
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
        val coverUrl: String?,
        val itemJson: String,
    )

    /** 音质映射：MuMusic 档位 key <-> MusicFree quality。 */
    fun mfQuality(quality: String): String = when (DownloadQuality.normalize(quality)) {
        "128k" -> "low"
        "192k" -> "standard"
        "320k" -> "high"
        "flac" -> "super"
        "flac24bit" -> "super"
        else -> "high"
    }

    fun qualityTier(mfQuality: String): String = when (mfQuality.lowercase()) {
        "low" -> "128k"
        "standard" -> "192k"
        "high" -> "320k"
        "super" -> "flac"
        else -> DownloadQuality.DEFAULT
    }

    /** 来源键 mf:<platform>：开关/健康/自动关闭共用同一套机制。 */
    fun sourceKey(platform: String): String = "mf:" + platform.ifBlank { "unknown" }

    // ---------- 初始化（导入校验） ----------

    suspend fun initialize(content: String): PluginStore.InitResult =
        withContext(Dispatchers.IO) {
            // 导入校验走优先通道 + 长排队 + 繁忙重试：后台通道只剩 2 个
            // 名额且 800ms 快跳，订阅整批会被预热/补全的慢实例堵到全繁忙。
            // 调用方 PluginStore 已全局串行，这里最多借 1 个预留名额。
            val raw = retryGateBusy(
                maxAttempts = PluginStore.IMPORT_BUSY_ATTEMPTS,
                delayMs = 1_000L,
                isBusy = { it.note == "JS 引擎繁忙" },
            ) { attempt ->
                if (attempt > 1) AppLog.w(TAG, "导入校验闸门繁忙，第 $attempt 轮重试")
                callRaw(
                    content, "__mfMeta", JSONArray(), emptyMap(),
                    priority = true, gateWaitMs = PluginStore.GATE_WAIT_IMPORT_MS,
                )
            }
            if (raw.text == null) {
                return@withContext PluginStore.InitResult(
                    false, "未命名插件", "", "", "",
                    emptyList(), emptyList(),
                    error = "MusicFree 插件初始化失败：${raw.note}",
                    protocol = PROTOCOL,
                )
            }
            val o = runCatching { JSONObject(raw.text) }.getOrNull()
                ?: return@withContext PluginStore.InitResult(
                    false, "未命名插件", "", "", "", emptyList(), emptyList(),
                    error = "MusicFree 插件未导出有效对象（module.exports）",
                    protocol = PROTOCOL,
                )
            val platform = o.optString("platform").trim()
            val methods = o.optJSONArray("methods")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            } ?: emptyList()
            if (platform.isBlank() || ("search" !in methods && "getMediaSource" !in methods)) {
                return@withContext PluginStore.InitResult(
                    false, platform.ifBlank { "未命名插件" }, o.optString("version"),
                    o.optString("author"), o.optString("description"),
                    emptyList(), emptyList(),
                    error = "MusicFree 插件缺少 platform 或 search/getMediaSource 方法",
                    protocol = PROTOCOL,
                )
            }
            val key = sourceKey(platform)
            // actions 映射到现有能力名，设置页/补全资格判定直接复用
            val actions = buildList {
                if ("search" in methods) add("search")
                if ("getMediaSource" in methods) add("musicUrl")
                if ("getLyric" in methods) add("lyric")
                addAll(methods)
            }.distinct()
            val userVariables = parseUserVariables(o.optJSONArray("userVariables"))
            PluginStore.InitResult(
                ok = true,
                name = platform,
                version = o.optString("version"),
                author = o.optString("author"),
                description = o.optString("description"),
                sources = listOf(key),
                actions = actions,
                qualitys = mapOf(key to listOf("128k", "192k", "320k", "flac", "flac24bit")),
                protocol = PROTOCOL,
                userVariables = userVariables,
                srcUrl = o.optString("srcUrl").trim(),
                appVersionReq = o.optString("appVersion").trim(),
                warning = PluginVersion.appVersionWarning(
                    o.optString("appVersion"), HOST_APP_VERSION,
                ),
            )
        }

    /** 解析 userVariables 定义（字符串或 {key,name,hint} 对象两种写法）。 */
    fun parseUserVariables(arr: JSONArray?): List<PluginStore.UserVariable> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i)
            if (obj != null) {
                val key = obj.optString("key").takeIf { it.isNotBlank() }
                    ?: return@mapNotNull null
                PluginStore.UserVariable(
                    key = key,
                    name = obj.optString("name"),
                    hint = obj.optString("hint"),
                )
            } else {
                arr.optString(i).takeIf { it.isNotBlank() }
                    ?.let { PluginStore.UserVariable(it) }
            }
        }.distinctBy { it.key }
    }

    /**
     * 通用插件方法调用（榜单/推荐/详情/评论/导入等目录类能力共用）：
     * 返回插件返回值的 JSON 文本，失败 text=null 且 note 说明原因。
     */
    suspend fun callPlugin(
        meta: PluginStore.Meta,
        method: String,
        args: JSONArray,
        priority: Boolean = false,
    ): PluginStore.FetchResult = callRaw(meta.content, method, args, meta.userVars, priority, meta = meta)

    // ---------- 搜索 / 取链 / 歌词 ----------

    suspend fun search(
        meta: PluginStore.Meta,
        keyword: String,
        page: Int = 1,
        type: String = "music",
        priority: Boolean = false,
    ): List<Hit> = searchWithNote(meta, keyword, page, type, priority).first

    /**
     * 搜索并保留失败原因：闸门繁忙必须透传给调用方（竞速繁忙重试/
     * 自动关闭不计数），此前繁忙被吞成空结果，上层包装成「自搜无
     * 结果」按插件类失败计数误关。返回 (命中, 失败原因)。
     */
    suspend fun searchWithNote(
        meta: PluginStore.Meta,
        keyword: String,
        page: Int = 1,
        type: String = "music",
        priority: Boolean = false,
    ): Pair<List<Hit>, String> = withContext(Dispatchers.IO) {
        val args = JSONArray().put(keyword).put(page).put(type)
        val raw = callRaw(meta.content, "search", args, meta.userVars, priority, meta = meta)
        val text = raw.text ?: run {
            AppLog.w(TAG, "插件搜索失败 ${meta.name}: ${raw.note}")
            return@withContext emptyList<Hit>() to raw.note
        }
        parseHits(text) to ""
    }

    /** 解析 search 返回（{data:[...], isEnd} 或直接数组），纯函数可单测。 */
    fun parseHits(text: String): List<Hit> {
        val arr: JSONArray = runCatching {
            val t = text.trim()
            if (t.startsWith("[")) JSONArray(t)
            else JSONObject(t).optJSONArray("data") ?: JSONArray()
        }.getOrDefault(JSONArray())
        val out = mutableListOf<Hit>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title").ifBlank { o.optString("name") }
            if (title.isBlank()) continue
            val durRaw = o.optDouble("duration", 0.0)
            // MusicFree duration 单位秒；个别插件给毫秒，>10000 按毫秒处理
            val durationMs = when {
                durRaw <= 0 -> 0L
                durRaw > 10_000 -> durRaw.toLong()
                else -> (durRaw * 1000).toLong()
            }
            out += Hit(
                id = o.opt("id")?.toString().orEmpty(),
                title = title,
                artist = o.optString("artist").ifBlank { o.optString("singer") },
                album = o.optString("album"),
                durationMs = durationMs,
                coverUrl = o.optString("artwork").ifBlank { o.optString("cover") }
                    .takeIf { it.startsWith("http") },
                itemJson = o.toString(),
            )
        }
        return out
    }

    /**
     * getMediaSource 取链。返回 FetchResult.text = {url,headers} JSON，
     * 竞速探活/extractUrl 直接复用。
     * [itemJson] 为空时先 search 标题+歌手取最佳匹配再取链（兜底自搜）。
     */
    suspend fun getMediaSource(
        meta: PluginStore.Meta,
        itemJson: String,
        title: String,
        artist: String,
        quality: String,
        priority: Boolean = false,
        durationMs: Long = 0L,
        album: String? = null,
    ): PluginStore.FetchResult = withContext(Dispatchers.IO) {
        var item = itemJson
        val exactItem = item.isNotBlank()
        val cacheItemId = if (exactItem) {
            MediaSourceCache.itemIdOf(item, title, artist)
        } else ""
        if (exactItem) {
            MediaSourceCache.get(meta.id, cacheItemId, quality)?.let { cached ->
                AppLog.i(TAG, "音源缓存命中 ${meta.name} $title")
                return@withContext PluginStore.FetchResult(cached, "MusicFree 插件（源缓存）")
            }
        }
        if (item.isBlank()) {
            // 自搜与取链同通道：此前自搜固定后台通道（只剩 2 名额+
            // 800ms 快跳），竞速 4 路自搜必然 2 路繁忙被判失败
            val (hits, note) = searchWithNote(
                meta, "$title $artist".trim(), priority = priority,
            )
            // 严格匹配（1.4.36）：此前同名找不到就无条件取第一条，
            // 翻唱/Live/DJ/伴奏甚至另一首歌都被播出来（货不对板）。
            // 现在歌名+歌手+版本+时长打分，全不合格宁可失败换下一插件。
            val best = SongMatch.pickBest(
                hits, title, artist, durationMs, wantAlbum = album,
                titleOf = { it.title }, artistOf = { it.artist },
                durationOf = { it.durationMs }, albumOf = { it.album },
            ) ?: return@withContext PluginStore.FetchResult(
                null,
                // 繁忙原样透传：上层重试且不计自动关闭；
                // 无匹配是严格过滤结果，同样不计自动关闭（见 classify）
                if ("引擎繁忙" in note) "JS 引擎繁忙"
                else "MusicFree 插件自搜无匹配",
            )
            item = best.itemJson
        }
        val itemObj = runCatching { JSONObject(item) }.getOrDefault(JSONObject())
        val args = JSONArray().put(itemObj).put(mfQuality(quality))
        val raw = callRaw(meta.content, "getMediaSource", args, meta.userVars, priority, meta = meta)
        val text = raw.text ?: return@withContext raw
        val url = OnlinePlayback.extractUrl(text)
            ?: return@withContext PluginStore.FetchResult(null, "MusicFree 插件无直链")
        // 归一成 {url,headers}，headers 里 userAgent 映射成 User-Agent
        val o = runCatching { JSONObject(text) }.getOrNull()
        val headers = JSONObject()
        o?.optJSONObject("headers")?.let { h ->
            h.keys().forEach { k -> headers.put(k, h.optString(k)) }
        }
        o?.optString("userAgent")?.takeIf { it.isNotBlank() }
            ?.let { headers.put("User-Agent", it) }
        val resultText =
            JSONObject().put("url", url).put("headers", headers).toString()
        // 源缓存只存精确 item 结果（自搜兜底不精确，官方同规则不落缓存）
        if (exactItem) {
            MediaSourceCache.put(
                meta.id, cacheItemId, quality, resultText,
                MediaSourceCache.maxAgeSec(text),
            )
        }
        PluginStore.FetchResult(resultText, "MusicFree 插件")
    }

    /** getLyric：返回 LRC 文本（rawLrc），无则 null。 */
    suspend fun getLyric(
        meta: PluginStore.Meta,
        title: String,
        artist: String,
        album: String,
    ): PluginStore.FetchResult = withContext(Dispatchers.IO) {
        val (hits, note) = searchWithNote(meta, "$title $artist".trim())
        val best = SongMatch.pickBest(
            hits, title, artist, wantAlbum = album,
            titleOf = { it.title }, artistOf = { it.artist },
            durationOf = { it.durationMs }, albumOf = { it.album },
        ) ?: return@withContext PluginStore.FetchResult(
            null,
            if ("引擎繁忙" in note) "JS 引擎繁忙" else "MusicFree 插件自搜无匹配",
        )
        getLyricForItem(meta, best.itemJson)
    }

    /** 按精确 item 取歌词（手动搜索歌词选候选时用，不自搜匹配）。 */
    suspend fun getLyricForItem(
        meta: PluginStore.Meta,
        itemJson: String,
    ): PluginStore.FetchResult = withContext(Dispatchers.IO) {
        val itemObj = runCatching { JSONObject(itemJson) }.getOrDefault(JSONObject())
        val raw = callRaw(
            meta.content, "getLyric", JSONArray().put(itemObj), meta.userVars, false,
            meta = meta,
        )
        val text = raw.text ?: return@withContext raw
        val lrc = runCatching {
            val o = JSONObject(text)
            val base = o.optString("rawLrc").ifBlank { o.optString("lyric") }
            com.mucar.player.data.mergeLyricTranslation(
                base,
                o.optString("translation").ifBlank { o.optString("tlyric") },
            )
        }.getOrDefault(text.takeIf { it.contains("[") }.orEmpty())
        if (lrc.isBlank()) PluginStore.FetchResult(null, "MusicFree 插件无歌词")
        else PluginStore.FetchResult(lrc, "MusicFree 插件")
    }

    // ---------- 引擎调用 ----------

    /**
     * 跑一遍插件并调用方法，返回 JSON 字符串结果。
     * 闸门/超时/放弃等待语义见 PluginStore。
     */
    private suspend fun callRaw(
        content: String,
        method: String,
        args: JSONArray,
        userVars: Map<String, String>,
        priority: Boolean,
        gateWaitMs: Long? = null,
        meta: PluginStore.Meta? = null,
    ): PluginStore.FetchResult {
        // 已导入插件走常驻实例；导入校验（meta=null）走临时实例
        if (meta != null && meta.id.isNotBlank()) {
            return callResident(meta, method, args, priority, gateWaitMs)
        }
        return callEphemeral(content, method, args, userVars, priority, gateWaitMs)
    }

    /** 直链探活失败/失效时清源缓存，避免死链在 TTL 内反复命中。 */
    fun invalidateMediaSource(pluginId: String, itemJson: String, quality: String) {
        if (itemJson.isBlank()) return
        MediaSourceCache.invalidate(
            pluginId, MediaSourceCache.itemIdOf(itemJson, "", ""), quality,
        )
    }

    // ---------- 常驻实例池（对齐官方：实例常驻、懒加载） ----------

    /** 常驻实例上限：超出按 LRU 淘汰空闲实例（忙的跳过）。 */
    private const val MAX_RESIDENT = 24

    /**
     * 常驻实例卡死退役宽限：放弃等待（12s）后 HTTP 预算（15s）内
     * 多半自然结束；再等 6s 仍不结束就退役重建，不让同插件堵 42s。
     */
    private const val RESIDENT_RECLAIM_GRACE_MS = 6_000L

    private class Resident(
        val id: String,
        val fingerprint: String,
        val qjs: QuickJs,
    ) {
        /** 同插件串行优先级队列：当前曲目插队后台（补全/预热/目录）。 */
        val queue = SerialPriorityQueue()
        @Volatile var loaded = false
        @Volatile var stale = false
        @Volatile var busy = 0
        @Volatile var httpDeadlineNs = 0L
        @Volatile var lastUsedMs = System.currentTimeMillis()
    }

    private val residents = java.util.concurrent.ConcurrentHashMap<String, Resident>()
    private val poolLock = Any()

    /** 内容+userVariables 指纹：任一变化都重建实例（env 注入值随之更新）。 */
    fun fingerprint(meta: PluginStore.Meta): String =
        PluginStore.computeSha256(
            meta.content + "\u0000" +
                meta.userVars.entries.sortedBy { it.key }
                    .joinToString("&") { "${it.key}=${it.value}" },
        )

    private fun residentFor(meta: PluginStore.Meta): Resident? {
        val fp = fingerprint(meta)
        synchronized(poolLock) {
            val existing = residents[meta.id]
            if (existing != null && existing.fingerprint == fp && !existing.stale) {
                return existing
            }
            if (existing != null) {
                residents.remove(meta.id, existing)
                retireLocked(existing)
                MediaSourceCache.invalidatePlugin(meta.id)
            }
            val qjs = runCatching { QuickJs.create(Dispatchers.IO) }.getOrNull()
                ?: return null
            val resident = Resident(meta.id, fp, qjs)
            installHost(qjs, meta.id) { resident.httpDeadlineNs }
            residents[meta.id] = resident
            evictLocked(keepId = meta.id)
            return resident
        }
    }

    /** 退役实例：空闲立即 close；忙则标记 stale，收尾时 close（不并发关引擎）。 */
    private fun retireLocked(r: Resident) {
        r.stale = true
        if (r.busy == 0) runCatching { r.qjs.close() }
    }

    private fun evictLocked(keepId: String) {
        while (residents.size > MAX_RESIDENT) {
            val victim = residents.values
                .filter { it.id != keepId && it.busy == 0 }
                .minByOrNull { it.lastUsedMs } ?: return
            residents.remove(victim.id, victim)
            retireLocked(victim)
            AppLog.i(TAG, "常驻实例 LRU 淘汰 ${victim.id}")
        }
    }

    /**
     * 闲置回收（1.4.30 省电）：关掉超过 [idleMs] 没被调用的常驻实例。
     * 忙的跳过；下次调用 residentFor 懒重建，插件状态（axios defaults
     * 等）重新注入，功能无损，只是首调多一次顶层求值。
     */
    fun evictIdleResidents(idleMs: Long = 5 * 60_000L) {
        val now = System.currentTimeMillis()
        synchronized(poolLock) {
            var evicted = 0
            for (r in residents.values.toList()) {
                if (r.busy == 0 && now - r.lastUsedMs > idleMs) {
                    residents.remove(r.id, r)
                    retireLocked(r)
                    evicted++
                }
            }
            if (evicted > 0) {
                AppLog.i(TAG, "常驻实例闲置回收 $evicted 个，剩余 ${residents.size}")
            }
        }
    }

    /**
     * 插件列表保存后同步常驻池：已删除/内容或变量变化的实例退役、
     * 源缓存清理；仅开关/优先级变化指纹不变，不动实例。
     */
    fun onPluginsSaved(list: List<PluginStore.Meta>) {
        synchronized(poolLock) {
            val byId = list.associateBy { it.id }
            for (r in residents.values.toList()) {
                val meta = byId[r.id]
                if (meta == null || fingerprint(meta) != r.fingerprint) {
                    residents.remove(r.id, r)
                    retireLocked(r)
                    MediaSourceCache.invalidatePlugin(r.id)
                }
            }
        }
    }

    private suspend fun callResident(
        meta: PluginStore.Meta,
        method: String,
        args: JSONArray,
        priority: Boolean,
        gateWaitMs: Long?,
    ): PluginStore.FetchResult = withContext(Dispatchers.IO) {
        val resident = residentFor(meta)
            ?: return@withContext PluginStore.FetchResult(null, "JS 引擎不可用")
        val gateWait = gateWaitMs
            ?: if (priority) PluginStore.GATE_WAIT_PRIORITY_MS
            else PluginStore.GATE_WAIT_MS
        val gateReleased = java.util.concurrent.atomic.AtomicBoolean(true)
        val busyCounted = java.util.concurrent.atomic.AtomicBoolean(false)
        fun releaseGateOnce() {
            if (gateReleased.compareAndSet(false, true)) {
                PluginStore.instanceGate.release(priority)
            }
        }
        val outcome = AbandonableEval.run(
            timeoutMs = PluginStore.SCRIPT_TIMEOUT_MS,
            cleanup = {
                synchronized(poolLock) {
                    if (busyCounted.get()) resident.busy--
                    resident.lastUsedMs = System.currentTimeMillis()
                    if (resident.stale && resident.busy == 0) {
                        runCatching { resident.qjs.close() }
                    }
                }
                releaseGateOnce()
            },
            forceRelease = {
                // 卡死实例：退役并移出池，下次调用建新实例；旧实例
                // 不 close（native 并发关闭风险），自然结束时收尾 close
                AppLog.w(TAG, "$method 常驻实例卡死，退役重建 ${meta.name}")
                synchronized(poolLock) {
                    residents.remove(meta.id, resident)
                    resident.stale = true
                }
                releaseGateOnce()
            },
            forceAfterMs = RESIDENT_RECLAIM_GRACE_MS,
        ) {
            // 先等同插件串行队列再占闸门：排队不占执行名额；
            // 排队超时返回繁忙（不执行过期任务、不计自动关闭）
            if (!resident.queue.acquire(priority, gateWait)) {
                return@run PluginStore.FetchResult(null, "JS 引擎繁忙")
            }
            try {
                // stale 检查与 busy 计数必须同锁原子完成：否则插件更新/
                // 删除的 retire 可能在两者之间看到 busy==0 并 close 引擎，
                // 本次调用随后在已关闭实例上 evaluate。
                val claimed = synchronized(poolLock) {
                    if (resident.stale) {
                        false
                    } else {
                        resident.busy++
                        busyCounted.set(true)
                        true
                    }
                }
                if (!claimed) {
                    return@run PluginStore.FetchResult(null, "MusicFree 插件已删除")
                }
                if (!PluginStore.instanceGate.acquire(gateWait, priority)) {
                    AppLog.w(
                        TAG,
                        "$method JS 引擎繁忙，跳过（priority=$priority " +
                            "wait=${gateWait}ms ${PluginStore.instanceGate.stats()}）",
                    )
                    return@run PluginStore.FetchResult(null, "JS 引擎繁忙")
                }
                gateReleased.set(false)
                resident.httpDeadlineNs = System.nanoTime() +
                    (PluginStore.SCRIPT_TIMEOUT_MS + 3_000L) * 1_000_000L
                if (!resident.loaded) {
                    val varsJson = JSONObject().apply {
                        meta.userVars.forEach { (k, v) -> put(k, v) }
                    }.toString()
                    resident.qjs.evaluate<Any?>(
                        bootstrap(varsJson), "musicfree-bootstrap.js",
                    )
                    resident.qjs.evaluate<Any?>(
                        "(function(module,exports,require,__musicfree_require,console,env,URL,process){\n" +
                            meta.content +
                            "\n})(globalThis.__mfModule,globalThis.__mfModule.exports," +
                            "globalThis.__mfRequire,globalThis.__mfRequire,globalThis.console," +
                            "globalThis.__mfEnv,globalThis.URL,globalThis.process);",
                        "musicfree-plugin.js",
                    )
                    resident.loaded = true
                    AppLog.i(TAG, "常驻实例已加载 ${meta.name}")
                }
                val raw = resident.qjs.evaluate<String?>(
                    "await __mfCall(${JSONObject.quote(method)}, " +
                        "${JSONObject.quote(args.toString())})",
                    "musicfree-call.js",
                )
                if (raw.isNullOrBlank() || raw == "null" || raw == "undefined") {
                    PluginStore.FetchResult(null, "MusicFree 插件无返回")
                } else {
                    PluginStore.FetchResult(raw, "MusicFree 插件")
                }
            } finally {
                resident.queue.release()
            }
        }
        when (outcome) {
            is AbandonableEval.Outcome.Completed -> outcome.value
            is AbandonableEval.Outcome.TimedOut -> {
                AppLog.w(TAG, "$method 超时，常驻实例后台收尾 ${meta.name}")
                PluginStore.FetchResult(null, "插件超时")
            }
            is AbandonableEval.Outcome.Failed -> {
                val msg = outcome.error.message?.take(200) ?: "未知"
                AppLog.w(TAG, "$method 异常: $msg")
                // 加载/执行异常后实例状态不可信：退役，下次重建
                synchronized(poolLock) {
                    residents.remove(meta.id, resident)
                    retireLocked(resident)
                }
                PluginStore.FetchResult(null, "插件异常: $msg")
            }
        }
    }

    /** 临时实例调用（导入校验）：跑一遍插件并调用方法，返回 JSON 结果。 */
    private suspend fun callEphemeral(
        content: String,
        method: String,
        args: JSONArray,
        userVars: Map<String, String>,
        priority: Boolean,
        gateWaitMs: Long? = null,
    ): PluginStore.FetchResult = withContext(Dispatchers.IO) {
        val gateWait = gateWaitMs
            ?: if (priority) PluginStore.GATE_WAIT_PRIORITY_MS
            else PluginStore.GATE_WAIT_MS
        if (!PluginStore.instanceGate.acquire(gateWait, priority)) {
            AppLog.w(
                TAG,
                "$method JS 引擎繁忙，跳过（priority=$priority " +
                    "wait=${gateWait}ms ${PluginStore.instanceGate.stats()}）",
            )
            return@withContext PluginStore.FetchResult(null, "JS 引擎繁忙")
        }
        val qjs = runCatching { QuickJs.create(Dispatchers.IO) }.getOrNull()
        if (qjs == null) {
            PluginStore.instanceGate.release(priority)
            return@withContext PluginStore.FetchResult(null, "JS 引擎不可用")
        }
        // 名额只释放一次：正常结束 cleanup 释放；卡死宽限回收只释放
        // 名额不 close，晚结束时 cleanup 只 close 不重复释放
        val gateReleased = java.util.concurrent.atomic.AtomicBoolean(false)
        fun releaseGateOnce() {
            if (gateReleased.compareAndSet(false, true)) {
                PluginStore.instanceGate.release(priority)
            }
        }
        val outcome = AbandonableEval.run(
            timeoutMs = PluginStore.SCRIPT_TIMEOUT_MS,
            cleanup = {
                runCatching { qjs.close() }
                releaseGateOnce()
            },
            forceRelease = {
                AppLog.w(
                    TAG,
                    "$method 实例卡死宽限回收闸门名额（不 close 引擎）" +
                        PluginStore.instanceGate.stats(),
                )
                releaseGateOnce()
            },
            forceAfterMs = PluginStore.GATE_RECLAIM_GRACE_MS,
        ) {
            // HTTP 总预算 = 脚本超时 + 3s 收尾：放弃等待后请求尽快失败，
            // 实例自然结束释放名额，不再占闸门数分钟
            val httpDeadlineNs = System.nanoTime() +
                (PluginStore.SCRIPT_TIMEOUT_MS + 3_000L) * 1_000_000L
            installHost(qjs, "") { httpDeadlineNs }
            val varsJson = JSONObject().apply {
                userVars.forEach { (k, v) -> put(k, v) }
            }.toString()
            qjs.evaluate<Any?>(bootstrap(varsJson), "musicfree-bootstrap.js")
            // CommonJS 包裹：顶层 return/this 语义与 Node 模块一致
            qjs.evaluate<Any?>(
                "(function(module,exports,require,__musicfree_require,console,env,URL,process){\n" +
                    content +
                    "\n})(globalThis.__mfModule,globalThis.__mfModule.exports," +
                    "globalThis.__mfRequire,globalThis.__mfRequire,globalThis.console," +
                    "globalThis.__mfEnv,globalThis.URL,globalThis.process);",
                "musicfree-plugin.js",
            )
            val raw = qjs.evaluate<String?>(
                "await __mfCall(${JSONObject.quote(method)}, ${JSONObject.quote(args.toString())})",
                "musicfree-call.js",
            )
            if (raw.isNullOrBlank() || raw == "null" || raw == "undefined") {
                PluginStore.FetchResult(null, "MusicFree 插件无返回")
            } else {
                PluginStore.FetchResult(raw, "MusicFree 插件")
            }
        }
        when (outcome) {
            is AbandonableEval.Outcome.Completed -> outcome.value
            is AbandonableEval.Outcome.TimedOut -> {
                AppLog.w(TAG, "$method 超时，后台实例自然收尾")
                PluginStore.FetchResult(null, "插件超时")
            }
            is AbandonableEval.Outcome.Failed -> {
                val msg = outcome.error.message?.take(200) ?: "未知"
                AppLog.w(TAG, "$method 异常: $msg")
                PluginStore.FetchResult(null, "插件异常: $msg")
            }
        }
    }

    /** 插件 HTTP 并发上限：聚合插件一次打十几个源、聚合搜索打全部
     *  插件，无上限会爆 IO 线程；官方 OkHttp dispatcher 同理限流。 */
    private val httpSemaphore = kotlinx.coroutines.sync.Semaphore(32)

    private fun installHost(
        qjs: QuickJs,
        pluginId: String,
        httpDeadlineNs: () -> Long,
    ) {
        // 异步宿主函数：插件 Promise.all/竞速真并行。此前同步 HTTP 把
        // 聚合插件的多源竞速串行化，单源 1-4.5s、十源串行必超插件
        // 截止时间与脚本超时，表现为「完全播放不了」。
        qjs.asyncFunction<String>("__mfHttp") { args ->
            val reqJson = args.getOrNull(0) as? String ?: "{}"
            val resp = httpSemaphore.withPermit {
                withContext(Dispatchers.IO) {
                    PluginStore.httpRequest(reqJson, httpDeadlineNs(), pluginId)
                }
            }
            JSONObject()
                .put("statusCode", resp.statusCode)
                .put("body", resp.body)
                .put("bodyBase64", resp.bodyBase64)
                .put("finalUrl", resp.finalUrl)
                .put("headers", JSONObject().apply {
                    resp.headers.forEach { (k, v) -> put(k, v) }
                })
                .apply {
                    if (resp.statusCode == 0) {
                        put("error", resp.error.ifBlank { "网络请求失败" })
                    }
                }
                .toString()
        }
        // 真定时器：此前 setTimeout 立即执行，插件的竞速超时 Promise
        // 瞬间获胜、delay/退避全失效
        qjs.asyncFunction<String>("__mfDelay") { args ->
            val ms = ((args.getOrNull(0) as? Number)?.toLong() ?: 0L)
                .coerceIn(0L, 30_000L)
            if (ms > 0) kotlinx.coroutines.delay(ms)
            ""
        }
        qjs.function("__mfLog") { args ->
            val line = args.getOrNull(0) as? String
            if (line != null) {
                while (PluginStore.lastConsole.size >= 20) PluginStore.lastConsole.poll()
                PluginStore.lastConsole.offer(line)
            }
            null
        }
        // __mfCrypto(op, dataB64, keyB64) -> hex；op: md5/sha1/sha256/sha512/hmac*
        qjs.function("__mfCrypto") { args ->
            cryptoHex(
                args.getOrNull(0) as? String ?: "",
                b64(args.getOrNull(1) as? String ?: ""),
                b64(args.getOrNull(2) as? String ?: ""),
            )
        }
        // __mfAes(mode,pad,encrypt,dataB64,keyB64,ivB64) -> base64
        qjs.function("__mfAes") { args ->
            aes(
                args.getOrNull(0) as? String ?: "CBC",
                args.getOrNull(1) as? String ?: "Pkcs7",
                (args.getOrNull(2) as? Number)?.toInt() != 0,
                b64(args.getOrNull(3) as? String ?: ""),
                b64(args.getOrNull(4) as? String ?: ""),
                b64(args.getOrNull(5) as? String ?: ""),
            )
        }
        qjs.function("__mfRandomBytes") { args ->
            val n = ((args.getOrNull(0) as? Number)?.toInt() ?: 16).coerceIn(1, 256)
            Base64.getEncoder().encodeToString(
                ByteArray(n).also { java.security.SecureRandom().nextBytes(it) },
            )
        }
    }

    private fun b64(s: String): ByteArray =
        runCatching { Base64.getDecoder().decode(s) }.getOrDefault(ByteArray(0))

    private fun cryptoHex(op: String, data: ByteArray, key: ByteArray): String =
        runCatching {
            val bytes = when (op) {
                "md5" -> MessageDigest.getInstance("MD5").digest(data)
                "sha1" -> MessageDigest.getInstance("SHA-1").digest(data)
                "sha256" -> MessageDigest.getInstance("SHA-256").digest(data)
                "sha512" -> MessageDigest.getInstance("SHA-512").digest(data)
                "hmacmd5", "hmacsha1", "hmacsha256", "hmacsha512" -> {
                    val algo = when (op) {
                        "hmacmd5" -> "HmacMD5"
                        "hmacsha1" -> "HmacSHA1"
                        "hmacsha256" -> "HmacSHA256"
                        else -> "HmacSHA512"
                    }
                    Mac.getInstance(algo).apply {
                        init(SecretKeySpec(key, algo))
                    }.doFinal(data)
                }
                else -> ByteArray(0)
            }
            bytes.joinToString("") { "%02x".format(it) }
        }.getOrDefault("")

    private fun aes(
        mode: String,
        pad: String,
        encrypt: Boolean,
        data: ByteArray,
        key: ByteArray,
        iv: ByteArray,
    ): String = runCatching {
        val transformation = when {
            mode.equals("ECB", true) && pad.equals("NoPadding", true) -> "AES/ECB/NoPadding"
            mode.equals("ECB", true) -> "AES/ECB/PKCS5Padding"
            pad.equals("NoPadding", true) || pad.equals("ZeroPadding", true) ->
                "AES/CBC/NoPadding"
            else -> "AES/CBC/PKCS5Padding"
        }
        var input = data
        if (transformation.endsWith("NoPadding") && encrypt) {
            // ZeroPadding/NoPadding 加密补零到块长（CryptoJS 语义）
            val rem = input.size % 16
            if (rem != 0) input = input + ByteArray(16 - rem)
        }
        val cipher = Cipher.getInstance(transformation)
        val keySpec = SecretKeySpec(key, "AES")
        val cipherMode = if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE
        if (transformation.startsWith("AES/ECB")) {
            cipher.init(cipherMode, keySpec)
        } else {
            cipher.init(cipherMode, keySpec, IvParameterSpec(iv.copyOf(16)))
        }
        Base64.getEncoder().encodeToString(cipher.doFinal(input))
    }.getOrDefault("")

    private fun bootstrap(userVarsJson: String): String =
        BOOTSTRAP.replace("__MF_USER_VARS__", userVarsJson)
            .replace("__MF_HOST_VERSION__", HOST_APP_VERSION)

    private val BOOTSTRAP = """
(function(){
  // ---- 字节工具 ----
  function utf8Bytes(str){ var out=[]; str=String(str);
    for(var i=0;i<str.length;i++){ var c=str.charCodeAt(i);
      if(c<128) out.push(c);
      else if(c<2048){ out.push((c>>6)|192); out.push((c&63)|128); }
      else if(c>=55296&&c<56320&&i+1<str.length){ var c2=str.charCodeAt(++i);
        var cp=65536+((c-55296)*1024)+(c2-56320);
        out.push((cp>>18)|240); out.push(((cp>>12)&63)|128);
        out.push(((cp>>6)&63)|128); out.push((cp&63)|128); }
      else { out.push((c>>12)|224); out.push(((c>>6)&63)|128); out.push((c&63)|128); } }
    return out; }
  function bytesUtf8(bytes){ var out='',i=0;
    while(i<bytes.length){ var b=bytes[i];
      if(b<128){ out+=String.fromCharCode(b); i++; }
      else if(b>=192&&b<224){ out+=String.fromCharCode(((b&31)<<6)|(bytes[i+1]&63)); i+=2; }
      else if(b>=224&&b<240){ out+=String.fromCharCode(((b&15)<<12)|((bytes[i+1]&63)<<6)|(bytes[i+2]&63)); i+=3; }
      else { var cp=((b&7)<<18)|((bytes[i+1]&63)<<12)|((bytes[i+2]&63)<<6)|(bytes[i+3]&63);
        cp-=65536; out+=String.fromCharCode(55296+(cp>>10),56320+(cp&1023)); i+=4; } }
    return out; }
  var B64='ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/';
  function bytesB64(bytes){ var out='';
    for(var i=0;i<bytes.length;i+=3){ var b0=bytes[i];
      var b1=i+1<bytes.length?bytes[i+1]:0, b2=i+2<bytes.length?bytes[i+2]:0;
      out+=B64[b0>>2]; out+=B64[((b0&3)<<4)|(b1>>4)];
      out+=i+1<bytes.length?B64[((b1&15)<<2)|(b2>>6)]:'=';
      out+=i+2<bytes.length?B64[b2&63]:'='; }
    return out; }
  function b64Bytes(s){ s=String(s).replace(/[^A-Za-z0-9+/=]/g,''); var out=[];
    for(var i=0;i<s.length;i+=4){ var e=[0,1,2,3].map(function(j){ return B64.indexOf(s[i+j]||'='); });
      out.push(((e[0]<<2)|(e[1]>>4))&255);
      if(s[i+2]&&s[i+2]!=='=') out.push((((e[1]&15)<<4)|(e[2]>>2))&255);
      if(s[i+3]&&s[i+3]!=='=') out.push((((e[2]&3)<<6)|e[3])&255); }
    return out; }
  function hexBytes(s){ s=String(s); var out=[];
    for(var i=0;i+1<s.length;i+=2) out.push(parseInt(s.substr(i,2),16)&255); return out; }
  function bytesHex(bytes){ return bytes.map(function(b){ return ('0'+b.toString(16)).slice(-2); }).join(''); }

  globalThis.console={
    log:function(){ __mfLog(Array.prototype.slice.call(arguments).join(' ')); },
    warn:function(){ __mfLog('[warn] '+Array.prototype.slice.call(arguments).join(' ')); },
    error:function(){ __mfLog('[error] '+Array.prototype.slice.call(arguments).join(' ')); },
    info:function(){ __mfLog('[info] '+Array.prototype.slice.call(arguments).join(' ')); },
    debug:function(){}
  };
  // 真定时器（宿主 __mfDelay 异步等待）：立即执行会让插件竞速的
  // 超时 Promise 瞬间获胜、delay/退避失效
  var __mfTimers={}; var __mfTimerSeq=0;
  globalThis.setTimeout=function(fn,ms){ var id=++__mfTimerSeq;
    __mfTimers[id]=1;
    var args=Array.prototype.slice.call(arguments,2);
    Promise.resolve(__mfDelay(Math.max(0,ms||0))).then(function(){
      if(__mfTimers[id]){ delete __mfTimers[id];
        try{ fn&&fn.apply(null,args); }
        catch(e){ __mfLog('[setTimeout err] '+(e&&e.message)); } } });
    return id; };
  globalThis.clearTimeout=function(id){ delete __mfTimers[id]; };
  globalThis.setInterval=function(fn,ms){ var id=++__mfTimerSeq;
    __mfTimers[id]=1;
    var args=Array.prototype.slice.call(arguments,2); var n=0;
    (function loop(){ if(!__mfTimers[id]||++n>1000) return;
      Promise.resolve(__mfDelay(Math.max(1,ms||0))).then(function(){
        if(__mfTimers[id]){
          try{ fn&&fn.apply(null,args); }catch(e){}
          loop(); } }); })();
    return id; };
  globalThis.clearInterval=function(id){ delete __mfTimers[id]; };
  globalThis.process={ env:{}, platform:'android', version:'', nextTick:function(fn){ fn&&fn(); } };
  globalThis.__mfEnv={ userVariables: __MF_USER_VARS__,
    getUserVariables:function(){ return __MF_USER_VARS__; },
    appVersion:'__MF_HOST_VERSION__', os:'android', lang:'zh-CN',
    capabilities:{ structuredLyric:false } };
  // 官方全局 fetch：同步 HTTP 层模拟，返回 Promise<Response> 常用面
  globalThis.fetch=function(url,opts){
    opts=opts||{};
    var headers={};
    if(opts.headers){ if(typeof opts.headers.forEach==='function')
        opts.headers.forEach(function(v,k){ headers[k]=v; });
      else Object.keys(opts.headers).forEach(function(k){
        headers[k]=opts.headers[k]; }); }
    var body='',bodyBase64='';
    if(typeof opts.body==='string') body=opts.body;
    else if(opts.body instanceof ArrayBuffer)
      bodyBase64=bytesB64(Array.from(new Uint8Array(opts.body)));
    else if(opts.body&&ArrayBuffer.isView(opts.body))
      bodyBase64=bytesB64(Array.from(new Uint8Array(
        opts.body.buffer,opts.body.byteOffset,opts.body.byteLength)));
    else if(opts.body) body=JSON.stringify(opts.body);
    return Promise.resolve(__mfHttp(JSON.stringify({ url:String(url),
      options:{ method:(opts.method||'GET').toUpperCase(),
        headers:headers, body:body, bodyBase64:bodyBase64,
        timeout:opts.timeout||0,
        maxRedirects:opts.redirect==='manual'?0:undefined } })))
      .then(function(raw){
        var r; try{ r=JSON.parse(raw); }
        catch(e){ r={statusCode:0,body:'',error:String(e)}; }
        if(r.error) throw new Error(r.error);
        var text=r.body||'', hdrs=r.headers||{};
        return { ok:r.statusCode>=200&&r.statusCode<300,
          status:r.statusCode||0, statusText:'',
          url:r.finalUrl||String(url),
          redirected:!!(r.finalUrl&&r.finalUrl!==String(url)),
          headers:{ get:function(k){
              return hdrs[String(k).toLowerCase()]||null; },
            has:function(k){ return String(k).toLowerCase() in hdrs; },
            forEach:function(fn){ Object.keys(hdrs).forEach(
              function(k){ fn(hdrs[k],k); }); },
            entries:function(){ return Object.keys(hdrs).map(
              function(k){ return [k,hdrs[k]]; })[Symbol.iterator](); } },
          text:function(){ return Promise.resolve(text); },
          json:function(){ return Promise.resolve(JSON.parse(text)); },
          arrayBuffer:function(){ return Promise.resolve(
            new Uint8Array(b64Bytes(r.bodyBase64||'')).buffer); },
          blob:function(){ return Promise.resolve(
            new Uint8Array(b64Bytes(r.bodyBase64||'')).buffer); } };
      });
  };
  globalThis.env=globalThis.__mfEnv;

  // ---- URL 最小实现（QuickJS 无内置 URL）----
  function MFURL(url, base){
    var s=String(url);
    if(base && !/^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(s)){
      var b=new MFURL(base);
      if(s.indexOf('//')===0) s=b.protocol+s;
      else if(s.charAt(0)==='/') s=b.origin+s;
      else s=b.origin+b.pathname.replace(/[^/]*$/,'')+s;
    }
    var m=s.match(/^([a-zA-Z][a-zA-Z0-9+.-]*:)\/\/([^/?#]*)([^?#]*)(\?[^#]*)?(#.*)?$/);
    if(!m) throw new Error('Invalid URL: '+s);
    this.protocol=m[1]; this.host=m[2]; this.hostname=m[2].split(':')[0];
    this.port=m[2].split(':')[1]||''; this.pathname=m[3]||'/';
    this.search=m[4]||''; this.hash=m[5]||'';
    this.origin=this.protocol+'//'+this.host;
    this.href=this.origin+this.pathname+this.search+this.hash;
    var params={};
    this.search.replace(/^\?/,'').split('&').forEach(function(p){
      if(!p) return; var i=p.indexOf('=');
      var k=decodeURIComponent(i<0?p:p.slice(0,i));
      params[k]=decodeURIComponent(i<0?'':p.slice(i+1).replace(/\+/g,' ')); });
    this.searchParams={ get:function(k){ return k in params?params[k]:null; },
      has:function(k){ return k in params; },
      toString:function(){ return Object.keys(params).map(function(k){
        return encodeURIComponent(k)+'='+encodeURIComponent(params[k]); }).join('&'); } };
  }
  MFURL.prototype.toString=function(){ return this.href; };
  globalThis.URL=MFURL;
  globalThis.URLSearchParams=function(init){
    var params={};
    if(typeof init==='string') init.replace(/^\?/,'').split('&').forEach(function(p){
      if(!p) return; var i=p.indexOf('=');
      params[decodeURIComponent(i<0?p:p.slice(0,i))]=
        decodeURIComponent(i<0?'':p.slice(i+1).replace(/\+/g,' ')); });
    else if(init) Object.keys(init).forEach(function(k){ params[k]=String(init[k]); });
    this.get=function(k){ return k in params?params[k]:null; };
    this.set=function(k,v){ params[k]=String(v); };
    this.append=function(k,v){ params[k]=String(v); };
    this.has=function(k){ return k in params; };
    this.toString=function(){ return Object.keys(params).map(function(k){
      return encodeURIComponent(k)+'='+encodeURIComponent(params[k]); }).join('&'); };
  };

  // ---- Buffer 最小实现 ----
  function MFBuffer(bytes){ this._bytes=bytes||[]; this.length=this._bytes.length; }
  MFBuffer.from=function(input, enc){
    if(typeof input==='string'){
      if(enc==='base64') return new MFBuffer(b64Bytes(input));
      if(enc==='hex') return new MFBuffer(hexBytes(input));
      return new MFBuffer(utf8Bytes(input)); }
    if(input instanceof ArrayBuffer) return new MFBuffer(Array.from(new Uint8Array(input)));
    if(Array.isArray(input)||ArrayBuffer.isView(input)) return new MFBuffer(Array.from(input));
    return new MFBuffer([]); };
  MFBuffer.alloc=function(n){ return new MFBuffer(new Array(n).fill(0)); };
  MFBuffer.concat=function(list){ var out=[];
    list.forEach(function(b){ out=out.concat(b._bytes||Array.from(b)); });
    return new MFBuffer(out); };
  MFBuffer.prototype.toString=function(enc){
    if(enc==='base64') return bytesB64(this._bytes);
    if(enc==='hex') return bytesHex(this._bytes);
    return bytesUtf8(this._bytes); };
  globalThis.Buffer=MFBuffer;

  // ---- qs ----
  var qs={
    stringify:function(obj){
      if(!obj) return '';
      return Object.keys(obj).filter(function(k){ return obj[k]!==undefined&&obj[k]!==null; })
        .map(function(k){ var v=obj[k];
          if(Array.isArray(v)) return v.map(function(x){
            return encodeURIComponent(k)+'='+encodeURIComponent(x); }).join('&');
          return encodeURIComponent(k)+'='+encodeURIComponent(v); }).join('&'); },
    parse:function(str){ var out={};
      String(str).replace(/^\?/,'').split('&').forEach(function(p){
        if(!p) return; var i=p.indexOf('=');
        out[decodeURIComponent(i<0?p:p.slice(0,i))]=
          decodeURIComponent(i<0?'':p.slice(i+1).replace(/\+/g,' ')); });
      return out; }
  };

  // ---- he ----
  var he={
    encode:function(s){ return String(s).replace(/&/g,'&amp;').replace(/</g,'&lt;')
      .replace(/>/g,'&gt;').replace(/"/g,'&quot;').replace(/'/g,'&#39;'); },
    decode:function(s){ return String(s)
      .replace(/&#x([0-9a-fA-F]+);/g,function(_,h){ return String.fromCharCode(parseInt(h,16)); })
      .replace(/&#(\d+);/g,function(_,d){ return String.fromCharCode(parseInt(d,10)); })
      .replace(/&quot;/g,'"').replace(/&apos;/g,"'").replace(/&lt;/g,'<')
      .replace(/&gt;/g,'>').replace(/&nbsp;/g,' ').replace(/&amp;/g,'&'); }
  };
  he.escape=he.encode; he.unescape=he.decode;

  // ---- dayjs 轻量 ----
  function dayjs(input){
    var d=input===undefined?new Date():(input instanceof Date?input:new Date(input));
    var api={
      format:function(fmt){ fmt=fmt||'YYYY-MM-DD HH:mm:ss';
        var p=function(n,l){ return ('000'+n).slice(-(l||2)); };
        return fmt.replace('YYYY',p(d.getFullYear(),4)).replace('MM',p(d.getMonth()+1))
          .replace('DD',p(d.getDate())).replace('HH',p(d.getHours()))
          .replace('mm',p(d.getMinutes())).replace('ss',p(d.getSeconds()))
          .replace('SSS',p(d.getMilliseconds(),3)); },
      unix:function(){ return Math.floor(d.getTime()/1000); },
      valueOf:function(){ return d.getTime(); },
      toDate:function(){ return d; },
      add:function(n,unit){ var ms={second:1e3,minute:6e4,hour:36e5,day:864e5}[unit]||0;
        return dayjs(new Date(d.getTime()+n*ms)); },
      subtract:function(n,unit){ return api.add(-n,unit); },
      isBefore:function(o){ return d.getTime()<dayjs(o).valueOf(); },
      isAfter:function(o){ return d.getTime()>dayjs(o).valueOf(); }
    };
    return api;
  }
  dayjs.unix=function(s){ return dayjs(new Date(s*1000)); };

  // ---- big-integer（原生 BigInt 包装）----
  function bigInt(v){ var n=typeof v==='bigint'?v:BigInt(String(v).split('.')[0]||'0');
    var api={ _n:n,
      add:function(o){ return bigInt(n+bigInt(o)._n); },
      subtract:function(o){ return bigInt(n-bigInt(o)._n); },
      multiply:function(o){ return bigInt(n*bigInt(o)._n); },
      divide:function(o){ return bigInt(n/bigInt(o)._n); },
      mod:function(o){ return bigInt(n%bigInt(o)._n); },
      pow:function(o){ return bigInt(n**bigInt(o)._n); },
      modPow:function(e,m){ var r=1n,b=((n%m)+m)%m,ee=bigInt(e)._n,mm=bigInt(m)._n;
        while(ee>0n){ if(ee&1n) r=(r*b)%mm; b=(b*b)%mm; ee>>=1n; } return bigInt(r); },
      compare:function(o){ var x=bigInt(o)._n; return n<x?-1:(n>x?1:0); },
      equals:function(o){ return n===bigInt(o)._n; },
      toString:function(radix){ return n.toString(radix||10); },
      toJSNumber:function(){ return Number(n); },
      valueOf:function(){ return Number(n); }
    };
    return api; }

  // ---- crypto-js 常用面 ----
  function WordArray(bytes){ this._bytes=bytes||[]; this.sigBytes=this._bytes.length;
    this.words=[]; for(var i=0;i<this._bytes.length;i+=4){
      this.words.push(((this._bytes[i]||0)<<24)|((this._bytes[i+1]||0)<<16)|
        ((this._bytes[i+2]||0)<<8)|(this._bytes[i+3]||0)); } }
  WordArray.prototype.toString=function(enc){
    // CryptoJS 语义：无参默认 Hex（签名链依赖，MD5(x).toString() 是 hex）
    if(!enc||enc===CryptoJS.enc.Hex) return bytesHex(this._bytes);
    if(enc===CryptoJS.enc.Base64) return bytesB64(this._bytes);
    if(enc===CryptoJS.enc.Latin1) return this._bytes.map(function(b){
      return String.fromCharCode(b); }).join('');
    return bytesUtf8(this._bytes); };
  function toBytes(v){
    if(v instanceof WordArray) return v._bytes;
    if(typeof v==='string') return utf8Bytes(v);
    if(Array.isArray(v)||ArrayBuffer.isView(v)) return Array.from(v);
    if(v&&v._bytes) return v._bytes;
    return utf8Bytes(String(v)); }
  function hashWord(op,data,key){
    var hex=__mfCrypto(op,bytesB64(toBytes(data)),key?bytesB64(toBytes(key)):'');
    return new WordArray(hexBytes(hex)); }
  function evpKey(password,salt,keyLen,ivLen){
    var out=[],prev=[];
    while(out.length<keyLen+ivLen){
      var hex=__mfCrypto('md5',bytesB64(prev.concat(password).concat(salt)),'');
      prev=hexBytes(hex); out=out.concat(prev); }
    return { key:out.slice(0,keyLen), iv:out.slice(keyLen,keyLen+ivLen) }; }
  var CryptoJS={
    lib:{ WordArray:{ create:function(words,sigBytes){
      if(Array.isArray(words)&&typeof words[0]==='number'&&sigBytes!==undefined){
        var bytes=[]; words.forEach(function(w){
          bytes.push((w>>>24)&255,(w>>>16)&255,(w>>>8)&255,w&255); });
        return new WordArray(bytes.slice(0,sigBytes)); }
      return new WordArray(toBytes(words)); } } },
    enc:{
      Utf8:{ parse:function(s){ return new WordArray(utf8Bytes(s)); },
             stringify:function(wa){ return bytesUtf8(toBytes(wa)); } },
      Hex:{ parse:function(s){ return new WordArray(hexBytes(s)); },
            stringify:function(wa){ return bytesHex(toBytes(wa)); } },
      Base64:{ parse:function(s){ return new WordArray(b64Bytes(s)); },
               stringify:function(wa){ return bytesB64(toBytes(wa)); } },
      Latin1:{ parse:function(s){ return new WordArray(
                 String(s).split('').map(function(c){ return c.charCodeAt(0)&255; })); },
               stringify:function(wa){ return toBytes(wa).map(function(b){
                 return String.fromCharCode(b); }).join(''); } }
    },
    mode:{ CBC:{}, ECB:{}, CFB:{}, OFB:{}, CTR:{} },
    pad:{ Pkcs7:{}, ZeroPadding:{}, NoPadding:{}, AnsiX923:{}, Iso10126:{}, Iso97971:{} },
    MD5:function(d){ return hashWord('md5',d); },
    SHA1:function(d){ return hashWord('sha1',d); },
    SHA256:function(d){ return hashWord('sha256',d); },
    SHA512:function(d){ return hashWord('sha512',d); },
    HmacMD5:function(d,k){ return hashWord('hmacmd5',d,k); },
    HmacSHA1:function(d,k){ return hashWord('hmacsha1',d,k); },
    HmacSHA256:function(d,k){ return hashWord('hmacsha256',d,k); },
    HmacSHA512:function(d,k){ return hashWord('hmacsha512',d,k); },
    AES:{
      encrypt:function(data,key,cfg){
        cfg=cfg||{};
        var mode=cfg.mode===CryptoJS.mode.ECB?'ECB':'CBC';
        var pad=cfg.pad===CryptoJS.pad.ZeroPadding?'ZeroPadding':
          (cfg.pad===CryptoJS.pad.NoPadding?'NoPadding':'Pkcs7');
        var keyBytes,ivBytes=cfg.iv?toBytes(cfg.iv):[],salt=null;
        if(typeof key==='string'){
          salt=b64Bytes(__mfRandomBytes(8));
          var derived=evpKey(utf8Bytes(key),salt,32,16);
          keyBytes=derived.key; if(!cfg.iv) ivBytes=derived.iv;
        } else keyBytes=toBytes(key);
        var outB64=__mfAes(mode,pad,1,bytesB64(toBytes(data)),
          bytesB64(keyBytes),bytesB64(ivBytes));
        var cipherBytes=b64Bytes(outB64);
        var full=salt?utf8Bytes('Salted__').concat(salt).concat(cipherBytes):cipherBytes;
        return { ciphertext:new WordArray(cipherBytes), salt:salt?new WordArray(salt):null,
          key:new WordArray(keyBytes), iv:new WordArray(ivBytes),
          toString:function(){ return bytesB64(full); } }; },
      decrypt:function(data,key,cfg){
        cfg=cfg||{};
        var mode=cfg.mode===CryptoJS.mode.ECB?'ECB':'CBC';
        var pad=cfg.pad===CryptoJS.pad.ZeroPadding?'ZeroPadding':
          (cfg.pad===CryptoJS.pad.NoPadding?'NoPadding':'Pkcs7');
        var cipherBytes;
        if(typeof data==='string') cipherBytes=b64Bytes(data);
        else if(data&&data.ciphertext) cipherBytes=toBytes(data.ciphertext);
        else cipherBytes=toBytes(data);
        var keyBytes,ivBytes=cfg.iv?toBytes(cfg.iv):[];
        if(typeof key==='string'){
          var salt=[];
          if(bytesUtf8(cipherBytes.slice(0,8))==='Salted__'){
            salt=cipherBytes.slice(8,16); cipherBytes=cipherBytes.slice(16); }
          var derived=evpKey(utf8Bytes(key),salt,32,16);
          keyBytes=derived.key; if(!cfg.iv) ivBytes=derived.iv;
        } else keyBytes=toBytes(key);
        var outB64=__mfAes(mode,pad,0,bytesB64(cipherBytes),
          bytesB64(keyBytes),bytesB64(ivBytes));
        return new WordArray(b64Bytes(outB64)); }
    }
  };

  // ---- axios 模拟（异步 HTTP 层，语义对齐真 axios 常用面）----
  // 拦截器真跑（请求逆序/响应顺序）、defaults.headers
  // common+method 合并、transformRequest/Response、paramsSerializer、
  // responseType arraybuffer/blob、headers.get、request.responseURL。
  function mfHeaders(obj){
    var h={};
    if(obj) Object.keys(obj).forEach(function(k){
      if(typeof obj[k]!=='function') h[k.toLowerCase()]=obj[k]; });
    h.get=function(k){ var v=h[String(k).toLowerCase()];
      return v===undefined?null:v; };
    h.has=function(k){ return String(k).toLowerCase() in h; };
    h.set=function(k,v){ h[String(k).toLowerCase()]=v; return h; };
    h.delete=function(k){ delete h[String(k).toLowerCase()]; return h; };
    h.toJSON=function(){ var o={}; Object.keys(h).forEach(function(k){
      if(typeof h[k]!=='function') o[k]=h[k]; }); return o; };
    return h;
  }
  function mergeHeaders(defaults,config,method){
    var out={};
    function put(src){ if(!src) return;
      Object.keys(src).forEach(function(k){
        if(typeof src[k]==='function') return;
        if(src[k]!==undefined&&src[k]!==null) out[k]=src[k]; }); }
    var dh=(defaults&&defaults.headers)||{};
    put(dh.common); put(dh[method.toLowerCase()]); put(dh);
    // dh 本身含 common/get/post 子对象，上面 put(dh) 会把它们当头；
    // 删掉方法名子对象，只保留扁平头
    ['common','get','post','put','patch','delete','head','options']
      .forEach(function(k){ if(out[k]&&typeof out[k]==='object') delete out[k]; });
    var ch=(config&&config.headers)||{};
    if(typeof ch.toJSON==='function') ch=ch.toJSON();
    put(ch);
    return out;
  }
  function bodyOf(config,headers){
    var data=config.data;
    if(data===undefined||data===null) return {body:'',bodyBase64:''};
    if(typeof data==='string') return {body:data,bodyBase64:''};
    if(data instanceof ArrayBuffer)
      return {body:'',bodyBase64:bytesB64(Array.from(new Uint8Array(data)))};
    if(ArrayBuffer.isView(data))
      return {body:'',bodyBase64:bytesB64(Array.from(
        new Uint8Array(data.buffer,data.byteOffset,data.byteLength)))};
    if(data&&data._bytes) return {body:'',bodyBase64:bytesB64(data._bytes)};
    if(typeof URLSearchParams!=='undefined'&&data instanceof URLSearchParams){
      if(!headers['Content-Type']&&!headers['content-type'])
        headers['Content-Type']='application/x-www-form-urlencoded;charset=utf-8';
      return {body:data.toString(),bodyBase64:''}; }
    var ct=headers['Content-Type']||headers['content-type']||'';
    if(ct.indexOf('application/x-www-form-urlencoded')>=0)
      return {body:qs.stringify(data),bodyBase64:''};
    if(!ct) headers['Content-Type']='application/json';
    return {body:JSON.stringify(data),bodyBase64:''};
  }
  function dispatchRequest(defaults,config){
    var method=(config.method||'get').toUpperCase();
    var url=config.url||'';
    if(config.baseURL&&!/^https?:\/\//i.test(url))
      url=config.baseURL.replace(/\/$/,'')+'/'+url.replace(/^\//,'');
    if(config.params){
      var q=typeof config.paramsSerializer==='function'
        ? config.paramsSerializer(config.params)
        : (config.paramsSerializer&&config.paramsSerializer.serialize
            ? config.paramsSerializer.serialize(config.params)
            : qs.stringify(config.params));
      if(q) url+=(url.indexOf('?')>=0?'&':'?')+q; }
    var headers=mergeHeaders(defaults,config,method);
    var data=config.data;
    if(config.transformRequest){
      var trs=Array.isArray(config.transformRequest)
        ? config.transformRequest : [config.transformRequest];
      trs.forEach(function(fn){ data=fn(data,mfHeaders(headers)); });
      config=Object.assign({},config,{data:data}); }
    var b=(method==='GET'||method==='HEAD')
      ? {body:'',bodyBase64:''} : bodyOf(config,headers);
    return Promise.resolve(__mfHttp(JSON.stringify({ url:url,
      options:{ method:method, headers:headers, body:b.body,
        bodyBase64:b.bodyBase64, timeout:config.timeout||0,
        maxRedirects:config.maxRedirects } }))).then(function(raw){
      var r; try{ r=JSON.parse(raw); }
      catch(e){ r={statusCode:0,body:'',error:String(e)}; }
      var respData=r.body||'';
      if(config.responseType==='arraybuffer'||config.responseType==='blob'){
        respData=new Uint8Array(b64Bytes(r.bodyBase64||'')).buffer; }
      else if(config.responseType!=='text'&&config.responseType!=='stream'){
        try{ respData=JSON.parse(respData); }catch(e){} }
      if(config.transformResponse){
        var tps=Array.isArray(config.transformResponse)
          ? config.transformResponse : [config.transformResponse];
        tps.forEach(function(fn){ respData=fn(respData,mfHeaders(r.headers),r.statusCode); }); }
      var resp={ data:respData, status:r.statusCode||0, statusText:'',
        headers:mfHeaders(r.headers||{}), config:config,
        request:{ responseURL:r.finalUrl||url,
          res:{ responseUrl:r.finalUrl||url } } };
      var validate=config.validateStatus||
        function(s){ return s>=200&&s<300; };
      if(r.error||!validate(resp.status)){
        var err=new Error(r.error||
          ('Request failed with status code '+resp.status));
        err.response=r.error?undefined:resp;
        err.config=config; err.isAxiosError=true;
        err.code=r.error?(String(r.error).indexOf('超时')>=0
          ? 'ECONNABORTED' : 'ERR_NETWORK')
          : (resp.status>=500?'ERR_BAD_RESPONSE':'ERR_BAD_REQUEST');
        err.request=resp.request;
        err.toJSON=function(){ return { message:err.message,
          name:err.name, code:err.code, status:resp.status }; };
        throw err; }
      return resp;
    });
  }
  function makeAxios(defaults,reqInterceptors,respInterceptors){
    defaults=defaults||{};
    reqInterceptors=reqInterceptors||[];
    respInterceptors=respInterceptors||[];
    function request(config){
      if(typeof config==='string')
        config=Object.assign({},arguments[1]||{},{url:config});
      config=Object.assign({},defaults,config||{});
      config.headers=mergeHeaders(defaults,config,
        (config.method||'get').toUpperCase());
      var chain=[function(cfg){ return dispatchRequest(defaults,cfg); },
        undefined];
      reqInterceptors.forEach(function(it){
        chain.unshift(it.onFulfilled,it.onRejected); });
      respInterceptors.forEach(function(it){
        chain.push(it.onFulfilled,it.onRejected); });
      var promise=Promise.resolve(config);
      while(chain.length) promise=promise.then(chain.shift(),chain.shift());
      return promise;
    }
    var fn=function(){ return request.apply(null,arguments); };
    fn.request=request;
    ['get','delete','head','options'].forEach(function(m){
      fn[m]=function(url,config){ return request(
        Object.assign({},config||{},{url:url,method:m})); }; });
    ['post','put','patch'].forEach(function(m){
      fn[m]=function(url,data,config){ return request(
        Object.assign({},config||{},{url:url,method:m,data:data})); }; });
    fn.create=function(d){
      // 子实例以当前 defaults 为底（插件常先改 defaults 再 create）
      var merged=Object.assign({},defaults,d||{});
      merged.headers=Object.assign({},defaults.headers||{},
        (d&&d.headers)||{});
      return makeAxios(merged); };
    fn.defaults=defaults;
    if(!fn.defaults.headers) fn.defaults.headers={};
    if(!fn.defaults.headers.common)
      fn.defaults.headers.common={ Accept:'application/json, text/plain, */*' };
    fn.interceptors={
      request:{ use:function(f,r){ reqInterceptors.push(
          {onFulfilled:f,onRejected:r}); return reqInterceptors.length; },
        eject:function(id){ if(reqInterceptors[id-1])
          reqInterceptors[id-1]={}; },
        clear:function(){ reqInterceptors.length=0; } },
      response:{ use:function(f,r){ respInterceptors.push(
          {onFulfilled:f,onRejected:r}); return respInterceptors.length; },
        eject:function(id){ if(respInterceptors[id-1])
          respInterceptors[id-1]={}; },
        clear:function(){ respInterceptors.length=0; } } };
    fn.all=function(p){ return Promise.all(p); };
    fn.spread=function(f){ return function(arr){ return f.apply(null,arr); }; };
    fn.isAxiosError=function(e){ return !!(e&&e.isAxiosError); };
    fn.isCancel=function(e){ return !!(e&&e.__CANCEL__); };
    fn.CancelToken=function(executor){
      var self=this; this.promise=new Promise(function(res){ self._res=res; });
      executor(function(msg){ self.reason={__CANCEL__:true,message:msg};
        self._res(self.reason); }); };
    fn.CancelToken.source=function(){ var cancel;
      var token=new fn.CancelToken(function(c){ cancel=c; });
      return { token:token, cancel:cancel }; };
    fn.AxiosHeaders=mfHeaders;
    fn.AxiosError=function(message,code,config,request,response){
      var e=new Error(message); e.code=code; e.config=config;
      e.request=request; e.response=response; e.isAxiosError=true;
      return e; };
    fn.getUri=function(config){ config=Object.assign({},defaults,config||{});
      var url=config.url||'';
      if(config.baseURL&&!/^https?:\/\//i.test(url))
        url=config.baseURL.replace(/\/$/,'')+'/'+url.replace(/^\//,'');
      if(config.params){ var q=qs.stringify(config.params);
        if(q) url+=(url.indexOf('?')>=0?'&':'?')+q; }
      return url; };
    fn.default=fn;
    return fn;
  }
  var axios=makeAxios({ timeout:2000, headers:{} });

""".trimIndent() + PluginRequireCompat.JS + """
  // ---- require ----
  var modules={
    'axios':axios, 'crypto-js':CryptoJS, 'qs':qs, 'dayjs':dayjs, 'he':he,
    'big-integer':bigInt, 'cheerio':cheerioModule, 'webdav':webdavModule,
    'crypto':{
      createHash:function(algo){ var chunks=[];
        return { update:function(d){ chunks=chunks.concat(toBytes(d)); return this; },
          digest:function(enc){ var hex=__mfCrypto(
              String(algo).toLowerCase().replace('-',''),bytesB64(chunks),'');
            if(enc==='hex') return hex;
            if(enc==='base64') return bytesB64(hexBytes(hex));
            return new MFBuffer(hexBytes(hex)); } }; },
      createHmac:function(algo,key){ var chunks=[];
        return { update:function(d){ chunks=chunks.concat(toBytes(d)); return this; },
          digest:function(enc){ var hex=__mfCrypto(
              'hmac'+String(algo).toLowerCase().replace('-',''),
              bytesB64(chunks),bytesB64(toBytes(key)));
            if(enc==='hex') return hex;
            if(enc==='base64') return bytesB64(hexBytes(hex));
            return new MFBuffer(hexBytes(hex)); } }; },
      randomBytes:function(n){ return new MFBuffer(b64Bytes(__mfRandomBytes(n))); }
    }
  };
  // 官方宿主同款：require('x').default 补成指向自身（插件常这么写，
  // 缺了就是 TypeError: not a function）
  Object.keys(modules).forEach(function(k){ var m=modules[k];
    if(m&&(typeof m==='object'||typeof m==='function')&&!m.default)
      try{ m.default=m; }catch(e){} });
  var __mfStorageData={};
  var __mfStorage={
    getItem:function(k){ return k in __mfStorageData?__mfStorageData[k]:null; },
    setItem:function(k,v){ __mfStorageData[k]=String(v); },
    removeItem:function(k){ delete __mfStorageData[k]; },
    clear:function(){ __mfStorageData={}; },
    get:function(k){ return __mfStorage.getItem(k); },
    set:function(k,v){ __mfStorage.setItem(k,v); } };
  modules['musicfree/storage']=__mfStorage;
  modules['@musicfree/storage']=__mfStorage;
  modules['@react-native-cookies/cookies']={
    get:function(){ return Promise.resolve({}); },
    set:function(){ return Promise.resolve(true); },
    clearAll:function(){ return Promise.resolve(true); },
    flush:function(){} };
  globalThis.__mfRequire=function(name){
    if(name in modules) return modules[name];
    throw new Error('MuMusic 不支持插件依赖: '+name+
      '（宿主仅内置 axios/cheerio/webdav/crypto-js/qs/dayjs/he/big-integer）');
  };
  globalThis.__mfModule={ exports:{} };

  // 官方旧名别名：hebijunge 等插件只导出旧名（importMusicSheet 等），
  // 官方宿主新旧都认；只认新名会误判「没有插件能解析歌单」，
  // 推荐歌单/歌单详情同理。meta 上报新名，call 时回退旧名。
  var __mfAliases={
    importPlaylist:'importMusicSheet',
    getPlaylistInfo:'getMusicSheetInfo',
    getRecommendPlaylistTags:'getRecommendSheetTags',
    getRecommendPlaylistsByTag:'getRecommendSheetsByTag'
  };
  function __mfFn(p,method){
    if(typeof p[method]==='function') return p[method];
    var alias=__mfAliases[method];
    return alias&&typeof p[alias]==='function'?p[alias]:null;
  }

  globalThis.__mfMeta=async function(){
    var p=globalThis.__mfModule.exports||{};
    if(p && !p.platform && p.default) p=p.default;
    var methods=['search','getMediaSource','getLyric','getMusicInfo','getAlbumInfo',
      'getArtistWorks','getPlaylistInfo','getTopLists','getTopListDetail',
      'getRecommendPlaylistTags','getRecommendPlaylistsByTag','getMusicComments',
      'importMusicItem','importPlaylist']
      .filter(function(m){ return !!__mfFn(p,m); });
    var uv=[];
    if(Array.isArray(p.userVariables)) uv=p.userVariables.map(function(v){
      return typeof v==='string'?{key:v,name:'',hint:''}:
        {key:(v&&v.key)||'',name:(v&&v.name)||'',hint:(v&&v.hint)||''};
    }).filter(function(v){ return !!v.key; });
    return JSON.stringify({ platform:p.platform||'', version:p.version||'',
      author:p.author||'', description:p.description||'',
      srcUrl:p.srcUrl||'', appVersion:p.appVersion||'',
      primaryKey:p.primaryKey||'',
      methods:methods, userVariables:uv });
  };
  globalThis.__mfCall=async function(method,argsJson){
    if(method==='__mfMeta') return await globalThis.__mfMeta();
    var p=globalThis.__mfModule.exports||{};
    if(p && !p.platform && p.default) p=p.default;
    var fn=__mfFn(p,method);
    if(!fn)
      throw new Error('插件未实现方法: '+method);
    var args=JSON.parse(argsJson||'[]');
    var r=await fn.apply(p,args);
    return r===undefined?'null':JSON.stringify(r);
  };
})();
""".trimIndent()
}

/** 插件协议识别（纯函数）：只认 MusicFree；LX 标记单独识别用于拒绝提示。 */
object ScriptProtocol {
    fun detect(content: String): String {
        val hasLx = "globalThis.lx" in content || "lx.on(" in content ||
            "lx.send(" in content
        val hasMf = "module.exports" in content || "exports." in content
        return when {
            hasMf && !hasLx -> MusicFreeHost.PROTOCOL
            hasLx -> "lx"
            hasMf -> MusicFreeHost.PROTOCOL
            else -> "unknown"
        }
    }
}
