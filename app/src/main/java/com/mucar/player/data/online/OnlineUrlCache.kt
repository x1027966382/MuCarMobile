package com.mucar.player.data.online

import com.mucar.player.data.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * 在线直链缓存 + 单飞解析（1.4.6）。
 *
 * 队列里的在线曲目 MediaItem uri 是 mumusic-online:// 引用，ExoPlayer 的
 * ResolvingDataSource 在 loader 线程调用 [resolveBlocking] 换成真实直链。
 * 主播放器 gapless 预备、次级预加载、seek Range 打开会并发命中同一首，
 * 这里用 Deferred 单飞合并，只跑一轮插件竞速。
 * 直链 TTL 15 分钟；播放失效时 [invalidate] 排除失败尝试，下次解析自动换源。
 */
object OnlineUrlCache {
    private const val TAG = "在线直链"
    private const val TTL_MS = 15 * 60_000L
    // 1.4.12：25s 装不下「精确批 + 兜底批」；竞速总预算 40s，这里留 45s。
    private const val RESOLVE_TIMEOUT_MS = 45_000L

    private data class Entry(val resolved: ResolvedOnline, val atMs: Long)

    private val cache = ConcurrentHashMap<String, Entry>()
    private val inFlight = ConcurrentHashMap<String, Deferred<ResolvedOnline?>>()
    private val excluded = ConcurrentHashMap<String, MutableSet<String>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun peek(uri: String): ResolvedOnline? {
        val entry = cache[uri] ?: return null
        if (System.currentTimeMillis() - entry.atMs > TTL_MS) {
            cache.remove(uri, entry)
            return null
        }
        return entry.resolved
    }

    fun isResolved(uri: String): Boolean = peek(uri) != null

    /**
     * 异步预热（切歌前/入队时调用），与 loader 线程共用同一单飞。
     * 单飞 Deferred 若已被取消（用户切歌取消旧竞速），清掉重建，
     * 不能让后续同歌拿到已取消的 Deferred 直接失败。
     */
    suspend fun resolve(ref: OnlineTrackRef, raceWindow: Int = OnlineResolve.RACE_WINDOW): ResolvedOnline? {
        val uri = OnlineTrack.encode(ref)
        peek(uri)?.let { return it }
        while (true) {
            val deferred = inFlight.computeIfAbsent(uri) {
                lateinit var self: Deferred<ResolvedOnline?>
                self = scope.async {
                    try {
                        val excludedKeys = excluded[uri]?.toSet() ?: emptySet()
                        val resolved = OnlineSearch.resolveDetailed(
                            ref.toResult(), excludedKeys,
                            quality = com.mucar.player.data.Prefs.playQuality,
                            allowDowngrade = true,
                            raceWindow = raceWindow,
                            // 窗口 4=当前曲目走优先通道，预热窗口 2 走后台
                            priority = raceWindow >= OnlineResolve.RACE_WINDOW,
                        )
                        if (resolved != null) {
                            cache[uri] = Entry(resolved, System.currentTimeMillis())
                            OnlineHeaders.put(resolved.url, resolved.headers)
                        }
                        resolved
                    } finally {
                        // 只移除自己：被取消后重建的新 Deferred 不能被旧的 finally 误删
                        inFlight.remove(uri, self)
                    }
                }
                self
            }
            if (!deferred.isCancelled) return deferred.await()
            inFlight.remove(uri, deferred)
        }
    }

    /**
     * 取消某首歌未完成的解析（用户切歌/点新歌时调用）：移除单飞并取消，
     * 旧竞速不再与新歌抢资源。已解析缓存不受影响。
     */
    fun cancelResolve(uri: String) {
        inFlight.remove(uri)?.cancel()
    }

    /** loader 线程阻塞解析；失败抛 IOException 让播放器走错误换源。 */
    fun resolveBlocking(uri: String): ResolvedOnline {
        peek(uri)?.let { return it }
        val ref = OnlineTrack.decode(uri)
            ?: throw IOException("在线曲目引用损坏")
        val resolved = runBlocking {
            withTimeoutOrNull(RESOLVE_TIMEOUT_MS) { resolve(ref) }
        } ?: throw IOException(
            "MusicFree 插件未解析到可用直链（未导入插件或全部源失败）" +
                OnlineSearch.lastResolveFailure.takeIf { it.isNotBlank() }
                    ?.let { "：$it" }.orEmpty(),
        )
        AppLog.i(TAG, "直链就绪 ${ref.title} <- ${resolved.pluginName}/${resolved.platformLabel}")
        return resolved
    }

    /** 直链失效：排除该尝试并清缓存，返回是否还有可换的源（未知时 true）。 */
    fun invalidate(uri: String): Boolean {
        val entry = cache.remove(uri) ?: return true
        excluded.getOrPut(uri) {
            java.util.Collections.newSetFromMap(ConcurrentHashMap())
        }.add(entry.resolved.attemptKey)
        // 播放失效的直链清源缓存（attemptKey 首段为插件 id），
        // 否则 maxAge 内换档/重播仍可能命中同死链
        MediaSourceCache.invalidatePlugin(
            entry.resolved.attemptKey.substringBefore('|'),
        )
        AppLog.w(TAG, "直链失效已排除 ${entry.resolved.pluginName}，下次解析换源")
        return true
    }

    /** 手动重播时清掉排除记录，给所有源重新机会。 */
    fun resetExclusions(uri: String) {
        excluded.remove(uri)
    }

    fun seed(uri: String, resolved: ResolvedOnline) {
        cache[uri] = Entry(resolved, System.currentTimeMillis())
        OnlineHeaders.put(resolved.url, resolved.headers)
    }
}
