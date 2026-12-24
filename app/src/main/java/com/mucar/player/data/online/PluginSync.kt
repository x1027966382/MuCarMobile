package com.mucar.player.data.online

import com.mucar.player.data.AppLog
import com.mucar.player.data.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex

/**
 * 插件订阅同步 / 一键更新全部 / 启动自动更新的执行引擎。
 *
 * 更新全部 = 同步全部已保存订阅源 + 检查已装插件声明的 srcUrl
 * 更新地址；单个订阅源同步只跑该清单。所有安装/更新都走
 * PluginInstall.merge（防降级：旧版不覆盖新版），单个失败不中断
 * 其余。日志只记计数与 host，不记订阅 URL 查询参数与插件内容。
 */
object PluginSync {

    private const val TAG = "插件同步"

    /** 同步互斥：手动更新与启动自动更新不并发跑。 */
    private val syncMutex = Mutex()

    data class Report(
        val installed: Int = 0,
        val updated: Int = 0,
        val unchanged: Int = 0,
        val refusedDowngrade: Int = 0,
        val warnings: List<String> = emptyList(),
        /** (来源 host/插件名, 原因) */
        val failures: List<Pair<String, String>> = emptyList(),
        /** 已有同步在跑，本次未执行 */
        val busy: Boolean = false,
    ) {
        val changed: Boolean get() = installed + updated > 0

        /** 一行摘要（Toast/订阅源 lastResult 用）。 */
        val summary: String
            get() = if (busy) {
                "已有插件同步在进行中"
            } else {
                "新增 $installed · 更新 $updated · 已最新 $unchanged" +
                    (if (refusedDowngrade > 0) {
                        " · 拒绝降级 $refusedDowngrade"
                    } else {
                        ""
                    }) +
                    (if (failures.isNotEmpty()) {
                        " · 失败 ${failures.size}"
                    } else {
                        ""
                    })
            }

        /** 多行详情（设置页同步结果弹窗用）。 */
        fun detailText(): String = buildString {
            append(summary)
            warnings.forEach { append("\n⚠ ").append(it) }
            failures.forEach {
                append("\n✗ ").append(it.first).append("：").append(it.second)
            }
        }
    }

    /** 一键更新全部：全部订阅源 + 已装插件 srcUrl 检查。 */
    suspend fun updateAll(
        onProgress: (String) -> Unit = {},
    ): Report = runSync(
        subscriptions = PluginSubscriptions.all(),
        includeSrcUrl = true,
        onProgress = onProgress,
    )

    /** 同步单个订阅源（设置页每行刷新按钮 / 添加后立即同步）。 */
    suspend fun syncOne(
        subscriptionId: String,
        onProgress: (String) -> Unit = {},
    ): Report {
        val sub = PluginSubscriptions.all()
            .firstOrNull { it.id == subscriptionId }
            ?: return Report(
                failures = listOf("订阅源" to "订阅源不存在或已被删除"),
            )
        return runSync(listOf(sub), includeSrcUrl = false, onProgress)
    }

    /**
     * 启动自动更新（设置页开关控制）：插件总开关开启且自动更新
     * 开关开启、且有订阅源或带 srcUrl 的已装插件时才跑。
     * 返回 null = 本次未执行（开关关/无可更新项）。
     */
    suspend fun autoUpdateOnStartup(): Report? {
        if (!Prefs.pluginEnabled || !Prefs.pluginAutoUpdate) return null
        val hasSubscriptions = PluginSubscriptions.all().isNotEmpty()
        val hasSrcUrl = PluginStore.all().any {
            it.supported && it.srcUrl.isNotBlank() &&
                PluginDownload.validateUrl(it.srcUrl) == null
        }
        if (!hasSubscriptions && !hasSrcUrl) return null
        AppLog.i(TAG, "启动自动更新插件开始")
        val report = updateAll()
        AppLog.i(TAG, "启动自动更新插件完成：${report.summary}")
        return report
    }

    private suspend fun runSync(
        subscriptions: List<PluginSubscriptions.Subscription>,
        includeSrcUrl: Boolean,
        onProgress: (String) -> Unit,
    ): Report {
        if (!syncMutex.tryLock()) {
            return Report(busy = true)
        }
        try {
            return doSync(subscriptions, includeSrcUrl, onProgress)
        } finally {
            syncMutex.unlock()
        }
    }

