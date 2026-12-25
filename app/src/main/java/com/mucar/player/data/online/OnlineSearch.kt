package com.mucar.player.data.online

import com.mucar.player.data.AppLog
import com.mucar.player.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 网络歌曲搜索与在线播放解析（MusicFree 插件）。
 *
 * 搜索只走用户导入的 MusicFree 插件（search 并发、聚合分组）；
 * 内置四源（QQ/酷狗/网易/酷我）只做本地歌曲歌词/封面补全，
 * 不参与在线搜索。播放/下载直链由插件 getMediaSource 竞速解析，
 * 探活通过才算命中，失败自动换插件。
 */
object OnlineSearch {

    private const val TAG = "网络搜索"
    private const val SEARCH_TIMEOUT_MS = 4_500L

    /** 插件测试单平台硬超时（解析+探活）。 */
    private const val TEST_TIMEOUT_MS = 15_000L

    /** 同一首歌在单个平台的候选（用于多平台挨个试播放） */
    data class Candidate(
        val source: String,
        val songId: String,
        val songmid: String,
        /** 该平台候选时长，多平台挨个试时优先选时长接近的版本，避免 Live/翻唱 */
        val durationMs: Long = 0L,
        /** MusicFree 候选：插件 id + 原始 item JSON + 展示标签 */
        val mfScriptId: String = "",
        val mfItemJson: String = "",
        val label: String = "",
    )

    /** 搜索结果项（UI 层用） */
    data class Result(
        val source: String,
        val sourceLabel: String,
        val songId: String,
        val songmid: String,
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
        val coverUrl: String?,
        /** 平台歌手 id（用于查歌手信息） */
        val artistId: String = "",
        /** 平台专辑 id（用于查专辑信息） */
        val albumId: String = "",
        /** 3.4.22：同一首歌在其他平台的候选（点击播放时挨个平台试） */
        val alternates: List<Candidate> = emptyList(),
        /** MusicFree 主候选：插件 id + 原始 item JSON */
        val mfScriptId: String = "",
        val mfItemJson: String = "",
    ) {
        /** 聚合展示用：主平台 + 备选平台标签（去重、保序），如 [QQ音乐, 网易云音乐]。 */
        fun platformLabels(): List<String> =
            (listOf(sourceLabel.ifBlank { SourceRegistry.labelOf(source) }) +
                alternates.map { it.label.ifBlank { SourceRegistry.labelOf(it.source) } })
                .distinct()
    }

    /** 同名同歌手但时长差超过此值视为不同版本（Live/翻唱/伴奏），不合并。 */
    const val GROUP_DURATION_TOLERANCE_MS = 10_000L

    /**
     * 聚合分组 key（1.4.12 强化）：标题剥括号/版本后缀（cleanTitle），歌手取
     * 第一位（cleanArtist 按 、/&/,/feat. 分割取首段），再 normalize。
     * 此前全等 key 下，各平台歌手写法（"A、B" vs "A/B" vs "A feat. B"）或
     * 歌名带 "(Live)"/"【Hi-Res】" 后缀就不合并，alternates 为空、聚合没效果。
     */
    fun groupKey(title: String, artist: String): String =
        OnlineStore.normalize(OnlineStore.cleanTitle(title, artist)) + "|" +
            OnlineStore.normalize(OnlineStore.cleanArtist(artist)) + "|" +
            // 版本标记进 key（1.4.36）：cleanTitle 剥掉 Live/DJ/伴奏后缀后
            // 不同版本同名同歌手，时长未知时会被并成一组当备选播错版本
            SongMatch.versionTags(title).sorted().joinToString(",") { it.name }

    /**
     * 聚合分组（纯函数，可单测）：同 groupKey(标题,歌手) 归一组，
     * 组内保留多平台候选供竞速；但候选时长与组内主候选（组内第一个）都已知
     * 且相差 >10s 时另起一组，避免 Live/不同版本被误合并后播错版本。
     * 未知时长（<=0）并入该 key 的第一组。[hits] 应已按来源优先级排序，
     * 返回的组与组内顺序均保持首次出现顺序。
     */
    fun groupHits(hits: List<SourceHit>): List<List<SourceHit>> {
        val byKey = LinkedHashMap<String, MutableList<MutableList<SourceHit>>>()
        val ordered = mutableListOf<MutableList<SourceHit>>()
        for (h in hits) {
            val key = groupKey(h.title, h.artist)
            val subgroups = byKey.getOrPut(key) { mutableListOf() }
            val target = if (h.durationMs <= 0L) {
                subgroups.firstOrNull()
            } else {
                subgroups.firstOrNull { group ->
                    val primaryDur = group.first().durationMs
                    primaryDur <= 0L ||
                        kotlin.math.abs(h.durationMs - primaryDur) <= GROUP_DURATION_TOLERANCE_MS
                }
            }
            if (target != null) {
                target.add(h)
            } else {
                val group = mutableListOf(h)
                subgroups.add(group)
                ordered.add(group)
            }
        }
        return ordered
    }

