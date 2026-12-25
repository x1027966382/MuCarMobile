package com.mucar.player.audio

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.mucar.player.data.AppLog
import java.io.File
import java.util.concurrent.Executors

/**
 * 逐曲响度归一化：后台分析 LUFS + 峰值，结果落盘缓存。
 *
 * 铁律：绝不阻塞切歌，也绝不拖垮进程。
 * - 没算完先 0dB 播放，算完通过回调把基础增益平滑下发；
 * - 队列有界：只保留「当前曲 + 下一首」两个目标，快速切歌时旧任务直接丢弃，
 *   正在跑的旧分析被协作取消——旧实现无界排队，每首跳过的歌都要解码一遍，
 *   叠加整曲 PCM 装箱最终 OOM 崩溃（2026-12-22 真机日志）；
 * - 只有分析成功才写缓存。旧实现失败也把 gain=1.0 落盘，等于永久毒化缓存，
 *   那首歌从此再也不会被分析；现在失败只进 10 分钟冷却，之后可重试；
 * - 缓存目录升到 loudness-v2：旧目录里混着失败毒化值和旧算法的错误增益，整批作废。
 * 在线流不分析（直链会过期且解码成本高），直接回调 1f。
 */
object LoudnessNormalizer {

    private const val TAG = "响度均衡"
    private const val MAX_TARGETS = 2 // 当前曲 + 下一首
    private const val MEMORY_CACHE_MAX = 128
    private const val FAILURE_COOLDOWN_MS = 10 * 60_000L

