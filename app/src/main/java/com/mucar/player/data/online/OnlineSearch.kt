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
 * 3.4.19：网络歌曲搜索（对齐 LX musicSearch）。
 *
 * 在播放器里按关键词搜索网络歌曲，四平台并发搜索、各自短超时、
 * 按来源优先级合并去重，结果用 JS 音源脚本解析播放直链播放。
 *
 * ## 链路
 * 并发：QQ音乐 + 网易云 + 酷狗 + 酷我（各自带 4.5s 超时）
 * 合并：按来源优先级（QQ → 网易 → 酷狗 → 酷我）拼接，同标题+歌手去重
 *
 * ## 使用边界
 * 全部为非官方公开接口，只取搜索结果元数据（歌名/歌手/专辑/id），
 * 不取播放地址（播放地址走 JS 音源脚本 musicUrl）。
 */
object OnlineSearch {

    private const val TAG = "网络搜索"
    private const val SEARCH_TIMEOUT_MS = 4_500L

    /** 音源测试单平台硬超时（解析+探活）。 */
    private const val TEST_TIMEOUT_MS = 15_000L

    /** 同一首歌在单个平台的候选（用于多平台挨个试播放） */
    data class Candidate(
        val source: String,
        val songId: String,
        val songmid: String,
        /** 该平台候选时长，多平台挨个试时优先选时长接近的版本，避免 Live/翻唱 */
        val durationMs: Long = 0L,
        /** MusicFree 候选：脚本 id + 原始 item JSON + 展示标签 */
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
        /** MusicFree 主候选：脚本 id + 原始 item JSON */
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
            OnlineStore.normalize(OnlineStore.cleanArtist(artist))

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
     * 按关键词搜索网络歌曲。四平台并发，按优先级合并去重。
     * [keyword] 搜索词；返回合并后的结果列表。
     */
    suspend fun search(keyword: String): List<Result> = withContext(Dispatchers.IO) {
        if (!Prefs.onlineEnabled || keyword.isBlank()) return@withContext emptyList()
        val started = android.os.SystemClock.elapsedRealtime()
        val outcomes: Map<String, List<SourceHit>> = coroutineScope {
            SourceRegistry.all.map { src ->
                async {
                    val sid = src.id
                    if (SourceRegistry.isCooling(sid)) return@async sid to emptyList<SourceHit>()
                    val hits = withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
                        runCatching { src.keywordSearch(keyword) }.getOrDefault(emptyList())
                    } ?: emptyList()
                    sid to hits
                }
            }.associate { it.await() }
        }

        // MusicFree 插件搜索合并（双协议）：启用且声明 search 的插件并发搜，
        // 命中转 SourceHit 进同一聚合分组，播放时 getMediaSource 进竞速。
        val mfHits: List<SourceHit> = if (Prefs.jsSourceEnabled) {
            val plugins = JsSourceHost.all().filter {
                it.enabled && it.protocol == MusicFreeHost.PROTOCOL &&
                    "search" in it.actions &&
                    it.sources.any { key -> key !in it.disabledPlatforms }
            }
            if (plugins.isEmpty()) emptyList() else coroutineScope {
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
        } else emptyList()

        // 按来源优先级聚合：同标题+歌手归为一组（保留多平台候选，播放时竞速，
        // 哪个平台能播用哪个）；时长差太大的不同版本分开，见 groupHits。
        val orderedHits = SourceRegistry.all.flatMap { outcomes[it.id] ?: emptyList() } + mfHits
        val results = mutableListOf<Result>()
        for (group in groupHits(orderedHits)) {
            // 组内已按来源优先级排序（SourceRegistry 顺序），第一个是主平台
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
            "搜索 \"$keyword\" -> ${results.size} 条 " +
                "来源=${outcomes.filter { it.value.isNotEmpty() }.keys.joinToString(",")} " +
                "耗时=${android.os.SystemClock.elapsedRealtime() - started}ms",
        )
        results
    }

    /** 是否有可用于在线播放的 JS 音源（启用且声明了平台源）。UI 据此给导入引导。 */
    fun hasUsableScript(): Boolean =
        Prefs.jsSourceEnabled && JsSourceHost.all().any { meta ->
            meta.enabled && meta.content.isNotBlank() &&
                meta.sources.any { it !in meta.disabledPlatforms }
        }

    /**
     * 把搜索结果解析成在线播放直链（JS 音源 musicUrl，多源竞速 + 失败换源）。
     * [excludedKeys] 播放失效后已失败的尝试，排除后自动换下一个源。
     */
    /** 最近一次竞速全失败的汇总原因（供状态文案/异常信息带上，方便定位）。 */
    @Volatile
    var lastResolveFailure: String = ""
        private set

    /**
     * 解析直链。[quality] 为请求档位；[allowDowngrade] 为真时（在线播放）
     * 所选档全失败自动逐档降档重试，能播优先于音质——选了 flac 也不会
     * 因为脚本只给 320k 就播不了。下载链路自己逐档调用并记录实际档位，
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
            return resolveAtQuality(result, excludedKeys, selected, OnlineResolve.RACE_BUDGET_MS, raceWindow, priority)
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
        if (!Prefs.jsSourceEnabled) {
            lastResolveFailure = "JS 音源未启用"
            return null
        }
        val plan = OnlineResolve.planDetailed(result, JsSourceHost.all(), excludedKeys)
        val attempts = plan.attempts
        if (plan.dedupedScripts > 0 || plan.totalBeforeCap > attempts.size) {
            AppLog.i(
                TAG,
                "竞速尝试收敛 ${result.title}：同名脚本去重 ${plan.dedupedScripts} 个，" +
                    "尝试 ${plan.totalBeforeCap} 路截断为 ${attempts.size} 路",
            )
        }
        if (attempts.isEmpty()) {
            lastResolveFailure = "没有可用的 JS 音源脚本（未导入/未启用/未声明平台）"
            AppLog.w(TAG, "竞速无尝试 ${result.title}: $lastResolveFailure")
            return null
        }
        AppLog.i(
            TAG,
            "竞速开始 ${result.title} 尝试=${attempts.size}路 " +
                attempts.joinToString(",") {
                    "${it.scriptName}[${it.lxSource}${if (it.fallbackSearch) "/自搜" else ""}]"
                },
        )
        val failures = java.util.concurrent.ConcurrentLinkedQueue<String>()
        // 自动关闭落账：本轮各尝试失败分类收集，竞速结束统一判定计数
        // （网络整体断开不批量误关，见 ScriptAutoDisable.countable）
        val autoFailures =
            java.util.concurrent.ConcurrentLinkedQueue<ScriptAutoDisable.Failure>()
        val winner = OnlineResolve.race(
            attempts,
            window = raceWindow,
            budgetMs = budgetMs,
            // 高音质短等：首个可播结果估计低于所选档、且还有尝试声明
            // 支持更高档时，最多再等 1.5s 收集更高档（见 PlayQuality）。
            holdWindowMs = if (PlayQuality.rank(quality) > PlayQuality.rank("128k")) {
                PlayQuality.HOLD_WINDOW_MS
            } else 0L,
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
                // 硬超时（1.4.14）：脚本阻塞打不断，超时即记失败进下一批
                failures += "${attempt.lxSource}:超时"
                autoFailures += ScriptAutoDisable.Failure(
                    attempt.scriptId, attempt.scriptName, attempt.lxSource,
                    ScriptAutoDisable.FailKind.TIMEOUT,
                )
                ScriptHealthStore.record(attempt.scriptName, attempt.lxSource, ScriptHealth.Outcome.TIMEOUT)
                AppLog.w(
                    TAG,
                    "竞速尝试超时 ${attempt.scriptName}[${attempt.lxSource}] " +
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
            // 头部音源必须真正执行，不能排队超时就被判失败；后台快速跳过。
            var busyRetries = 0
            var r0: JsSourceHost.FetchResult? = null
            while (r0 == null) {
                val one = if (attempt.protocol == MusicFreeHost.PROTOCOL) {
                    val meta = JsSourceHost.all().firstOrNull { it.id == attempt.scriptId }
                    if (meta == null) {
                        JsSourceHost.FetchResult(null, "MusicFree 插件已删除")
                    } else {
                        MusicFreeHost.getMediaSource(
                            meta, attempt.mfItemJson,
                            result.title, result.artist, quality, priority,
                        )
                    }
                } else {
                    JsSourceHost.resolveMusicUrl(
                        attempt.scriptContent, attempt.lxSource, attempt.songmid,
                        result.title, result.artist, result.album,
                        quality = quality, priority = priority,
                    )
                }
                if (priority && one.text == null && "引擎繁忙" in one.note &&
                    busyRetries < 2 && elapsed() < 6_000L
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
                        "竞速尝试取消 ${attempt.scriptName}[${attempt.lxSource}] ${elapsed()}ms",
                    )
                }
                throw e
            }
            // 硬超时后后台阻塞线程晚到的结果直接丢弃：超时已记失败/健康，
            // 晚到的成功/失败不能覆盖（否则慢脚本反而刷成健康）。
            if (elapsed() > OnlineResolve.ATTEMPT_TIMEOUT_MS) return@race null
            val url = OnlinePlayback.extractUrl(r.text)
            if (url == null) {
                val reason = r.note.ifBlank { "无直链" }.take(80)
                failures += "${attempt.lxSource}:$reason"
                autoFailures += ScriptAutoDisable.Failure(
                    attempt.scriptId, attempt.scriptName, attempt.lxSource,
                    ScriptAutoDisable.classify(reason),
                )
                // 闸门繁忙是本机挤占，不是脚本失败，不记健康降权
                if ("引擎繁忙" !in reason) {
                    ScriptHealthStore.record(attempt.scriptName, attempt.lxSource, ScriptHealth.Outcome.PARSE_FAIL)
                }
                AppLog.w(
                    TAG,
                    "竞速尝试失败 ${attempt.scriptName}[${attempt.lxSource}] " +
                        "${elapsed()}ms 原因=$reason",
                )
                return@race null
            }
            // 直链探活（1.4.13）：解析出 URL 不算命中，CDN 拒绝（403/过期）
            // 的直链此前会赢下竞速、播放流失败换源后又命中同脚本其他平台
            // 循环失败。探活通过才算命中，失败记状态码继续竞速下一路。
            val headers = OnlinePlayback.extractHeaders(r.text)
            val probe = DirectLinkProbe.probe(url, headers)
            if (!probe.usable) {
                val reason = probe.failureReason()
                failures += "${attempt.lxSource}:$reason"
                // 探活被拒：脚本给的是死链，属脚本类失败（网络类探活错不计数）
                autoFailures += ScriptAutoDisable.Failure(
                    attempt.scriptId, attempt.scriptName, attempt.lxSource,
                    ScriptAutoDisable.classify(reason),
                )
                ScriptHealthStore.record(attempt.scriptName, attempt.lxSource, ScriptHealth.Outcome.PROBE_FAIL)
                AppLog.w(
                    TAG,
                    "竞速尝试失败 ${attempt.scriptName}[${attempt.lxSource}] " +
                        "${elapsed()}ms 原因=$reason",
                )
                return@race null
            }
            ScriptHealthStore.record(attempt.scriptName, attempt.lxSource, ScriptHealth.Outcome.SUCCESS, elapsed())
            // 实际音质估计：脚本声明/请求档不等于实际返回，探活的
            // Content-Type/总长 + 时长估实际档位，日志与详情页都以此为准。
            val estimate = PlayQuality.estimate(
                url, probe.contentType, probe.contentLength, result.durationMs,
                sniffedFormat = probe.format,
            )
            AppLog.i(
                TAG,
                "竞速尝试成功 ${attempt.scriptName}[${attempt.lxSource}] " +
                    "${elapsed()}ms 探活HTTP ${probe.statusCode} " +
                    "请求音质=${DownloadQuality.normalize(quality)} " +
                    "实际音质=${PlayQuality.actualLabel(estimate, quality)}",
            )
            ResolvedOnline(
                url = url,
                platformLabel = attempt.platformLabel,
                scriptName = attempt.scriptName,
                attemptKey = attempt.key,
                headers = headers,
                quality = DownloadQuality.normalize(quality),
                actualQuality = estimate.tier,
                actualBitrateKbps = estimate.bitrateKbps,
                actualFormat = estimate.format,
            )
        }
        // 自动关闭落账：成功组合清零；失败按分类计数，连续达阈值关平台/音源。
        // songKey 防同一首歌降档/换源多轮重复计数。
        ScriptAutoDisableStore.settle(
            failures = autoFailures.toList(),
            hasWinner = winner != null,
            songKey = "${result.title}|${result.artist}",
            winnerScriptId = winner?.first?.scriptId,
            winnerLx = winner?.first?.lxSource,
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
            "竞速命中 ${result.title} -> ${resolved.scriptName}[${winner.first.lxSource}] " +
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
     * 并发检测四平台搜索连通性和延迟。
     * 每个平台发一条简单搜索请求，测响应时间，返回各平台状态。
     */
    suspend fun testSources(): List<SourceStatus> = withContext(Dispatchers.IO) {
        if (!Prefs.onlineEnabled) return@withContext emptyList()
        val testKeyword = "test"
        coroutineScope {
            SourceRegistry.all.map { src ->
                async {
                    val started = android.os.SystemClock.elapsedRealtime()
                    val ok = SourceRegistry.isCooling(src.id)
                    if (ok) {
                        return@async SourceStatus(src.id, src.label, false, 0, "冷却中")
                    }
                    val results = withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
                        runCatching { src.keywordSearch(testKeyword, 1, 1) }.getOrDefault(emptyList())
                    }
                    val latency = android.os.SystemClock.elapsedRealtime() - started
                    if (results == null) {
                        SourceStatus(src.id, src.label, false, latency, "超时")
                    } else if (results.isEmpty()) {
                        SourceStatus(src.id, src.label, false, latency, "无结果")
                    } else {
                        SourceStatus(src.id, src.label, true, latency)
                    }
                }
            }.awaitAll()
        }
    }