    /**
     * 按关键词搜索网络歌曲：启用且声明 search 的 MusicFree 插件并发搜，
     * 命中转 SourceHit 进同一聚合分组，播放时 getMediaSource 进竞速。
     * 未开启插件/无可用插件时返回空（UI 给导入引导）。
     */
    suspend fun search(keyword: String): List<Result> = withContext(Dispatchers.IO) {
        if (!Prefs.onlineEnabled || !Prefs.pluginEnabled || keyword.isBlank()) {
            return@withContext emptyList()
        }
        val started = android.os.SystemClock.elapsedRealtime()
        val plugins = PluginStore.usablePlugins().filter {
            "search" in it.actions &&
                it.sources.any { key -> key !in it.disabledPlatforms }
        }
        if (plugins.isEmpty()) return@withContext emptyList()
        val mfHits: List<SourceHit> = coroutineScope {
            plugins.map { meta ->
                async {
                    val hits = withTimeoutOrNull(6_000L) {
                        runCatching { MusicFreeHost.search(meta, keyword) }
                            .getOrDefault(emptyList())
                    } ?: emptyList()
                    hits.map { h ->
                        SourceHit(
                            source = "mf:" + meta.id,
                            label = meta.name,
                            id = h.id,
                            title = h.title,
                            artist = h.artist,
                            album = h.album,
                            durationMs = h.durationMs,
                            coverUrl = h.coverUrl,
                            mfScriptId = meta.id,
                            mfItemJson = h.itemJson,
                        )
                    }
                }
            }.awaitAll().flatten()
        }

        // 聚合分组：同标题+歌手归为一组（保留多插件候选，播放时竞速）；
        // 时长差太大的不同版本分开，见 groupHits。
        val results = mutableListOf<Result>()
        for (group in groupHits(mfHits)) {
            val primary = group.first()
            val alternates = group.drop(1).map { h ->
                Candidate(
                    h.source, h.id, h.extra, h.durationMs,
                    mfScriptId = h.mfScriptId, mfItemJson = h.mfItemJson, label = h.label,
                )
            }
            results.add(
                Result(
                    source = primary.source,
                    sourceLabel = primary.label,
                    songId = primary.id,
                    songmid = primary.extra,
                    title = primary.title,
                    artist = primary.artist,
                    album = primary.album ?: "",
                    durationMs = primary.durationMs,
                    coverUrl = primary.coverUrl,
                    artistId = primary.artistId,
                    albumId = primary.albumId,
                    alternates = alternates,
                    mfScriptId = primary.mfScriptId,
                    mfItemJson = primary.mfItemJson,
                ),
            )
        }
        AppLog.i(
            TAG,
            "插件搜索 \"$keyword\" -> ${results.size} 条 " +
                "插件=${plugins.joinToString(",") { it.name }} " +
                "耗时=${android.os.SystemClock.elapsedRealtime() - started}ms",
        )
        results
    }

    /** 是否有可用于在线播放的 MusicFree 插件。UI 据此给导入引导。 */
    fun hasUsablePlugin(): Boolean =
        Prefs.pluginEnabled && PluginStore.usablePlugins().any { meta ->
            "musicUrl" in meta.actions &&
                meta.sources.any { it !in meta.disabledPlatforms }
        }

    /** 最近一次竞速全失败的汇总原因（供状态文案/异常信息带上，方便定位）。 */
    @Volatile
    var lastResolveFailure: String = ""
        private set