    /** 当前曲优先于预加载的下一首。 */
    const val PRIORITY_CURRENT = 1
    const val PRIORITY_NEXT = 0

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "loudness-norm").apply {
            priority = Thread.MIN_PRIORITY + 1
            isDaemon = true
        }
    }

    private class Task(
        val key: String,
        val uri: String,
        var priority: Int,
        var requestedAt: Long,
        val callbacks: MutableList<(Float) -> Unit> = mutableListOf(),
    )

    private val lock = Any()
    private val memoryCache = object : LinkedHashMap<String, Float>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Float>): Boolean =
            size > MEMORY_CACHE_MAX
    }
    private val failureAt = HashMap<String, Long>()
    private val pending = LinkedHashMap<String, Task>()
    private val desiredKeys = LinkedHashSet<String>()
    @Volatile private var activeKey: String? = null
    private var workerRunning = false

    /**
     * 请求某首歌的基础增益（线性）。缓存命中同步回调；
     * 未命中先回调 1f，后台算完再回调真实值（调用方需校验仍是同一首）。
     * 同一首歌的重复请求会合并回调，不再像旧实现那样直接丢掉后来者。
     */
    fun requestGain(
        context: Context,
        uri: String,
        priority: Int = PRIORITY_CURRENT,
        onGain: (Float) -> Unit,
    ) {
        if (!isLocal(uri)) {
            onGain(1f)
            return
        }
        val ctx = context.applicationContext
        val key = cacheKeyFor(uri)
        synchronized(lock) { memoryCache[key] }?.let {
            onGain(it)
            return
        }
        readDiskCache(ctx, key)?.let { cached ->
            synchronized(lock) { memoryCache[key] = cached }
            onGain(cached)
            return
        }
        onGain(1f)

        synchronized(lock) {
            val failedAt = failureAt[key]
            if (failedAt != null &&
                SystemClock.elapsedRealtime() - failedAt < FAILURE_COOLDOWN_MS
            ) {
                return
            }
            // 目标集合只留最近两个：更早的待分析任务丢弃，正在跑的靠 shouldContinue 取消
            desiredKeys.remove(key)
            desiredKeys.add(key)
            while (desiredKeys.size > MAX_TARGETS) {
                val eldest = desiredKeys.first()
                desiredKeys.remove(eldest)
                pending.remove(eldest)?.let {
                    AppLog.d(TAG, "丢弃过期响度分析任务 key=${eldest.take(8)}")
                }
            }
            val existing = pending[key]
            if (existing != null) {
                existing.callbacks.add(onGain)
                existing.priority = maxOf(existing.priority, priority)
                existing.requestedAt = SystemClock.elapsedRealtime()
            } else if (activeKey == key) {
                // 正在分析同一首：挂到一个待回调任务上，worker 完成后统一通知。
                // 用 priority=-1 标记「只等结果、不重复分析」。
                pending[key] = Task(key, uri, -1, SystemClock.elapsedRealtime())
                    .also { it.callbacks.add(onGain) }
            } else {
                pending[key] = Task(key, uri, priority, SystemClock.elapsedRealtime())
                    .also { it.callbacks.add(onGain) }
            }
            if (!workerRunning) {
                workerRunning = true
                executor.execute { runWorker(ctx) }
            }
        }
    }

    /** 关闭响度均衡时调用：待分析任务全清，正在跑的协作取消。 */
    fun cancelAll() {
        synchronized(lock) {
            pending.clear()
            desiredKeys.clear()
            activeKey = null
        }
    }

    private fun runWorker(ctx: Context) {
        while (true) {
            val task = synchronized(lock) {
                // 先处理「只等结果」的挂靠任务（active 已完成时它们才会被取到），
                // 否则按优先级 + 最近请求优先
                val next = pending.values
                    .filter { it.priority >= 0 }
                    .maxWithOrNull(compareBy<Task> { it.priority }.thenBy { it.requestedAt })
                if (next == null) {
                    workerRunning = false
                    null
                } else {
                    pending.remove(next.key)
                    activeKey = next.key
                    next
                }
            } ?: return

            val startedAt = SystemClock.elapsedRealtime()
            val measured = try {
                LoudnessMeter.measure(ctx, task.uri) {
                    synchronized(lock) { task.key in desiredKeys }
                }
            } catch (e: Exception) {
                AppLog.w(TAG, "响度分析异常: ${e.javaClass.simpleName} ${e.message}")
                null
            }
            val stillDesired = synchronized(lock) { task.key in desiredKeys }

            val callbacks: List<(Float) -> Unit>
            var gain: Float? = null
            synchronized(lock) {
                if (activeKey == task.key) activeKey = null
                // 分析期间又有人请求同一首歌时挂靠的回调，一并通知；
                // priority>=0 的同 key 任务是取消后重新排的新分析，不能被这一轮吞掉
                val waiters = if (pending[task.key]?.priority?.let { it < 0 } == true) {
                    pending.remove(task.key)?.callbacks.orEmpty()
                } else emptyList()
                callbacks = task.callbacks + waiters
                if (measured != null) {
                    gain = LoudnessNormalization.gainLinear(
                        measured.integratedLufs, measured.truePeakDbfs)
                    memoryCache[task.key] = gain
                    failureAt.remove(task.key)
                } else if (stillDesired) {
                    // 真失败（不是被切歌取消）才进冷却，且绝不写缓存毒化
                    if (failureAt.size > 64) failureAt.clear()
                    failureAt[task.key] = SystemClock.elapsedRealtime()
                }
            }

            val finalGain = gain
            if (measured != null && finalGain != null) {
                writeDiskCache(ctx, task.key, finalGain)
                AppLog.i(
                    TAG,
                    "分析完成 lufs=${"%.1f".format(measured.integratedLufs)} " +
                        "peak=${"%.1f".format(measured.truePeakDbfs)} gain=$finalGain " +
                        "analyzed=${"%.0f".format(measured.analyzedSeconds)}s " +
                        "耗时=${SystemClock.elapsedRealtime() - startedAt}ms",
                )
                callbacks.forEach { cb -> runCatching { cb(finalGain) } }
            } else {
                AppLog.d(
                    TAG,
                    "响度分析未完成（${if (stillDesired) "失败进冷却" else "已切歌取消"}）" +
                        "耗时=${SystemClock.elapsedRealtime() - startedAt}ms",
                )
            }
        }
    }

    fun isLocal(uri: String): Boolean {
        val scheme = runCatching { Uri.parse(uri).scheme }.getOrNull()
        return scheme == "content" || scheme == "file" || scheme == null
    }

    private fun cacheKeyFor(uri: String): String {
        var size = 0L
        var mtime = 0L
        runCatching {
            val parsed = Uri.parse(uri)
            val path = if (parsed.scheme == "file") parsed.path else uri
            if (path != null) {
                val f = File(path)
                if (f.exists()) {
                    size = f.length()
                    mtime = f.lastModified()
                }
            }
        }
        return LoudnessNormalization.cacheKey(uri, size, mtime)
    }

    private fun cacheFile(ctx: Context, key: String): File =
        File(File(ctx.filesDir, "loudness-v2").apply { mkdirs() }, "$key.txt")

    private fun readDiskCache(ctx: Context, key: String): Float? = runCatching {
        val f = cacheFile(ctx, key)
        if (!f.exists()) return null
        f.readText().trim().toFloatOrNull()?.coerceIn(0.1f, 2.5f)
    }.getOrNull()

    private fun writeDiskCache(ctx: Context, key: String, gain: Float) {
        runCatching { cacheFile(ctx, key).writeText(gain.toString()) }
    }
}
