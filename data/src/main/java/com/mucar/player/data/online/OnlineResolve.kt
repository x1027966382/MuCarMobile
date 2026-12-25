package com.mucar.player.data.online

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 在线直链解析的竞速编排（MusicFree 插件）。
 *
 * 按健康排序+优先级排好尝试计划，每批最多 4 路并发竞速
 * （滑动窗口，一路结束立即补下一路），谁先出可用直链谁赢，
 * 其余取消。精确尝试 = 搜索命中 item 直接 getMediaSource；
 * 兜底尝试 = 插件自搜（search+getMediaSource），排在精确之后。
 * 播放中途直链失效时，调用方把已失败的 attempt key 传进来排除，
 * 自动换插件重试。
 */
data class ResolveAttempt(
    val pluginId: String,
    val pluginName: String,
    /** 来源键 mf:<platform> */
    val sourceKey: String,
    val itemId: String,
    val platformLabel: String,
    /** true = 无精确 item、让插件自行搜索的兜底尝试，排在精确尝试之后。 */
    val fallbackSearch: Boolean = false,
    /** 插件 priority（越小越靠前），同健康档内排序用。 */
    val priority: Int = 0,
    /** 候选序号（0=主候选），跨候选交错排序用。 */
    val candidateIndex: Int = 0,
    /** 插件声明的最高音质档；null = 未声明，按可能支持处理。 */
    val declaredMaxQuality: String? = null,
    /** 搜索命中原始 item JSON（空 = 插件自搜兜底） */
    val mfItemJson: String = "",
) {
    val key: String get() = "$pluginId|$sourceKey|$itemId|${if (fallbackSearch) 1 else 0}"
}

data class ResolvedOnline(
    val url: String,
    val platformLabel: String,
    val pluginName: String,
    val attemptKey: String,
    val headers: Map<String, String> = emptyMap(),
    /** 解析时请求的音质档位 key */
    val quality: String = DownloadQuality.DEFAULT,
    /** 探活估计的实际音质档位；null = 估不出（见 PlayQuality.estimate）。 */
    val actualQuality: String? = null,
    /** 探活估计的实际平均码率 kbps；0 = 未知。 */
    val actualBitrateKbps: Int = 0,
    /** 探活识别的实际格式（MP3/FLAC/AAC…）；空 = 未知。 */
    val actualFormat: String = "",
) {
    /** 详情页/日志用的实际音质文案。 */
    fun actualQualityLabel(): String = PlayQuality.actualLabel(
        PlayQuality.Estimate(actualQuality, actualBitrateKbps, actualFormat),
        quality,
    )
}

object OnlineResolve {
    const val RACE_WINDOW = 4
    // 1.4.14：单路硬超时 12s。插件内多 API 串行重试+宿主同步 HTTP 时协程
    // 取消打不断，旧 withTimeoutOrNull 要等阻塞结束（实测一路跑 92s 占死
    // 窗口）。现在每路放独立作用域，超时即记失败返回、不等阻塞线程。
    // 尝试硬超时须容纳闸门排队（优先通道 8s）+ 自搜/取链两次调用，
    // 旧 12s 下排队中的尝试没真正执行就被判超时并计自动关闭
    const val ATTEMPT_TIMEOUT_MS = 20_000L
    /** 一轮竞速总预算：精确批与兜底批共享，超了不再开新批。 */
    const val RACE_BUDGET_MS = 40_000L

    /**
     * 竞速总尝试上限（1.4.13）：用户多选导入约 24 个插件全启用时，
     * 尝试达 136-138 路，预算内根本跑不完还狂打接口。精确优先、
     * 按 priority 截断到 48 路。
     */
    const val MAX_ATTEMPTS = 48

    /** 尝试计划 + 截断/去重统计（供日志注明）。 */
    data class Plan(
        val attempts: List<ResolveAttempt>,
        /** 截断前的尝试总数。 */
        val totalBeforeCap: Int,
        /** 同名去重掉的插件数。 */
        val dedupedPlugins: Int,
    )

