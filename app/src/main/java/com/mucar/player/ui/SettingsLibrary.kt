package com.mucar.player.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mucar.player.data.CrashReporter
import com.mucar.player.ui.glass.GlassConfig
import com.mucar.player.ui.theme.LocalIsDarkTheme
import com.mucar.player.ui.theme.MToken
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** 设置 · 媒体库与在线：扫描、在线补全、JS 音源入口、曲库健康。 */

@Composable
internal fun SettingsLibrarySection(
    state: SettingsState,
    events: SettingsEvents,
    onOpenJsSource: () -> Unit,
) {
    val card = MaterialTheme.colorScheme.surface
    SectionHeader("媒体库")
    SettingsCard(cardColor = card) {
        ActionRow(Icons.Rounded.Refresh, "重新扫描音乐",
            "把新下载的歌曲加进曲库", anchor = "library.rescan", onClick = events.onRefreshLibrary)
        Divider()
        ActionRow(Icons.Rounded.TravelExplore, "重新匹配当前歌曲",
            state.onlineNote.ifBlank { "强制重查封面 / 歌词 / 详情；查不到会保留已有缓存" },
            anchor = "library.rematch", onClick = events.onRematchOnline)
    }

    SettingsOnlineSection(state, events)

    SectionHeader("JS 音源")
    SettingsCard(cardColor = card) {
        NavRow(Icons.Rounded.Build, "JS 音源（自定义源）",
            "导入 LX 脚本、优先级、连通性检测",
            value = if (com.mucar.player.data.Prefs.jsSourceEnabled) "开" else "关",
            anchor = "library.jsNav") { onOpenJsSource() }
    }

    SectionHeader("曲库健康")
    SettingsCard(cardColor = card) {
        Column(
            modifier = Modifier.fillMaxWidth().settingsAnchor("library.health")
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            val health = state.libraryHealth
            val fill = state.batchFill
            val report = health.report
            Text("曲库健康", style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground)
            Text(
                when {
                    health.scanning -> "正在扫描 ${health.scanned}/${health.total} 首…"
                    report != null ->
                        "共 ${report.total} 首 · 齐全 ${report.healthy} 首\n" +
                            "无封面 ${report.missingCover} · 无歌词 ${report.missingLyrics} · " +
                            "无详情（年份/流派）${report.missingDetail}"
                    else -> "扫描每首歌的封面、歌词与详情是否齐全"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (health.note.isNotBlank() && !health.scanning) {
                Spacer(Modifier.height(4.dp))
                Text(health.note, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (health.scanning && health.total > 0) {
                Spacer(Modifier.height(8.dp))
                HealthProgressBar(health.scanned.toFloat() / health.total)
            }
            Spacer(Modifier.height(10.dp))
            SettingsChipRow {
                if (health.scanning) {
                    ModeChip("取消扫描", false) { events.onCancelLibraryHealthScan() }
                } else {
                    ModeChip("扫描曲库健康", false) { events.onScanLibraryHealth() }
                }
                if (fill.running) {
                    ModeChip("取消补全", false) { events.onCancelBatchFill() }
                } else {
                    ModeChip(
                        "批量补全缺失",
                        false,
                    ) { events.onBatchFillMissing() }
                }
            }
            if (fill.running || fill.note.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                if (fill.total > 0) {
                    HealthProgressBar(
                        if (fill.total > 0) fill.done.toFloat() / fill.total else 0f,
                    )
                    Spacer(Modifier.height(6.dp))
                }
                Text(
                    if (fill.running) {
                        "批量补全 ${fill.done}/${fill.total} · 已补 ${fill.filled} · " +
                            "仍缺 ${fill.failed}" +
                            if (fill.currentTitle.isNotBlank()) " · 正在查「${fill.currentTitle}」" else ""
                    } else {
                        fill.note
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "批量补全逐首限速走在线补全（QQ/网易云/酷狗/酷我），可随时取消；" +
                    "无「所有文件访问」权限时同目录 .lrc 可能探不到，会多报无歌词。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

}

@Composable
internal fun SettingsOnlineSection(state: SettingsState, events: SettingsEvents) {
    val card = MaterialTheme.colorScheme.surface
    SectionHeader("在线补全")
    SettingsCard(cardColor = card) {
        ToggleRow("允许联网补全",
            "本地缺封面 / 歌词时，去 QQ音乐 / 网易云找同步歌词、封面与专辑信息；查到一次就缓存在手机里。Wi-Fi 与移动网络下同样生效",
            state.onlineEnabled, anchor = "online.enabled", onChange = events.onOnlineEnabled)
        if (state.onlineEnabled) {
            Divider()
            ToggleRow("自动补歌词", "同目录没有 .lrc、文件里也没内嵌歌词时，联网查一次",
                state.onlineAutoLyrics, anchor = "online.autoLyrics", onChange = events.onOnlineAutoLyrics)
            Divider()
            ToggleRow("自动补封面", "本机没有内嵌封面时，下载一张并缓存，通知栏和播放页都会用上",
                state.onlineAutoCover, anchor = "online.autoCover", onChange = events.onOnlineAutoCover)
        }
    }
    if (state.scrapeStatus.isNotBlank()) {
        SettingsCard(cardColor = card) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text("自动补全状态", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(4.dp))
                Text(state.scrapeStatus, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground)
                Spacer(Modifier.height(4.dp))
                Text("切歌时按缺口自动查询，快切会取消上一首的请求；不区分 Wi-Fi / 移动网络。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** 在线导入待确认项：下载+验证通过、等用户确认才保存。 */
private data class PendingOnlineScript(
    val host: String,
    val content: String,
    val init: com.mucar.player.data.online.JsSourceHost.InitResult,
    val sha256: String,
)

@Composable
internal fun JsSourceSection(cardColor: Color) {
    val ctx = LocalContext.current
    var enabled by remember { mutableStateOf(com.mucar.player.data.Prefs.jsSourceEnabled) }
    var scripts by remember { mutableStateOf(com.mucar.player.data.online.JsSourceHost.all()) }
    var showImport by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val importScope = rememberCoroutineScope()
    // 逐脚本音源测试：同一时间只测一个，结果按脚本 id 存
    var testingScriptId by remember { mutableStateOf<String?>(null) }
    var scriptTestResults by remember {
        mutableStateOf<Map<String, List<com.mucar.player.data.online.OnlineSearch.SourceStatus>>>(emptyMap())
    }

    // 导入多选/在线导入状态
    var importProgress by remember { mutableStateOf<String?>(null) }
    var importSummary by remember { mutableStateOf<String?>(null) }
    var showOnlineImport by remember { mutableStateOf(false) }
    var onlineUrlText by remember { mutableStateOf("") }
    var onlineBusy by remember { mutableStateOf(false) }
    var onlineProgress by remember { mutableStateOf("") }
    var onlineError by remember { mutableStateOf("") }
    var onlinePending by remember { mutableStateOf<List<PendingOnlineScript>>(emptyList()) }
    var onlineFailures by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }

    /** 把一个已验证脚本并入列表：同 SHA 更新、priority 排末尾。返回新列表与是否更新已有。 */
    fun mergeImported(
        current: List<com.mucar.player.data.online.JsSourceHost.Meta>,
        content: String,
        init: com.mucar.player.data.online.JsSourceHost.InitResult,
    ): Pair<List<com.mucar.player.data.online.JsSourceHost.Meta>, Boolean> {
        val sha = com.mucar.player.data.online.JsSourceHost.computeSha256(content)
        val duplicate = current.any { it.sha256 == sha }
        val kept = current.filterNot { it.sha256 == sha }
        val meta = com.mucar.player.data.online.JsSourceHost.Meta(
            id = java.util.UUID.randomUUID().toString(),
            name = init.name, version = init.version, author = init.author,
            description = init.description, content = content, enabled = true,
            sha256 = sha, priority = kept.size, sources = init.sources, actions = init.actions, qualitys = init.qualitys, protocol = init.protocol,
        )
        return (kept + meta) to duplicate
    }

    fun persistImported(next: List<com.mucar.player.data.online.JsSourceHost.Meta>) {
        com.mucar.player.data.online.JsSourceHost.save(next)
        scripts = next
        com.mucar.player.data.Prefs.jsSourceEnabled = true
        enabled = true
    }

    fun displayNameOf(uri: android.net.Uri): String {
        runCatching {
            ctx.contentResolver.query(
                uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }?.let { return it }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "脚本文件"
    }

    // 文件导入多选（1.4.12 改并行）：一次选多个 .js，并发上限 4 逐个
    // 读取→验证，单个失败/超时不中断其余；进度按已完成数涨，避免串行
    // 等每个脚本 initialize 时进度长时间不动看起来像卡死。
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        if (importProgress != null) return@rememberLauncherForActivityResult
        importScope.launch {
            val completed = java.util.concurrent.atomic.AtomicInteger(0)
            importProgress = "正在导入 0/${uris.size}…"
            try {
                val semaphore = Semaphore(4)
                val outcomes = coroutineScope {
                    uris.map { uri ->
                        async {
                            semaphore.withPermit {
                                val name = withContext(Dispatchers.IO) { displayNameOf(uri) }
                                val outcome = try {
                                    // 单文件硬超时：读取+验证整体 20s，超时记失败继续其余
                                    withTimeoutOrNull(20_000L) {
                                        val bytes = withContext(Dispatchers.IO) {
                                            val input = ctx.contentResolver.openInputStream(uri)
                                                ?: throw IllegalStateException("无法打开文件")
                                            input.use {
                                                com.mucar.player.data.online
                                                    .JsScriptDownload.readCapped(it)
                                            }
                                        }
                                        val content = String(bytes, Charsets.UTF_8)
                                        val init = com.mucar.player.data.online
                                            .JsSourceHost.initialize(content)
                                        if (!init.ok) {
                                            throw IllegalStateException(
                                                init.error.ifBlank { "脚本初始化失败" },
                                            )
                                        }
                                        Triple(name, content, init)
                                    } ?: throw IllegalStateException("验证超时")
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Throwable) {
                                    Triple(name, null, null) to
                                        (e.message ?: "导入失败").take(80)
                                }
                                val done = completed.incrementAndGet()
                                importProgress = "正在导入 $done/${uris.size}…"
                                outcome
                            }
                        }
                    }.awaitAll()
                }
                // 按选择顺序统一合并保存（priority 顺序与选择一致），主线程执行
                val okNames = mutableListOf<String>()
                val failures = mutableListOf<Pair<String, String>>()
                var current = scripts
                outcomes.forEach { outcome ->
                    when (outcome) {
                        is Pair<*, *> -> {
                            val (triple, reason) = outcome as
                                Pair<Triple<String, String?, *>, String>
                            failures += triple.first to reason
                        }
                        is Triple<*, *, *> -> {
                            val (name, content, init) = outcome as Triple<
                                String, String,
                                com.mucar.player.data.online.JsSourceHost.InitResult,
                                >
                            val (next, duplicate) = mergeImported(current, content, init)
                            current = next
                            okNames += init.name + if (duplicate) "（已更新）" else ""
                        }
                    }
                }
                if (okNames.isNotEmpty()) persistImported(current)
                importSummary = buildString {
                    append("成功 ${okNames.size} 个")
                    if (okNames.isNotEmpty()) {
                        append("：\n" + okNames.joinToString("\n") { "✓ $it" })
                    }
                    if (failures.isNotEmpty()) {
                        append("\n失败 ${failures.size} 个：\n")
                        append(failures.joinToString("\n") { "✗ ${it.first}：${it.second}" })
                    }
                }
            } finally {
                importProgress = null
            }
        }
    }

    SectionHeader("JS 音源(自定义源)")

    SettingsCard(cardColor = cardColor) {
        ToggleRow(
            title = "启用 JS 音源",
            subtitle = "导入 LX 自定义源或 MusicFree 插件（自动识别），用于网络歌曲搜索/在线播放解析与歌词补全。不登录账号，脚本来自你本地导入，MuMusic 不内置。导入时记录 SHA-256 供校验",
            checked = enabled,
            anchor = "js.enabled",
            onChange = {
                enabled = it
                com.mucar.player.data.Prefs.jsSourceEnabled = it
            },
        )
        Divider()

        scripts.forEachIndexed { index, meta ->
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "${index + 1}. " + meta.name + if (meta.version.isNotBlank()) " · ${meta.version}" else "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    val shaShort = if (meta.sha256.length >= 12) meta.sha256.take(12) else meta.sha256
                    Text(
                        text = buildString {
                            append(
                                when {
                                    meta.enabled -> "已启用"
                                    meta.autoDisabled -> "已自动关闭（平台全失败）"
                                    else -> "已停用"
                                },
                            )
                            append(if (meta.protocol == "musicfree") " · MusicFree" else " · LX")
                            if (meta.author.isNotBlank()) append(" · ${meta.author}")
                            append(" · SHA $shaShort")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "平台 ${meta.sources.joinToString("/").ifBlank { "未声明" }}" +
                            " · 能力 ${meta.actions.joinToString("/").ifBlank { "musicUrl" }}" +
                            if ("musicUrl" !in meta.actions && meta.actions.isNotEmpty())
                                " · 未声明 musicUrl，不能在线播放" else "",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(enabled = index > 0, onClick = {
                    val next = scripts.toMutableList()
                    val p = next.removeAt(index)
                    next.add(index - 1, p)
                    val reprioritized = next.mapIndexed { i, m -> m.copy(priority = i) }
                    scripts = reprioritized
                    com.mucar.player.data.online.JsSourceHost.save(reprioritized)
                }) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "上移", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(enabled = index < scripts.lastIndex, onClick = {
                    val next = scripts.toMutableList()
                    val p = next.removeAt(index)
                    next.add(index + 1, p)
                    val reprioritized = next.mapIndexed { i, m -> m.copy(priority = i) }
                    scripts = reprioritized
                    com.mucar.player.data.online.JsSourceHost.save(reprioritized)
                }) {
                    Icon(Icons.Rounded.ArrowDownward, contentDescription = "下移", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(
                    enabled = testingScriptId == null,
                    onClick = {
                        testingScriptId = meta.id
                        scriptTestResults = scriptTestResults - meta.id
                        importScope.launch {
                            val results = runCatching {
                                com.mucar.player.data.online.OnlineSearch.testScript(meta)
                            }.getOrDefault(emptyList())
                            scriptTestResults = scriptTestResults + (meta.id to results)
                            testingScriptId = null
                        }
                    },
                ) {
                    Icon(Icons.Rounded.Science, contentDescription = "测试音源", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = {
                    val next = scripts.filterNot { it.id == meta.id }
                    scripts = next
                    com.mucar.player.data.online.JsSourceHost.save(next)
                }) {
                    Icon(Icons.Rounded.Delete, contentDescription = "删除脚本", tint = MaterialTheme.colorScheme.error)
                }
                // 音源整体开关：手动开启恢复自动关闭的平台并清失败计数
                Switch(
                    checked = meta.enabled,
                    onCheckedChange = { on ->
                        if (on) {
                            com.mucar.player.data.online.ScriptAutoDisableStore
                                .clearStreak(meta.id)
                        }
                        val next = scripts.map {
                            if (it.id == meta.id) {
                                com.mucar.player.data.online.ScriptAutoDisable
                                    .setScriptEnabled(it, on)
                            } else it
                        }
                        scripts = next
                        com.mucar.player.data.online.JsSourceHost.save(next)
                    },
                )
            }
            // 平台开关：每个声明平台独立开关；连续解析失败达阈值自动关闭并标注，
            // 手动重新开启清该平台失败计数
            if (meta.sources.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    meta.sources.chunked(3).forEach { rowPlatforms ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowPlatforms.forEach { lx ->
                                val platformOn = lx !in meta.disabledPlatforms
                                val autoOff = lx in meta.autoDisabledPlatforms
                                val label = when {
                                    lx.startsWith("mf:") -> lx.removePrefix("mf:")
                                    lx == "tx" -> "QQ"
                                    lx == "wy" -> "网易"
                                    lx == "kg" -> "酷狗"
                                    lx == "kw" -> "酷我"
                                    lx == "mg" -> "咪咕"
                                    else -> lx
                                }
                                Surface(
                                    shape = RoundedCornerShape(50),
                                    color = if (platformOn) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    },
                                    modifier = Modifier.clickable {
                                        if (!platformOn) {
                                            com.mucar.player.data.online
                                                .ScriptAutoDisableStore
                                                .clearStreak(meta.id, lx)
                                        }
                                        val next = scripts.map {
                                            if (it.id == meta.id) {
                                                com.mucar.player.data.online
                                                    .ScriptAutoDisable
                                                    .setPlatformEnabled(it, lx, !platformOn)
                                            } else it
                                        }
                                        scripts = next
                                        com.mucar.player.data.online.JsSourceHost.save(next)
                                    },
                                ) {
                                    Text(
                                        text = label + when {
                                            autoOff -> " 已自动关闭"
                                            !platformOn -> " 已关"
                                            else -> ""
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (platformOn) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.padding(
                                            horizontal = 10.dp, vertical = 5.dp,
                                        ),
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
            }
            if (testingScriptId == meta.id) {
                Text(
                    "正在逐平台实测解析直链…（会真实调用脚本接口，消耗额度）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            scriptTestResults[meta.id]?.forEach { st ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(st.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Text(
                        if (st.ok) "✓ ${st.latencyMs}ms" else "✗ ${st.error}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (st.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
            }
            Divider()
        }

        ActionRow(Icons.Rounded.Add, "导入 JS 音源脚本（可多选）",
            "从本地选多个 .js 文件一次导入(LX / MusicFree 自动识别)，逐个验证，失败不中断其余") {
            if (importProgress == null) filePicker.launch("*/*")
        }
        ActionRow(Icons.Rounded.CloudDownload, "在线导入 JS 音源",
            "粘贴脚本链接下载导入，可一次多行多个链接；下载后先验证、确认信息再保存") {
            // 剪贴板里是 http(s) 链接（可多行）时自动预填
            val clip = runCatching {
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                    ?.primaryClip?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
            }.getOrDefault("")
            val lines = clip.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isNotEmpty() && lines.all {
                    com.mucar.player.data.online.JsScriptDownload.validateUrl(it) == null
                }
            ) {
                onlineUrlText = lines.joinToString("\n")
            }
            onlineError = ""; onlinePending = emptyList(); onlineFailures = emptyList()
            showOnlineImport = true
        }
        ActionRow(Icons.Rounded.Add, "粘贴导入 JS 音源",
            "粘贴脚本全文导入。MuMusic 不内置、不联网下载任何音源脚本") {
            importText = ""; importError = ""; showImport = true
        }
        importProgress?.let { progress ->
            Text(
                text = progress,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (scripts.isEmpty()) {
            Text(
                text = "还没有音源脚本：在线搜索能搜到歌，但播放/下载需要你导入自己的 LX 脚本或 MusicFree 插件。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        Text(
            text = "提示：在线歌曲按脚本优先级多源竞速解析直链，失效自动换源。脚本由第三方编写，MuMusic 已记录 SHA-256 供你核对完整性，但无法校验其内容，请自行判断可信度。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

        var testing by remember { mutableStateOf(false) }
        var testResults by remember { mutableStateOf<List<com.mucar.player.data.online.OnlineSearch.SourceStatus>>(emptyList()) }
        val testScope = rememberCoroutineScope()
        ActionRow(Icons.Rounded.Speed, "检测搜索接口连通性",
            "测试 QQ / 网易 / 酷狗 / 酷我 搜索接口是否可用及延迟（不测 JS 脚本，脚本点上方烧杯图标逐个实测）") {
            if (!testing) {
                testing = true
                testResults = emptyList()
                testScope.launch {
                    testResults = com.mucar.player.data.online.OnlineSearch.testSources()
                    testing = false
                }
            }
        }
        if (testing) {
            Text("正在检测...", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        testResults.forEach { st ->
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(st.label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                Text(if (st.ok) "· ${st.latencyMs}ms" else "✗ ${st.error}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (st.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            }
        }
    }

    if (showImport) {
        AlertDialog(
            onDismissRequest = { showImport = false; importError = "" },
            title = { Text("导入 JS 音源") },
            text = {
                Column {
                    Text("粘贴脚本内容(LX 需 @name+globalThis.lx；MusicFree 需 module.exports)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(value = importText, onValueChange = { importText = it },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 260.dp), maxLines = 12)
                    if (importError.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(importError, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 160.dp).verticalScroll(rememberScrollState()))
                    }
                    if (busy) {
                        Spacer(Modifier.height(6.dp))
                        Text("正在验证脚本...", style = MaterialTheme.typography.labelSmall)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && importText.isNotBlank(), onClick = {
                    busy = true
                    importScope.launch {
                        val init = com.mucar.player.data.online.JsSourceHost.initialize(importText)
                        busy = false
                        if (!init.ok) {
                            importError = init.error.ifBlank { "脚本初始化失败" }
                        } else {
                            val sha = com.mucar.player.data.online.JsSourceHost.computeSha256(importText)
                            val meta = com.mucar.player.data.online.JsSourceHost.Meta(
                                id = java.util.UUID.randomUUID().toString(),
                                name = init.name, version = init.version, author = init.author,
                                description = init.description, content = importText, enabled = true,
                                sha256 = sha, priority = scripts.size, sources = init.sources, actions = init.actions, qualitys = init.qualitys, protocol = init.protocol,
                            )
                            val duplicate = scripts.any { it.sha256 == sha }
                            val next = scripts.filterNot { it.sha256 == sha } + meta.copy(
                                priority = scripts.count { it.sha256 != sha },
                            )
                            com.mucar.player.data.online.JsSourceHost.save(next)
                            scripts = next
                            com.mucar.player.data.Prefs.jsSourceEnabled = true
                            enabled = true
                            showImport = false
                            importText = ""
                            importError = ""
                            Toast.makeText(
                                ctx,
                                if (duplicate) "已更新同内容脚本：${init.name}" else "已导入：${init.name}",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }) { Text("导入并验证") }
            },
            dismissButton = { TextButton(onClick = { showImport = false; importError = "" }) { Text("取消") } },
        )
    }

    importSummary?.let { summary ->
        AlertDialog(
            onDismissRequest = { importSummary = null },
            title = { Text("导入结果") },
            text = {
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = { importSummary = null }) { Text("知道了") }
            },
        )
    }

    if (showOnlineImport) {
        val urls = onlineUrlText.lines().map { it.trim() }
            .filter { it.isNotEmpty() }.distinct()
        AlertDialog(
            onDismissRequest = { if (!onlineBusy) showOnlineImport = false },
            title = { Text("在线导入 JS 音源") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        "粘贴脚本链接，每行一个，可多个。在线脚本由第三方提供，" +
                            "MuMusic 不内置、不校验内容，请确认来源可信。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = onlineUrlText,
                        onValueChange = {
                            onlineUrlText = it
                            // 改了链接就作废上一轮待确认结果，避免确认错脚本
                            onlinePending = emptyList(); onlineFailures = emptyList()
                            onlineError = ""
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp, max = 160.dp),
                        placeholder = { Text("https://example.com/source.js") },
                        enabled = !onlineBusy,
                    )
                    if (urls.any {
                            com.mucar.player.data.online.JsScriptDownload.isPlainHttp(it)
                        }
                    ) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "⚠ 含 http 明文链接，传输不加密，脚本可能被篡改，请谨慎。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (onlineBusy) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            onlineProgress.ifBlank { "正在获取…" },
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    if (onlinePending.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "已下载并验证通过，确认后导入：",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        onlinePending.forEach { pending ->
                            Spacer(Modifier.height(6.dp))
                            Text(
                                buildString {
                                    append("✓ " + pending.init.name)
                                    if (pending.init.version.isNotBlank()) {
                                        append(" · " + pending.init.version)
                                    }
                                    if (pending.init.author.isNotBlank()) {
                                        append(" · " + pending.init.author)
                                    }
                                    append("\n平台 " + pending.init.sources.joinToString("/")
                                        .ifBlank { "未声明" })
                                    append(" · 能力 " + pending.init.actions.joinToString("/")
                                        .ifBlank { "musicUrl" })
                                    append("\nSHA " + pending.sha256.take(12))
                                    append(" · 来自 " + pending.host)
                                },
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    if (onlineFailures.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        onlineFailures.forEach { (host, reason) ->
                            Text(
                                "✗ $host：$reason",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    if (onlineError.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            onlineError,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                if (onlinePending.isEmpty()) {
                    TextButton(
                        enabled = !onlineBusy && urls.isNotEmpty(),
                        onClick = {
                            onlineBusy = true
                            onlineError = ""
                            onlineFailures = emptyList()
                            importScope.launch {
                                // 1.4.12：多链接并行获取验证（上限 4），进度按已完成数涨，
                                // 与文件多选导入同样的卡进度修复；确认弹窗逻辑不变。
                                val completed = java.util.concurrent.atomic.AtomicInteger(0)
                                onlineProgress = "正在获取 0/${urls.size}…"
                                try {
                                    val semaphore = Semaphore(4)
                                    val outcomes = coroutineScope {
                                        urls.mapIndexed { i, url ->
                                            async {
                                                semaphore.withPermit {
                                                    val host = com.mucar.player.data.online
                                                        .JsScriptDownload.hostOf(url)
                                                        .ifBlank { "链接 ${i + 1}" }
                                                    val outcome = try {
                                                        withTimeoutOrNull(30_000L) {
                                                            val content = com.mucar.player.data.online
                                                                .JsScriptDownload.fetch(url)
                                                            val init = com.mucar.player.data.online
                                                                .JsSourceHost.initialize(content)
                                                            if (!init.ok) {
                                                                throw IllegalStateException(
                                                                    init.error.ifBlank {
                                                                        "脚本初始化失败"
                                                                    },
                                                                )
                                                            }
                                                            PendingOnlineScript(
                                                                host = host,
                                                                content = content,
                                                                init = init,
                                                                sha256 = com.mucar.player.data
                                                                    .online.JsSourceHost
                                                                    .computeSha256(content),
                                                            )
                                                        } ?: throw IllegalStateException("获取超时")
                                                    } catch (e: CancellationException) {
                                                        throw e
                                                    } catch (e: Throwable) {
                                                        host to (e.message ?: "获取失败").take(80)
                                                    }
                                                    val done = completed.incrementAndGet()
                                                    onlineProgress =
                                                        "正在获取 $done/${urls.size}…"
                                                    outcome
                                                }
                                            }
                                        }.awaitAll()
                                    }
                                    val pending = outcomes
                                        .filterIsInstance<PendingOnlineScript>()
                                    val failures = outcomes
                                        .filterIsInstance<Pair<String, String>>()
                                    onlinePending = pending
                                    onlineFailures = failures
                                    if (pending.isEmpty() && failures.isEmpty()) {
                                        onlineError = "没有可导入的脚本"
                                    }
                                } finally {
                                    onlineBusy = false
                                    onlineProgress = ""
                                }
                            }
                        },
                    ) { Text("获取并验证") }
                } else {
                    TextButton(
                        enabled = !onlineBusy,
                        onClick = {
                            var current = scripts
                            var updated = 0
                            onlinePending.forEach { pending ->
                                val (next, duplicate) =
                                    mergeImported(current, pending.content, pending.init)
                                current = next
                                if (duplicate) updated++
                            }
                            persistImported(current)
                            Toast.makeText(
                                ctx,
                                "已导入 ${onlinePending.size} 个音源" +
                                    if (updated > 0) "（其中 $updated 个为更新）" else "",
                                Toast.LENGTH_SHORT,
                            ).show()
                            showOnlineImport = false
                            onlineUrlText = ""
                            onlinePending = emptyList()
                            onlineFailures = emptyList()
                        },
                    ) { Text("确认导入（${onlinePending.size}）") }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !onlineBusy,
                    onClick = { showOnlineImport = false },
                ) { Text("取消") }
            },
        )
    }
}


/** 单色进度条（曲库健康扫描/批量补全共用）。 */
@Composable
internal fun HealthProgressBar(fraction: Float) {
    Box(
        modifier = Modifier.fillMaxWidth().height(4.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(MaterialTheme.colorScheme.onBackground.copy(alpha = 0.15f)),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp)
                .background(MaterialTheme.colorScheme.onBackground),
        )
    }
}
