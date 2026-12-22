package com.mucar.player.data.online

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 在线直链解析的竞速编排（1.4.6）。
 *
 * 以前是「候选 × 脚本」双层串行：第一个脚本卡满 12s 超时才轮到下一个，
 * 点一首歌等半分钟是常事。现在按优先级排好尝试计划，每批最多 2 路并发竞速
 * （1.4.12 从 4 路降下来：同脚本同密钥四路同时打接口易触发源站限流/排队，
 * 反而全超时；聚合语义不变，哪个平台能播用哪个，失败自动补下一路），
 * 谁先出可用直链谁赢，其余取消；整批失败再进下一批。
 * 播放中途直链失效时，调用方把已失败的 attempt key 传进来排除，自动换源重试。
 */
data class ResolveAttempt(
    val scriptId: String,
    val scriptName: String,
    val scriptContent: String,
    val lxSource: String,
    val songmid: String,
    val platformLabel: String,
    /** true = 无平台 id、让脚本自行搜索的兜底尝试，排在精确尝试之后。 */
    val fallbackSearch: Boolean = false,
) {
    val key: String get() = "$scriptId|$lxSource|$songmid|${if (fallbackSearch) 1 else 0}"
}

data class ResolvedOnline(
    val url: String,
    val platformLabel: String,
    val scriptName: String,
    val attemptKey: String,
    val headers: Map<String, String> = emptyMap(),
)

object OnlineResolve {
    const val RACE_WINDOW = 2
    // 1.4.12：与脚本超时（12s）对齐并留余量。此前 9s 比音源测试的 12s 还短，
    // 出现「测试通过、播放不播」：测试给足时间能解析，播放竞速先把尝试掐了。
    const val ATTEMPT_TIMEOUT_MS = 15_000L
    /** 一轮竞速总预算：精确批与兜底批共享，超了不再开新批。 */
    const val RACE_BUDGET_MS = 40_000L

    /**
     * 竞速总尝试上限（1.4.13）：用户多选导入约 24 个脚本全启用时，
     * 尝试达 136-138 路，预算内根本跑不完还狂打接口。精确优先、
     * 按 priority 截断到 48 路。
     */
    const val MAX_ATTEMPTS = 48

    /** 尝试计划 + 截断/去重统计（供日志注明）。 */
    data class Plan(
        val attempts: List<ResolveAttempt>,
        /** 截断前的尝试总数。 */
        val totalBeforeCap: Int,
        /** 同名去重掉的脚本数。 */
        val dedupedScripts: Int,
    )