    /**
     * 同名插件去重（纯函数）：按 priority 排序后同名（trim 后）只留靠前的。
     * 返回 (保留列表, 去重掉的数量)。
     */
    fun dedupePlugins(
        plugins: List<PluginStore.Meta>,
    ): Pair<List<PluginStore.Meta>, Int> {
        val seen = HashSet<String>()
        val kept = mutableListOf<PluginStore.Meta>()
        var dropped = 0
        for (meta in plugins.sortedBy { it.priority }) {
            val key = meta.name.trim().ifBlank { meta.id }
            if (seen.add(key)) kept += meta else dropped++
        }
        return kept to dropped
    }

    /** 尝试上限截断（纯函数）：精确优先（计划本身已排好序），截尾部。 */
    fun capAttempts(
        attempts: List<ResolveAttempt>,
        max: Int = MAX_ATTEMPTS,
    ): List<ResolveAttempt> = attempts.take(max.coerceAtLeast(0))

    /**
     * 生成尝试计划：主候选在前，其余候选按时长接近度排序。
     * 精确尝试只来自 MusicFree 搜索命中（mfScriptId 指向的插件
     * getMediaSource 原始 item）；旧队列里四源候选无精确尝试，
     * 靠全部可用插件的自搜兜底。旧 LX 记录（supported=false）
     * 与未声明 getMediaSource 的插件不进计划。
     */
    fun plan(
        result: OnlineSearch.Result,
        plugins: List<PluginStore.Meta>,
        excludedKeys: Set<String> = emptySet(),
    ): List<ResolveAttempt> = planDetailed(result, plugins, excludedKeys).attempts

    fun planDetailed(
        result: OnlineSearch.Result,
        plugins: List<PluginStore.Meta>,
        excludedKeys: Set<String> = emptySet(),
        healthRecords: Map<String, ScriptHealth.Record> = ScriptHealthStore.records(),
        nowMs: Long = System.currentTimeMillis(),
    ): Plan {
        val (dedupedPlugins, deduped) = dedupePlugins(
            plugins.filter { it.usable && "musicUrl" in it.actions },
        )
        val enabled = dedupedPlugins
        if (enabled.isEmpty()) return Plan(emptyList(), 0, deduped)

        val mainDur = result.durationMs
        val orderedAlt = result.alternates.sortedBy { cand ->
            if (cand.durationMs <= 0L || mainDur <= 0L) Long.MAX_VALUE / 2
            else kotlin.math.abs(cand.durationMs - mainDur)
        }
        val candidates = listOf(
            OnlineSearch.Candidate(
                result.source, result.songId, result.songmid, mainDur,
                mfScriptId = result.mfScriptId, mfItemJson = result.mfItemJson,
                label = result.sourceLabel,
            ),
        ) + orderedAlt

        val exact = mutableListOf<ResolveAttempt>()
        for ((candIndex, cand) in candidates.withIndex()) {
            if (cand.mfScriptId.isBlank()) continue
            val meta = enabled.firstOrNull { it.id == cand.mfScriptId } ?: continue
            val key = meta.sources.firstOrNull() ?: continue
            if (key in meta.disabledPlatforms) continue
            exact += ResolveAttempt(
                pluginId = meta.id,
                pluginName = meta.name,
                sourceKey = key,
                itemId = cand.songId,
                platformLabel = meta.name,
                priority = meta.priority,
                candidateIndex = candIndex,
                declaredMaxQuality = PlayQuality.declaredMax(meta.qualitys[key]),
                mfItemJson = cand.mfItemJson,
            )
        }

        // 兜底自搜：精确已试过的插件不再排自搜（纯属浪费批次与预算）；
        // 其余可用插件各一路自搜，旧四源候选也靠这条路播放。
        val exactPluginIds = exact.map { it.pluginId }.toSet()
        val fallback = mutableListOf<ResolveAttempt>()
        for (meta in enabled) {
            if (meta.id in exactPluginIds) continue
            val key = meta.sources.firstOrNull() ?: continue
            if (key in meta.disabledPlatforms) continue
            fallback += ResolveAttempt(
                pluginId = meta.id,
                pluginName = meta.name,
                sourceKey = key,
                itemId = "",
                platformLabel = meta.name,
                fallbackSearch = true,
                priority = meta.priority,
                declaredMaxQuality = PlayQuality.declaredMax(meta.qualitys[key]),
            )
        }

        val all = (orderExact(exact, healthRecords, nowMs) +
            orderFallback(fallback, healthRecords, nowMs))
            .distinctBy { it.key }
            .filterNot { it.key in excludedKeys }
        return Plan(capAttempts(all), all.size, deduped)
    }