    /**
     * 解析直链。[quality] 为请求档位；[allowDowngrade] 为真时（在线播放）
     * 所选档全失败自动逐档降档重试，能播优先于音质——选了 flac 也不会
     * 因为插件只给 320k 就播不了。下载链路自己逐档调用并记录实际档位，
     * 传 false 保持单档语义。各档共享 45s 总预算（与直链缓存超时对齐）。
     */
    suspend fun resolveDetailed(
        result: OnlineSearch.Result,
        excludedKeys: Set<String> = emptySet(),
        quality: String = DownloadQuality.DEFAULT,
        allowDowngrade: Boolean = false,
        raceWindow: Int = OnlineResolve.RACE_WINDOW,
        /** true=当前曲目播放竞速，走 JS 闸门优先通道；预热/下载走后台。 */
        priority: Boolean = false,
    ): ResolvedOnline? {
        val selected = DownloadQuality.normalize(quality)
        if (!allowDowngrade) {
            return resolveAtQuality(
                result, excludedKeys, selected,
                OnlineResolve.RACE_BUDGET_MS, raceWindow, priority,
            )
        }
        val started = android.os.SystemClock.elapsedRealtime()
        val totalBudgetMs = 45_000L
        for (tier in DownloadQuality.fallbackChain(selected)) {
            val elapsed = android.os.SystemClock.elapsedRealtime() - started
            val remaining = totalBudgetMs - elapsed
            if (remaining <= 0L) break
            if (tier != selected) {
                AppLog.i(TAG, "音质降档重试 ${result.title}：$selected -> $tier")
            }
            val resolved = resolveAtQuality(
                result, excludedKeys, tier,
                minOf(OnlineResolve.RACE_BUDGET_MS, remaining), raceWindow, priority,
            )
            if (resolved != null) return resolved
        }
        return null
    }