    /** lx 平台源中文名（音源测试展示用；四平台走 SourceRegistry，其余写死）。 */
    private fun lxLabel(lx: String): String = when (lx) {
        "mg" -> "咪咕音乐"
        "qs" -> "汽水音乐"
        "bili" -> "哔哩哔哩"
        "joox" -> "JOOX"
        else -> OnlineResolve.sourceIdOfLx(lx)?.let { SourceRegistry.labelOf(it) } ?: lx
    }

    /**
     * 逐脚本实测 JS 音源（1.4.11）：先验证脚本能初始化，再对它声明的每个
     * lx 平台源逐个真实解析一次 musicUrl，看能不能拿到直链。
     * tx/wy/kg/kw 用聚合搜索样本（「晴天 周杰伦」）的该平台候选 id，
     * 按 OnlineResolve 的平台 ID 规则传参；mg/qs/bili/joox 等无精确候选的
     * 平台传空 id，让脚本自搜兜底。平台间并发，单平台上限约 12s。
     * 注意：会真实调用脚本接口、消耗用户额度；日志只记平台与成败，
     * 不记直链全文与密钥。
     */
    suspend fun testScript(meta: JsSourceHost.Meta): List<SourceStatus> =
        withContext(Dispatchers.IO) {
            if (meta.protocol == MusicFreeHost.PROTOCOL) {
                return@withContext testMusicFreePlugin(meta)
            }
            val init = JsSourceHost.initialize(meta.content)
            if (!init.ok) {
                return@withContext listOf(
                    SourceStatus(
                        source = "init", label = "脚本初始化", ok = false, latencyMs = 0,
                        error = init.error.ifBlank { "初始化失败" }.take(80),
                    ),
                )
            }
            val declared = init.sources.ifEmpty { meta.sources }
            if (declared.isEmpty()) {
                return@withContext listOf(
                    SourceStatus("init", "脚本初始化", false, 0, "未声明平台源"),
                )
            }
            // 聚合搜索样本：只搜一次，四平台候选共用
            val sample = runCatching { search("晴天 周杰伦") }.getOrDefault(emptyList())
            coroutineScope {
                declared.map { lx ->
                    async {
                        val started = android.os.SystemClock.elapsedRealtime()
                        fun done(ok: Boolean, error: String = "") = SourceStatus(
                            source = lx, label = lxLabel(lx), ok = ok,
                            latencyMs = android.os.SystemClock.elapsedRealtime() - started,
                            error = error,
                        )
                        // 该平台精确候选（主候选或备选里找），ID 规则与 OnlineResolve.plan 一致
                        val sourceId = OnlineResolve.sourceIdOfLx(lx)
                        var songmid = ""
                        var title = "晴天"
                        var artist = "周杰伦"
                        var album = ""
                        if (sourceId != null) {
                            for (r in sample) {
                                val cand = (listOf(
                                    Candidate(r.source, r.songId, r.songmid, r.durationMs),
                                ) + r.alternates).firstOrNull { it.source == sourceId }
                                if (cand != null) {
                                    songmid = when (lx) {
                                        "wy", "kw" -> cand.songId.ifBlank { cand.songmid }
                                        else -> cand.songmid.ifBlank { cand.songId }
                                    }
                                    title = r.title; artist = r.artist; album = r.album
                                    break
                                }
                            }
                        }
                        // 硬超时（1.4.13）：脚本内同步 HTTP 阻塞时协程取消打不断，
                        // withTimeoutOrNull 直接包 resolveMusicUrl 会等阻塞结束
                        // （实测 44s 才返回）。放独立作用域 async，超时即报超时
                        // 返回，后台阻塞线程不管。解析+探活一起算。
                        val work = kotlinx.coroutines.CoroutineScope(Dispatchers.IO).async {
                            val r = runCatching {
                                JsSourceHost.resolveMusicUrl(
                                    meta.content, lx, songmid, title, artist, album,
                                )
                            }.getOrNull()
                            val url = r?.let { OnlinePlayback.extractUrl(it.text) }
                            when {
                                r == null -> "解析异常"
                                url == null -> r.note.ifBlank { "无直链" }.take(80)
                                else -> {
                                    // 探活：解析成功但直链被 CDN 拒绝要与解析失败区分
                                    val probe = DirectLinkProbe.probe(
                                        url, OnlinePlayback.extractHeaders(r.text),
                                    )
                                    if (probe.usable) "" else probe.failureReason()
                                }
                            }
                        }
                        val failure = withTimeoutOrNull(TEST_TIMEOUT_MS) { work.await() }
                        if (failure == null) work.cancel()
                        // 健康记录与竞速共用：测试结果也影响后续竞速排序
                        ScriptHealthStore.record(
                            meta.name, lx,
                            when {
                                failure == null -> ScriptHealth.Outcome.TIMEOUT
                                failure.isEmpty() -> ScriptHealth.Outcome.SUCCESS
                                failure.startsWith("直链") -> ScriptHealth.Outcome.PROBE_FAIL
                                else -> ScriptHealth.Outcome.PARSE_FAIL
                            },
                        )
                        val status = when {
                            failure == null -> done(false, "超时")
                            failure.isEmpty() -> done(true)
                            else -> done(false, failure.take(80))
                        }
                        AppLog.i(
                            TAG,
                            "音源测试 ${meta.name}[$lx] ${if (status.ok) "OK" else "失败:${status.error}"} ${status.latencyMs}ms",
                        )
                        status
                    }
                }.awaitAll()
            }
        }