    /**
     * 同名脚本去重（纯函数）：按 priority 排序后同名（trim 后）只留靠前的。
     * 返回 (保留列表, 去重掉的数量)。
     */
    fun dedupeScripts(
        scripts: List<JsSourceHost.Meta>,
    ): Pair<List<JsSourceHost.Meta>, Int> {
        val seen = HashSet<String>()
        val kept = mutableListOf<JsSourceHost.Meta>()
        var dropped = 0
        for (meta in scripts.sortedBy { it.priority }) {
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

    fun lxSourceOf(sourceId: String): String? = when (sourceId) {
        SourceIds.QQ -> "tx"
        SourceIds.NETEASE -> "wy"
        SourceIds.KUGOU -> "kg"
        SourceIds.KUWO -> "kw"
        else -> null
    }

    fun sourceIdOfLx(lx: String): String? = when (lx) {
        "tx" -> SourceIds.QQ
        "wy" -> SourceIds.NETEASE
        "kg" -> SourceIds.KUGOU
        "kw" -> SourceIds.KUWO
        else -> null
    }

    /**
     * 生成尝试计划：主候选在前，其余平台候选按时长接近度排序；
     * 同一候选内脚本按用户优先级。精确尝试全部排完后，才是脚本自搜兜底。
     */
    fun plan(
        result: OnlineSearch.Result,
        scripts: List<JsSourceHost.Meta>,
        excludedKeys: Set<String> = emptySet(),
    ): List<ResolveAttempt> = planDetailed(result, scripts, excludedKeys).attempts

    fun planDetailed(
        result: OnlineSearch.Result,
        scripts: List<JsSourceHost.Meta>,
        excludedKeys: Set<String> = emptySet(),
    ): Plan {
        val (enabled, deduped) = dedupeScripts(
            scripts.filter { it.enabled && it.content.isNotBlank() },
        )
        if (enabled.isEmpty()) return Plan(emptyList(), 0, deduped)

        val mainDur = result.durationMs
        val orderedAlt = result.alternates.sortedBy { cand ->
            if (cand.durationMs <= 0L || mainDur <= 0L) Long.MAX_VALUE / 2
            else kotlin.math.abs(cand.durationMs - mainDur)
        }
        val candidates = listOf(
            OnlineSearch.Candidate(result.source, result.songId, result.songmid, mainDur),
        ) + orderedAlt

        val exact = mutableListOf<ResolveAttempt>()
        for (cand in candidates) {
            val lx = lxSourceOf(cand.source) ?: continue
            // Candidate.songmid 实际装的是各平台 SourceHit.extra，语义并不一致：
            // QQ= songmid、酷狗=FileHash 可直接给脚本；网易 extra 为空、酷我 extra
            // 是封面路径，这两家必须用 songId（网易 id / 酷我 rid），否则脚本拿到错 ID。
            val platformId = when (lx) {
                "wy", "kw" -> cand.songId.ifBlank { cand.songmid }
                else -> cand.songmid.ifBlank { cand.songId }
            }
            for (meta in enabled) {
                if (lx !in meta.sources) continue
                exact += ResolveAttempt(
                    scriptId = meta.id,
                    scriptName = meta.name,
                    scriptContent = meta.content,
                    lxSource = lx,
                    songmid = platformId,
                    platformLabel = labelOfLx(lx),
                )
            }
        }

        // 兜底只保留「该脚本在该平台没有精确尝试」的自搜：tx/wy/kg/kw 精确
        // 已试过时再排空 id 兜底纯属浪费批次与总预算（1.4.12）。mg/bili/joox
        // 等无精确候选的平台、或脚本没声明精确平台时，自搜兜底才有意义。
        val exactKeys = exact.map { it.scriptId to it.lxSource }.toSet()
        val fallback = mutableListOf<ResolveAttempt>()
        for (meta in enabled) {
            for (lx in meta.sources) {
                if ((meta.id to lx) in exactKeys) continue
                fallback += ResolveAttempt(
                    scriptId = meta.id,
                    scriptName = meta.name,
                    scriptContent = meta.content,
                    lxSource = lx,
                    songmid = "",
                    platformLabel = labelOfLx(lx),
                    fallbackSearch = true,
                )
            }
        }

        val all = (exact + fallback)
            .distinctBy { it.key }
            .filterNot { it.key in excludedKeys }
        return Plan(capAttempts(all), all.size, deduped)
    }

    private fun labelOfLx(lx: String): String =
        sourceIdOfLx(lx)?.let { SourceRegistry.labelOf(it) }?.ifBlank { lx } ?: lx

    /**
     * 分批竞速：每批 [window] 路并发，首个成功即返回并取消同批其余；
     * 单路 [timeoutMs] 超时视为失败。全部失败返回 null。
     * [attempt] 抛异常/返回 null 都算失败，不中断整批。
     */
    suspend fun <T> race(
        attempts: List<ResolveAttempt>,
        window: Int = RACE_WINDOW,
        timeoutMs: Long = ATTEMPT_TIMEOUT_MS,
        budgetMs: Long = RACE_BUDGET_MS,
        attempt: suspend (ResolveAttempt) -> T?,
    ): Pair<ResolveAttempt, T>? {
        if (attempts.isEmpty()) return null
        val batchSize = window.coerceAtLeast(1)
        val deadlineNs = System.nanoTime() + budgetMs * 1_000_000L
        for (batch in attempts.chunked(batchSize)) {
            val remainingMs = (deadlineNs - System.nanoTime()) / 1_000_000L
            if (remainingMs <= 0L) break
            val batchTimeoutMs = minOf(timeoutMs, remainingMs)
            val winner = coroutineScope {
                val deferreds = batch.map { a ->
                    async {
                        val value = try {
                            withTimeoutOrNull(batchTimeoutMs) { attempt(a) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Throwable) {
                            null
                        }
                        if (value != null) a to value else null
                    }
                }
                try {
                    var remaining = deferreds.toMutableList()
                    var found: Pair<ResolveAttempt, T>? = null
                    while (remaining.isNotEmpty() && found == null) {
                        val done = select {
                            remaining.forEach { d -> d.onAwait { d to it } }
                        }
                        remaining.remove(done.first)
                        found = done.second
                    }
                    found
                } finally {
                    deferreds.forEach { it.cancel() }
                }
            }
            if (winner != null) return winner
        }
        return null
    }
}