    // tryLock 成功后在锁内执行
    private suspend fun doSync(
        subscriptions: List<PluginSubscriptions.Subscription>,
        includeSrcUrl: Boolean,
        onProgress: (String) -> Unit,
    ): Report {
        var current = PluginStore.all()
        var installed = 0
        var updated = 0
        var unchanged = 0
        var refused = 0
        val warnings = mutableListOf<String>()
        val failures = mutableListOf<Pair<String, String>>()
        val fetchedUrls = mutableSetOf<String>()
        val syncedSubs = mutableListOf<PluginSubscriptions.Subscription>()

        fun tally(result: PluginInstall.Result) {
            current = result.list
            when (result.outcome) {
                PluginInstall.Outcome.INSTALLED -> installed++
                PluginInstall.Outcome.UPDATED -> updated++
                PluginInstall.Outcome.UNCHANGED -> unchanged++
                PluginInstall.Outcome.DOWNGRADE_REFUSED -> {
                    refused++
                    failures += result.message.substringAfter("「")
                        .substringBefore("」") to result.message
                }
            }
            if (result.warning.isNotBlank()) {
                warnings += result.warning
            }
        }

        suspend fun installOne(text: String, sourceLabel: String) {
            val init = PluginStore.initialize(text)
            if (!init.ok) {
                failures += sourceLabel to
                    init.error.ifBlank { "插件初始化失败" }.take(80)
                return
            }
            tally(PluginInstall.merge(current, text, init))
        }

        // ---- 订阅源 ----
        for (sub in subscriptions) {
            onProgress("正在同步订阅源「${sub.name}」…")
            val before = intArrayOf(installed, updated, unchanged, refused)
            val failuresBefore = failures.size
            var pluginCount = sub.pluginCount
            try {
                val text = PluginDownload.fetch(sub.url)
                fetchedUrls += sub.url
                val entries = PluginDownload.parseSubscription(text)
                when {
                    entries == null -> {
                        // 订阅地址直接指向单个插件 js：按单插件同步
                        pluginCount = 1
                        installOne(text, PluginDownload.hostOf(sub.url))
                    }
                    entries.isEmpty() -> {
                        pluginCount = 0
                        failures += sub.name to "订阅清单里没有有效的插件链接"
                    }
                    else -> {
                        pluginCount = entries.size
                        onProgress(
                            "订阅源「${sub.name}」共 ${entries.size} 个插件，" +
                                "正在获取…",
                        )
                        val (fetched, fetchBad) = PluginDownload.fetchAll(
                            entries.map { it.url },
                        ) { done, total ->
                            onProgress(
                                "订阅源「${sub.name}」获取 $done/$total…",
                            )
                        }
                        failures += fetchBad
                        fetched.forEach { f ->
                            fetchedUrls += f.url
                            onProgress(
                                "正在验证「${sub.name}」的插件" +
                                    "（${PluginDownload.hostOf(f.url)}）…",
                            )
                            installOne(f.text, PluginDownload.hostOf(f.url))
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failures += sub.name to (e.message ?: "同步失败").take(80)
            }
            val subReport = Report(
                installed = installed - before[0],
                updated = updated - before[1],
                unchanged = unchanged - before[2],
                refusedDowngrade = refused - before[3],
                failures = failures.drop(failuresBefore),
            )
            syncedSubs += sub.copy(
                lastSyncMs = System.currentTimeMillis(),
                lastResult = subReport.summary,
                pluginCount = pluginCount,
            )
        }

        // ---- 已装插件 srcUrl 更新检查 ----
        if (includeSrcUrl) {
            val targets = current.filter {
                it.supported && it.srcUrl.isNotBlank() &&
                    it.srcUrl !in fetchedUrls &&
                    PluginDownload.validateUrl(it.srcUrl) == null
            }
            for (target in targets) {
                onProgress("正在检查「${target.name}」更新…")
                try {
                    val text = PluginDownload.fetch(target.srcUrl)
                    fetchedUrls += target.srcUrl
                    val init = PluginStore.initialize(text)
                    when {
                        !init.ok -> failures += target.name to
                            init.error.ifBlank { "插件初始化失败" }.take(80)
                        init.name.trim() != target.name.trim() -> failures +=
                            target.name to
                            "更新地址返回了不同插件「${init.name}」，未覆盖"
                        else -> tally(
                            PluginInstall.merge(current, text, init),
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    failures += target.name to
                        (e.message ?: "检查更新失败").take(80)
                }
            }
        }

        if (installed + updated > 0) {
            PluginStore.save(current)
            Prefs.pluginEnabled = true
        }
        if (syncedSubs.isNotEmpty()) {
            PluginSubscriptions.applySyncResults(syncedSubs)
        }
        val report = Report(
            installed = installed,
            updated = updated,
            unchanged = unchanged,
            refusedDowngrade = refused,
            warnings = warnings.distinct(),
            failures = failures,
        )
        AppLog.i(TAG, "插件同步完成：${report.summary}")
        return report
    }
}