    /** MusicFree 插件实测：search 样本 + getMediaSource 探活（消耗额度同 LX 测试）。 */
    private suspend fun testMusicFreePlugin(meta: JsSourceHost.Meta): List<SourceStatus> {
        val key = meta.sources.firstOrNull() ?: MusicFreeHost.sourceKey(meta.name)
        val started = android.os.SystemClock.elapsedRealtime()
        fun done(ok: Boolean, error: String = "") = SourceStatus(
            source = key, label = meta.name, ok = ok,
            latencyMs = android.os.SystemClock.elapsedRealtime() - started,
            error = error,
        )
        val work = kotlinx.coroutines.CoroutineScope(Dispatchers.IO).async {
            val hits = runCatching { MusicFreeHost.search(meta, "晴天 周杰伦") }
                .getOrDefault(emptyList())
            val hit = hits.firstOrNull() ?: return@async "搜索无结果"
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
        ScriptHealthStore.record(
            meta.name, key,
            when {
                failure == null -> ScriptHealth.Outcome.TIMEOUT
                failure.isEmpty() -> ScriptHealth.Outcome.SUCCESS
                failure.startsWith("直链") -> ScriptHealth.Outcome.PROBE_FAIL
                else -> ScriptHealth.Outcome.PARSE_FAIL
            },
        )
        val status = when {
            failure == null -> done(false, "超时")
            failure.isEmpty() -> done(true)
            else -> done(false, failure.take(80))
        }
        AppLog.i(
            TAG,
            "音源测试 ${meta.name}[$key] ${if (status.ok) "OK" else "失败:${status.error}"} ${status.latencyMs}ms",
        )
        return listOf(status)
    }
}