    private suspend fun resolveAtQuality(
        result: OnlineSearch.Result,
        excludedKeys: Set<String>,
        quality: String,
        budgetMs: Long,
        raceWindow: Int = OnlineResolve.RACE_WINDOW,
        priority: Boolean = false,
    ): ResolvedOnline? {
        if (!Prefs.pluginEnabled) {
            lastResolveFailure = "插件未启用"
            return null
        }
        val plan = OnlineResolve.planDetailed(result, PluginStore.all(), excludedKeys)
        val attempts = plan.attempts
        if (plan.dedupedPlugins > 0 || plan.totalBeforeCap > attempts.size) {
            AppLog.i(
                TAG,
                "竞速尝试收敛 ${result.title}：同名插件去重 ${plan.dedupedPlugins} 个，" +
                    "尝试 ${plan.totalBeforeCap} 路截断为 ${attempts.size} 路",
            )
        }
        if (attempts.isEmpty()) {
            lastResolveFailure = "没有可用的 MusicFree 插件（未导入/未启用/未声明 getMediaSource）"
            AppLog.w(TAG, "竞速无尝试 ${result.title}: $lastResolveFailure")
            return null
        }
        AppLog.i(
            TAG,
            "竞速开始 ${result.title} 尝试=${attempts.size}路 " +
                attempts.joinToString(",") {
                    "${it.pluginName}[${it.sourceKey}${if (it.fallbackSearch) "/自搜" else ""}]"
                },
        )
        val failures = java.util.concurrent.ConcurrentLinkedQueue<String>()
        // 自动关闭落账：本轮各尝试失败分类收集，竞速结束统一判定计数
        // （网络整体断开不批量误关，见 ScriptAutoDisable.countable）
        val autoFailures =
            java.util.concurrent.ConcurrentLinkedQueue<ScriptAutoDisable.Failure>()
        // 仍在闸门排队（繁忙重试中、从未真正执行）的尝试 key：
        // 硬超时打断排队不是插件超时，不计自动关闭/健康
        val busyQueued = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        suspend fun runRace(
            raceAttempts: List<ResolveAttempt>,
            window: Int,
            raceBudgetMs: Long,
            holdMs: Long,
        ): Pair<ResolveAttempt, ResolvedOnline>? = OnlineResolve.race(
            raceAttempts,
            window = window,
            timeoutMs = if (raceAttempts.size == 1 && window == 1) {
                10_000L
            } else OnlineResolve.ATTEMPT_TIMEOUT_MS,
            budgetMs = raceBudgetMs,
            // 高音质短等：首个可播结果估计低于所选档、且还有尝试声明
            // 支持更高档时，最多再等 1.5s 收集更高档（见 PlayQuality）。
            holdWindowMs = holdMs,
            scoreOf = { resolved: ResolvedOnline ->
                PlayQuality.rank(resolved.actualQuality ?: quality)
            },
            shouldHold = { resolved: ResolvedOnline, pending ->
                PlayQuality.shouldHold(
                    quality,
                    resolved.actualQuality,
                    pending.map { it.declaredMaxQuality },
                )
            },
            onAttemptTimeout = { attempt ->
                if (attempt.key in busyQueued) {
                    failures += "${attempt.sourceKey}:JS 引擎繁忙"
                    AppLog.w(
                        TAG,
                        "竞速尝试排队超时 ${attempt.pluginName}[${attempt.sourceKey}] " +
                            "闸门繁忙未真正执行，不计失败",
                    )
                    return@race
                }
                // 硬超时（1.4.14）：插件阻塞打不断，超时即记失败进下一批
                failures += "${attempt.sourceKey}:超时"
                autoFailures += ScriptAutoDisable.Failure(
                    attempt.pluginId, attempt.pluginName, attempt.sourceKey,
                    ScriptAutoDisable.FailKind.TIMEOUT,
                )
                ScriptHealthStore.record(attempt.pluginName, attempt.sourceKey, ScriptHealth.Outcome.TIMEOUT)
                AppLog.w(
                    TAG,
                    "竞速尝试超时 ${attempt.pluginName}[${attempt.sourceKey}] " +
                        "${OnlineResolve.ATTEMPT_TIMEOUT_MS}ms 硬超时跳过",
                )
            },
            onBudgetExceeded = {
                failures += "竞速总预算 ${OnlineResolve.RACE_BUDGET_MS / 1000}s 已用完"
            },
        ) { attempt ->
            val started = android.os.SystemClock.elapsedRealtime()
            fun elapsed() = android.os.SystemClock.elapsedRealtime() - started
            // 优先通道遇闸门繁忙（被放弃的慢实例占位）等一等重试，
            // 头部插件必须真正执行，不能排队超时就被判失败；后台快速跳过。
            var busyRetries = 0
            var r0: PluginStore.FetchResult? = null
            while (r0 == null) {
                val meta = PluginStore.all().firstOrNull { it.id == attempt.pluginId }
                val one = if (meta == null || !meta.supported) {
                    PluginStore.FetchResult(null, "MusicFree 插件已删除")
                } else {
                    MusicFreeHost.getMediaSource(
                        meta, attempt.mfItemJson,
                        result.title, result.artist, quality, priority,
                        durationMs = result.durationMs, album = result.album,
                    )
                }
                if (one.text == null && "引擎繁忙" in one.note) {
                    busyQueued += attempt.key
                } else {
                    busyQueued -= attempt.key
                }
                if (priority && one.text == null && "引擎繁忙" in one.note &&
                    busyRetries < 4 && elapsed() < 14_000L
                ) {
                    busyRetries++
                    kotlinx.coroutines.delay(1_500L)
                } else {
                    r0 = one
                }
            }
            val r = try {
                r0!!
            } catch (e: kotlinx.coroutines.CancellationException) {
                // 同批已有赢家/用户切歌取消：记一行再抛出，不吞取消。
                // 硬超时后后台线程晚到的取消不记（超时已记过，避免刷屏）。
                if (elapsed() <= OnlineResolve.ATTEMPT_TIMEOUT_MS) {
                    AppLog.w(
                        TAG,
                        "竞速尝试取消 ${attempt.pluginName}[${attempt.sourceKey}] ${elapsed()}ms",
                    )
                }
                throw e
            }
            // 硬超时后后台阻塞线程晚到的结果直接丢弃：超时已记失败/健康，
            // 晚到的成功/失败不能覆盖（否则慢插件反而刷成健康）。
            if (elapsed() > OnlineResolve.ATTEMPT_TIMEOUT_MS) return@race null
            val url = OnlinePlayback.extractUrl(r.text)
            if (url == null) {
                val reason = r.note.ifBlank { "无直链" }.take(80)
                failures += "${attempt.sourceKey}:$reason"
                autoFailures += ScriptAutoDisable.Failure(
                    attempt.pluginId, attempt.pluginName, attempt.sourceKey,
                    ScriptAutoDisable.classify(reason),
                )
                // 闸门繁忙是本机挤占，不是插件失败，不记健康降权
                if ("引擎繁忙" !in reason) {
                    ScriptHealthStore.record(attempt.pluginName, attempt.sourceKey, ScriptHealth.Outcome.PARSE_FAIL)
                }
                AppLog.w(
                    TAG,
                    "竞速尝试失败 ${attempt.pluginName}[${attempt.sourceKey}] " +
                        "${elapsed()}ms 原因=$reason",
                )
                return@race null
            }
            // 直链探活（1.4.13）：解析出 URL 不算命中，CDN 拒绝（403/过期）
            // 的直链此前会赢下竞速、播放流失败换源后又命中同插件其他平台
            // 循环失败。探活通过才算命中，失败记状态码继续竞速下一路。
            val headers = OnlinePlayback.extractHeaders(r.text)
            val probe = DirectLinkProbe.probe(url, headers)
            if (!probe.usable) {
                // 死链清源缓存：否则 maxAge 内同歌同档反复命中同死链
                MusicFreeHost.invalidateMediaSource(
                    attempt.pluginId, attempt.mfItemJson, quality,
                )
                val reason = probe.failureReason()
                failures += "${attempt.sourceKey}:$reason"
                // 探活被拒：插件给的是死链，属插件类失败（网络类探活错不计数）
                autoFailures += ScriptAutoDisable.Failure(
                    attempt.pluginId, attempt.pluginName, attempt.sourceKey,
                    ScriptAutoDisable.classify(reason),
                )
                ScriptHealthStore.record(attempt.pluginName, attempt.sourceKey, ScriptHealth.Outcome.PROBE_FAIL)
                AppLog.w(
                    TAG,
                    "竞速尝试失败 ${attempt.pluginName}[${attempt.sourceKey}] " +
                        "${elapsed()}ms 原因=$reason",
                )
                return@race null
            }
            ScriptHealthStore.record(attempt.pluginName, attempt.sourceKey, ScriptHealth.Outcome.SUCCESS, elapsed())
            // 实际音质估计：插件声明/请求档不等于实际返回，探活的
            // Content-Type/总长 + 时长估实际档位，日志与详情页都以此为准。
            val estimate = PlayQuality.estimate(
                url, probe.contentType, probe.contentLength, result.durationMs,
                sniffedFormat = probe.format,
            )
            AppLog.i(
                TAG,
                "竞速尝试成功 ${attempt.pluginName}[${attempt.sourceKey}] " +
                    "${elapsed()}ms 探活HTTP ${probe.statusCode} " +
                    "请求音质=${DownloadQuality.normalize(quality)} " +
                    "实际音质=${PlayQuality.actualLabel(estimate, quality)}",
            )
            ResolvedOnline(
                url = url,
                platformLabel = attempt.platformLabel,
                pluginName = attempt.pluginName,
                attemptKey = attempt.key,
                headers = headers,
                quality = DownloadQuality.normalize(quality),
                actualQuality = estimate.tier,
                actualBitrateKbps = estimate.bitrateKbps,
                actualFormat = estimate.format,
            )
        }
        // 对齐官方取源：先只调歌曲所属插件（主候选精确尝试，单次
        // 10s），失败再竞速其余插件换源。此前 4 路同时竞速+自搜
        // 抢闸门是全繁忙主因之一；所属插件成功即返回，不等更高档。
        val primary = attempts.firstOrNull {
            !it.fallbackSearch && it.candidateIndex == 0
        }
        val raceStarted = android.os.SystemClock.elapsedRealtime()
        var winner: Pair<ResolveAttempt, ResolvedOnline>? = null
        if (primary != null && attempts.size > 1) {
            AppLog.i(TAG, "所属插件优先取源 ${result.title} -> ${primary.pluginName}")
            winner = runRace(listOf(primary), 1, minOf(10_000L, budgetMs), 0L)
            if (winner == null) {
                AppLog.i(TAG, "所属插件取源失败，竞速换源 ${result.title}")
            }
        }
        if (winner == null) {
            val rest = if (primary != null && attempts.size > 1) {
                attempts - primary
            } else attempts
            val elapsedMs = android.os.SystemClock.elapsedRealtime() - raceStarted
            val restBudget = (budgetMs - elapsedMs).coerceAtLeast(1_000L)
            winner = runRace(
                rest, raceWindow, restBudget,
                if (PlayQuality.rank(quality) > PlayQuality.rank("128k")) {
                    PlayQuality.HOLD_WINDOW_MS
                } else 0L,
            )
        }
        // 自动关闭落账：成功组合清零；失败按分类计数，连续达阈值关平台/插件。
        // songKey 防同一首歌降档/换源多轮重复计数。
        ScriptAutoDisableStore.settle(
            failures = autoFailures.toList(),
            hasWinner = winner != null,
            songKey = "${result.title}|${result.artist}",
            winnerPluginId = winner?.first?.pluginId,
            winnerSource = winner?.first?.sourceKey,
        )
        if (winner == null) {
            lastResolveFailure = failures.distinct().joinToString("；")
                .ifBlank { "全部尝试超时" }.take(200)
            AppLog.w(TAG, "竞速全失败 ${result.title}: $lastResolveFailure")
            return null
        }
        lastResolveFailure = ""
        val resolved = winner.second
        OnlineHeaders.put(resolved.url, resolved.headers)
        AppLog.i(
            TAG,
            "竞速命中 ${result.title} -> ${resolved.pluginName}[${winner.first.sourceKey}] " +
                "实际音质=${resolved.actualQualityLabel()}",
        )
        return resolved
    }