    /**
     * 精确尝试排序（纯函数，1.4.15）：先按「插件+平台」健康档位
     * （近期成功组合最前、连续失败组合最后），同档内跨候选平台交错
     * （每平台按插件 priority 排，轮流取一路），保证前几批就覆盖不同
     * 平台。旧计划平台分块：所有插件的 tx 试完才轮到 kw/wy，40s 预算
     * 耗在死平台上，安妮[kw]/杰翔[wy] 成功组合根本轮不到。
     */
    fun orderExact(
        attempts: List<ResolveAttempt>,
        healthRecords: Map<String, ScriptHealth.Record>,
        nowMs: Long,
    ): List<ResolveAttempt> {
        if (attempts.size <= 1) return attempts
        val byTier = attempts.groupBy {
            ScriptHealth.tierFor(healthRecords, it.pluginName, it.sourceKey, nowMs)
        }
        val out = mutableListOf<ResolveAttempt>()
        for (tier in byTier.keys.sorted()) {
            val lanes = byTier.getValue(tier)
                .groupBy { it.candidateIndex }
                .toSortedMap()
                .values
                .map { lane -> lane.sortedBy { it.priority }.toMutableList() }
            var progressed = true
            while (progressed) {
                progressed = false
                for (lane in lanes) {
                    if (lane.isNotEmpty()) {
                        out += lane.removeAt(0)
                        progressed = true
                    }
                }
            }
        }
        return out
    }

    /**
     * 兜底自搜排序（纯函数）：仍排在精确之后；内部按组合健康档位，
     * 同档按插件 priority、平台名交错，避免同一插件的多个自搜占满一批。
     */
    fun orderFallback(
        attempts: List<ResolveAttempt>,
        healthRecords: Map<String, ScriptHealth.Record>,
        nowMs: Long,
    ): List<ResolveAttempt> {
        if (attempts.size <= 1) return attempts
        return attempts.sortedWith(
            compareBy<ResolveAttempt> {
                ScriptHealth.tierFor(healthRecords, it.pluginName, it.sourceKey, nowMs)
            }.thenBy { it.priority }.thenBy { it.sourceKey },
        )
    }