    /** 兼容旧调用：返回 (直链, 成功平台标签)。 */
    suspend fun resolveUrl(result: OnlineSearch.Result): Pair<String, String>? =
        resolveDetailed(result)?.let { it.url to it.platformLabel }

    /** 检测源结果项 */
    data class SourceStatus(
        val source: String,
        val label: String,
        val ok: Boolean,
        val latencyMs: Long,
        val error: String = "",
    )

    /**
     * 实测单个 MusicFree 插件：search 样本 + getMediaSource 探活。
     * 注意：会真实调用插件接口、消耗用户额度；日志只记成败，
     * 不记直链全文与密钥。旧 LX 记录直接报已不支持。
     */
    suspend fun testPlugin(meta: PluginStore.Meta): List<SourceStatus> =
        withContext(Dispatchers.IO) {
            if (!meta.supported) {
                return@withContext listOf(
                    SourceStatus(
                        source = "legacy", label = meta.name, ok = false, latencyMs = 0,
                        error = "LX 脚本已不支持，请删除后导入 MusicFree 插件",
                    ),
                )
            }
            testMusicFreePlugin(meta)
        }

    /** MusicFree 插件实测实现。 */
    private suspend fun testMusicFreePlugin(meta: PluginStore.Meta): List<SourceStatus> {
        val key = meta.sources.firstOrNull() ?: MusicFreeHost.sourceKey(meta.name)
        val started = android.os.SystemClock.elapsedRealtime()
        fun done(ok: Boolean, error: String = "") = SourceStatus(
            source = key, label = meta.name, ok = ok,
            latencyMs = android.os.SystemClock.elapsedRealtime() - started,
            error = error,
        )
        val work = kotlinx.coroutines.CoroutineScope(Dispatchers.IO).async {
            val (hits, searchNote) = runCatching {
                MusicFreeHost.searchWithNote(meta, "晴天 周杰伦")
            }.getOrDefault(emptyList<MusicFreeHost.Hit>() to "")
            val hit = hits.firstOrNull()
                ?: return@async searchNote.ifBlank { "搜索无结果" }
            val r = MusicFreeHost.getMediaSource(
                meta, hit.itemJson, hit.title, hit.artist, DownloadQuality.DEFAULT,
            )
            val url = OnlinePlayback.extractUrl(r.text)
                ?: return@async r.note.ifBlank { "无直链" }.take(80)
            val probe = DirectLinkProbe.probe(url, OnlinePlayback.extractHeaders(r.text))
            if (probe.usable) "" else probe.failureReason()
        }
        val failure = withTimeoutOrNull(TEST_TIMEOUT_MS) { work.await() }
        if (failure == null) work.cancel()
        // 繁忙是本机排队挤占，不记插件健康（成功/失败都不记）
        if (failure == null || "引擎繁忙" !in failure) {
            ScriptHealthStore.record(
                meta.name, key,
                when {
                    failure == null -> ScriptHealth.Outcome.TIMEOUT
                    failure.isEmpty() -> ScriptHealth.Outcome.SUCCESS
                    failure.startsWith("直链") -> ScriptHealth.Outcome.PROBE_FAIL
                    else -> ScriptHealth.Outcome.PARSE_FAIL
                },
            )
        }
        val status = when {
            failure == null -> done(false, "超时")
            failure.isEmpty() -> done(true)
            else -> done(false, failure.take(80))
        }
        AppLog.i(
            TAG,
            "插件测试 ${meta.name}[$key] ${if (status.ok) "OK" else "失败:${status.error}"} ${status.latencyMs}ms",
        )
        return listOf(status)
    }
}