    /**
     * 滑动窗口竞速：同时 [window] 路并发，一路结束立即补下一路，首个成功即返回并取消同批其余；
     * 单路 [timeoutMs] 硬超时视为失败。全部失败返回 null。
     * [attempt] 抛异常/返回 null 都算失败，不中断整批。
     *
     * 硬超时（1.4.14）：每路尝试放独立作用域 async，批次等待用
     * withTimeoutOrNull 封顶——插件同步阻塞时协程取消打不断，旧写法
     * withTimeoutOrNull 包 attempt 会等阻塞结束（一路实测 92s）。现在
     * 超时即记失败（[onAttemptTimeout]）进下一批，后台阻塞线程不管；
     * 整轮再套 [budgetMs] 总预算硬上限，超时直接返回 null。
     * [onAttemptTimeout] 只在给足 [timeoutMs] 仍未完成时回调（预算截断
     * 的半截尝试不算插件超时，不记健康）。
     *
     * 高音质短等（播放音质选择）：[holdWindowMs] > 0 时，首个成功结果
     * 若 [shouldHold] 判定值得等更高档（入参为当前最佳结果与尚未完成/
     * 未开始的尝试），不立即返回，而是从该时刻起最多再等
     * [holdWindowMs]，期间收集到的成功结果按 [scoreOf] 取最高分
     * （同分先到优先）；等到不再值得等的结果立即返回，窗口到点用已有
     * 最佳——能播优先，等待有硬上限且不超总预算。短等截断的半截尝试
     * 不记超时健康（没给足 [timeoutMs]）。
     */
    suspend fun <T> race(
        attempts: List<ResolveAttempt>,
        window: Int = RACE_WINDOW,
        timeoutMs: Long = ATTEMPT_TIMEOUT_MS,
        budgetMs: Long = RACE_BUDGET_MS,
        onAttemptTimeout: (ResolveAttempt) -> Unit = {},
        onBudgetExceeded: () -> Unit = {},
        holdWindowMs: Long = 0L,
        scoreOf: (T) -> Int = { 0 },
        shouldHold: (T, List<ResolveAttempt>) -> Boolean = { _, _ -> false },
        attempt: suspend (ResolveAttempt) -> T?,
    ): Pair<ResolveAttempt, T>? {
        if (attempts.isEmpty()) return null
        val batchSize = window.coerceAtLeast(1)
        val deadlineNs = System.nanoTime() + budgetMs * 1_000_000L
        // 滑动窗口（替代分批）：一路结束/超时立即补下一路，窗口与 JS 闸门
        // 预留名额对齐（4），头部插件先真正执行；旧分批要等整批最慢的
        // 一路（12s）才开下一批，慢插件占满窗口、预算耗在排队上。
        val winner = withTimeoutOrNull(budgetMs) {
            var best: Pair<ResolveAttempt, T>? = null
            var holdDeadlineNs: Long? = null
            var nextIndex = 0
            // attempt -> (deferred, startNs)
            val active = LinkedHashMap<ResolveAttempt, Pair<kotlinx.coroutines.Deferred<T?>, Long>>()
            fun launchNext() {
                while (active.size < batchSize && nextIndex < attempts.size) {
                    val a = attempts[nextIndex++]
                    val d = CoroutineScope(SupervisorJob() + Dispatchers.IO).async {
                        try {
                            attempt(a)
                        } catch (_: CancellationException) {
                            null
                        } catch (_: Throwable) {
                            null
                        }
                    }
                    active[a] = d to System.nanoTime()
                }
            }
            try {
                launchNext()
                while (active.isNotEmpty()) {
                    val nowNs = System.nanoTime()
                    if (nowNs >= deadlineNs) break
                    val holdLeft = holdDeadlineNs?.let { it - nowNs }
                    if (best != null && holdLeft != null && holdLeft <= 0L) break
                    // 等待上限 = 最近一路的硬超时 / 短等截止 / 总预算，取最小
                    var waitNs = deadlineNs - nowNs
                    holdLeft?.let { waitNs = minOf(waitNs, it) }
                    for ((_, v) in active) {
                        waitNs = minOf(waitNs, v.second + timeoutMs * 1_000_000L - nowNs)
                    }
                    if (waitNs <= 0L) {
                        // 有一路已到硬超时：记超时、移出窗口、补下一路
                        val expired = active.entries.filter {
                            it.value.second + timeoutMs * 1_000_000L <= nowNs
                        }.map { it.key }
                        if (expired.isEmpty()) break
                        for (a in expired) {
                            active.remove(a)?.first?.cancel()
                            if (best == null) onAttemptTimeout(a)
                        }
                        launchNext()
                        continue
                    }
                    val snapshot = active.entries.map { it.key to it.value.first }
                    val done: Pair<ResolveAttempt, T?>? = withTimeoutOrNull(
                        (waitNs / 1_000_000L).coerceAtLeast(1L),
                    ) {
                        select<Pair<ResolveAttempt, T?>> {
                            snapshot.forEach { (a, d) -> d.onAwait { a to it } }
                        }
                    }
                    if (done == null) continue // 到某个截止点，循环顶部处理
                    active.remove(done.first)
                    val value = done.second
                    if (value != null) {
                        if (best == null || scoreOf(value) > scoreOf(best!!.second)) {
                            best = done.first to value
                        }
                        val pending = active.keys.toList() +
                            attempts.drop(nextIndex)
                        if (holdWindowMs <= 0L || !shouldHold(best!!.second, pending)) {
                            break
                        } else if (holdDeadlineNs == null) {
                            holdDeadlineNs = minOf(
                                System.nanoTime() + holdWindowMs * 1_000_000L,
                                deadlineNs,
                            )
                        }
                    }
                    // 已有最佳且未来不再值得等：收工
                    if (best != null && holdDeadlineNs != null) {
                        val pending = active.keys.toList() + attempts.drop(nextIndex)
                        if (pending.isEmpty() || !shouldHold(best!!.second, pending)) break
                    }
                    launchNext()
                }
            } finally {
                active.values.forEach { it.first.cancel() }
            }
            best
        }
        if (winner == null && System.nanoTime() >= deadlineNs) onBudgetExceeded()
        return winner
    }

}
