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
import androidx.compose.material.icons.rounded.Folder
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
import androidx.compose.material3.Checkbox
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

/** 设置 · 媒体库与在线：扫描、在线补全、MusicFree 插件入口、曲库健康。 */

@Composable
internal fun SettingsLibrarySection(
    state: SettingsState,
    events: SettingsEvents,
    onOpenPlugins: () -> Unit,
) {
    val card = MaterialTheme.colorScheme.surface
    SectionHeader("媒体库")
    SettingsCard(cardColor = card) {
        ActionRow(Icons.Rounded.Refresh, "重新扫描音乐",
            "把新下载的歌曲加进曲库", anchor = "library.rescan", onClick = events.onRefreshLibrary)
        Divider()
        ScanDirsRow(events)
        Divider()
        ActionRow(Icons.Rounded.TravelExplore, "重新匹配当前歌曲",
            state.onlineNote.ifBlank { "强制重查封面 / 歌词 / 详情；查不到会保留已有缓存" },
            anchor = "library.rematch", onClick = events.onRematchOnline)
    }

    SettingsOnlineSection(state, events)

    SectionHeader("MusicFree 插件")
    SettingsCard(cardColor = card) {
        NavRow(Icons.Rounded.Build, "插件",
            "导入 MusicFree 插件、订阅源管理与一键更新、优先级、连通性检测",
            value = if (com.mucar.player.data.Prefs.pluginEnabled) "开" else "关",
            anchor = "library.jsNav") { onOpenPlugins() }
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

/** 插件能力英文名 → 设置页中文标签（未知能力原样显示）。 */
private fun pluginActionLabel(action: String): String = when (action) {
    "search" -> "搜索"
    "musicUrl" -> "播放解析"
    "lyric" -> "歌词"
    "getTopLists", "getTopListDetail" -> "榜单"
    "getRecommendPlaylistTags", "getRecommendPlaylistsByTag" -> "推荐歌单"
    "getAlbumInfo" -> "专辑详情"
    "getArtistWorks" -> "歌手作品"
    "getPlaylistInfo" -> "歌单详情"
    "getMusicComments" -> "评论"
    "importMusicItem" -> "导入单曲"
    "importPlaylist" -> "导入歌单"
    else -> action
}

/** 在线导入待确认项：下载+验证通过、等用户确认才保存。 */
private data class PendingOnlineScript(
    val host: String,
    val content: String,
    val init: com.mucar.player.data.online.PluginStore.InitResult,
    val sha256: String,
)

@Composable
internal fun PluginsSection(cardColor: Color) {
    val ctx = LocalContext.current
    var enabled by remember { mutableStateOf(com.mucar.player.data.Prefs.pluginEnabled) }
    var scripts by remember { mutableStateOf(com.mucar.player.data.online.PluginStore.all()) }
    var showImport by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val importScope = rememberCoroutineScope()
    // 逐插件测试：同一时间只测一个，结果按插件 id 存
    var selecting by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmBatchDelete by remember { mutableStateOf(false) }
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
    var onlineManifestUrls by remember { mutableStateOf<List<String>>(emptyList()) }

    // 订阅源管理状态
    var subscriptions by remember {
        mutableStateOf(com.mucar.player.data.online.PluginSubscriptions.all())
    }
    var pluginAutoUpdate by remember {
        mutableStateOf(com.mucar.player.data.Prefs.pluginAutoUpdate)
    }
    var syncBusy by remember { mutableStateOf(false) }
    var syncProgress by remember { mutableStateOf("") }
    var showAddSubscription by remember { mutableStateOf(false) }
    var subName by remember { mutableStateOf("") }
    var subUrl by remember { mutableStateOf("") }
    var subError by remember { mutableStateOf("") }

    /** 同步后刷新插件与订阅源列表（同步引擎已落盘）。 */
    fun refreshPluginsAndSubscriptions() {
        scripts = com.mucar.player.data.online.PluginStore.all()
        subscriptions =
            com.mucar.player.data.online.PluginSubscriptions.all()
        enabled = com.mucar.player.data.Prefs.pluginEnabled
    }

    /** 跑一次同步（更新全部/单个订阅源），结果弹窗展示。 */
    fun launchPluginSync(
        block: suspend ((String) -> Unit) ->
            com.mucar.player.data.online.PluginSync.Report,
    ) {
        if (syncBusy) return
        syncBusy = true
        syncProgress = "正在同步…"
        importScope.launch {
            try {
                val report = block { syncProgress = it }
                refreshPluginsAndSubscriptions()
                importSummary = "插件同步结果\n" + report.detailText()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                importSummary = "插件同步失败：" +
                    (e.message ?: "未知错误").take(120)
            } finally {
                syncBusy = false
                syncProgress = ""
            }
        }
    }

    /**
     * 把一个已验证插件并入列表：同名视为更新（防降级，旧版不覆盖
     * 新版）、同内容无变化、更新保留开关/优先级/userVariables。
     * 规则见 PluginInstall，导入/订阅同步/srcUrl 更新共用。
     */
    fun mergeImported(
        current: List<com.mucar.player.data.online.PluginStore.Meta>,
        content: String,
        init: com.mucar.player.data.online.PluginStore.InitResult,
    ): com.mucar.player.data.online.PluginInstall.Result =
        com.mucar.player.data.online.PluginInstall.merge(current, content, init)

    fun persistImported(next: List<com.mucar.player.data.online.PluginStore.Meta>) {
        com.mucar.player.data.online.PluginStore.save(next)
        scripts = next
        com.mucar.player.data.Prefs.pluginEnabled = true
        enabled = true
    }

    /** 删除插件（单个/批量共用）：save 同步退役常驻实例并清源缓存，
     *  另清 Cookie jar 与自动关闭失败计数，测试结果一并移除。 */
    fun deletePlugins(ids: Set<String>) {
        if (ids.isEmpty()) return
        val next = scripts.filterNot { it.id in ids }
            .mapIndexed { i, m -> m.copy(priority = i) }
        scripts = next
        com.mucar.player.data.online.PluginStore.save(next)
        ids.forEach { id ->
            com.mucar.player.data.online.PluginStore.clearCookies(id)
            com.mucar.player.data.online.ScriptAutoDisableStore.clearStreak(id)
        }
        scriptTestResults = scriptTestResults - ids
        if (testingScriptId in ids) testingScriptId = null
        selectedIds = emptySet()
        selecting = false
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
        return uri.lastPathSegment?.substringAfterLast('/') ?: "插件文件"
    }

    // 文件导入多选：一次选多个 .js/.json，并发上限 2 逐个读取→验证
    // （验证本身在 PluginStore 全局串行，不抢 JS 闸门），
    // 单个失败/超时不中断其余；选到订阅清单 .json 时展开批量下载安装。
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        if (importProgress != null) return@rememberLauncherForActivityResult
        importScope.launch {
            val completed = java.util.concurrent.atomic.AtomicInteger(0)
            importProgress = "正在导入 0/${uris.size}…"
            try {
                val semaphore = Semaphore(2)
                // 每文件产出 (成功列表, 失败列表)，订阅清单一文件可产出多个
                val outcomes = coroutineScope {
                    uris.map { uri ->
                        async {
                            semaphore.withPermit {
                                val name = withContext(Dispatchers.IO) { displayNameOf(uri) }
                                val ok = mutableListOf<Triple<String, String,
                                    com.mucar.player.data.online.PluginStore.InitResult>>()
                                val bad = mutableListOf<Pair<String, String>>()
                                try {
                                    withTimeoutOrNull(300_000L) {
                                        val bytes = withContext(Dispatchers.IO) {
                                            val input = ctx.contentResolver.openInputStream(uri)
                                                ?: throw IllegalStateException("无法打开文件")
                                            input.use {
                                                com.mucar.player.data.online
                                                    .PluginDownload.readCapped(it)
                                            }
                                        }
                                        val content = String(bytes, Charsets.UTF_8)
                                        val sub = com.mucar.player.data.online
                                            .PluginDownload.parseSubscription(content)
                                        if (sub != null) {
                                            if (sub.isEmpty()) {
                                                throw IllegalStateException(
                                                    "订阅清单里没有有效的插件链接")
                                            }
                                            val (fetched, fetchBad) = com.mucar.player
                                                .data.online.PluginDownload
                                                .fetchAll(sub.map { it.url })
                                            bad += fetchBad
                                            for (f in fetched) {
                                                val init = com.mucar.player.data.online
                                                    .PluginStore.initialize(f.text)
                                                if (init.ok) {
                                                    ok += Triple(name, f.text, init)
                                                } else {
                                                    bad += com.mucar.player.data.online
                                                        .PluginDownload.hostOf(f.url) to
                                                        init.error.ifBlank { "插件初始化失败" }
                                                            .take(80)
                                                }
                                            }
                                        } else {
                                            val init = com.mucar.player.data.online
                                                .PluginStore.initialize(content)
                                            if (!init.ok) {
                                                throw IllegalStateException(
                                                    init.error.ifBlank { "插件初始化失败" })
                                            }
                                            ok += Triple(name, content, init)
                                        }
                                    } ?: throw IllegalStateException("导入超时")
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Throwable) {
                                    bad += name to (e.message ?: "导入失败").take(80)
                                }
                                val done = completed.incrementAndGet()
                                importProgress = "正在导入 $done/${uris.size}…"
                                ok to bad
                            }
                        }
                    }.awaitAll()
                }
                val okNames = mutableListOf<String>()
                val failures = mutableListOf<Pair<String, String>>()
                var current = scripts
                outcomes.forEach { (ok, bad) ->
                    failures += bad
                    ok.forEach { (_, content, init) ->
                        val result = mergeImported(current, content, init)
                        current = result.list
                        if (result.outcome ==
                            com.mucar.player.data.online.PluginInstall
                                .Outcome.DOWNGRADE_REFUSED
                        ) {
                            failures += init.name to result.message
                        } else {
                            okNames += result.message +
                                if (result.warning.isNotBlank()) {
                                    "\n⚠ " + result.warning
                                } else {
                                    ""
                                }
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

    if (confirmBatchDelete) {
        AlertDialog(
            onDismissRequest = { confirmBatchDelete = false },
            title = { Text("批量删除插件") },
            text = {
                Text(
                    "确定删除所选 ${selectedIds.size} 个插件？删除后需重新导入，" +
                        "其常驻实例与播放源缓存会一并清理。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmBatchDelete = false
                    deletePlugins(selectedIds)
                }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmBatchDelete = false }) {
                    Text("取消")
                }
            },
        )
    }

    SectionHeader("插件")

    SettingsCard(cardColor = cardColor) {
        ToggleRow(
            title = "启用 MusicFree 插件",
            subtitle = "导入 MusicFree 插件或订阅清单，用于网络歌曲搜索/在线播放解析与歌词补全。不登录账号，插件来自你本地导入，MuMusic 不内置。导入时记录 SHA-256 供校验",
            checked = enabled,
            anchor = "js.enabled",
            onChange = {
                enabled = it
                com.mucar.player.data.Prefs.pluginEnabled = it
            },
        )
        Divider()

        if (scripts.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selecting) {
                    TextButton(onClick = {
                        selectedIds = if (selectedIds.size == scripts.size) {
                            emptySet()
                        } else {
                            scripts.map { it.id }.toSet()
                        }
                    }) {
                        Text(
                            if (selectedIds.size == scripts.size) "取消全选"
                            else "全选（${scripts.size}）",
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        selecting = false
                        selectedIds = emptySet()
                    }) { Text("取消") }
                    TextButton(
                        enabled = selectedIds.isNotEmpty(),
                        onClick = { confirmBatchDelete = true },
                    ) {
                        Text(
                            "删除所选（${selectedIds.size}）",
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { selecting = true }) {
                        Text("批量删除")
                    }
                }
            }
            Divider()
        }

        scripts.forEachIndexed { index, meta ->
            Row(
                modifier = Modifier.fillMaxWidth()
                    .then(
                        if (selecting) {
                            Modifier.clickable {
                                selectedIds = if (meta.id in selectedIds) {
                                    selectedIds - meta.id
                                } else {
                                    selectedIds + meta.id
                                }
                            }
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (selecting) {
                    Checkbox(
                        checked = meta.id in selectedIds,
                        onCheckedChange = { on ->
                            selectedIds = if (on) {
                                selectedIds + meta.id
                            } else {
                                selectedIds - meta.id
                            }
                        },
                    )
                }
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
                                    !meta.supported -> "已不支持（LX 脚本）· 请删除"
                                    meta.enabled -> "已启用"
                                    meta.autoDisabled -> "已自动关闭（平台全失败）"
                                    else -> "已停用"
                                },
                            )
                            if (meta.supported) append(" · MusicFree")
                            if (meta.author.isNotBlank()) append(" · ${meta.author}")
                            append(" · SHA $shaShort")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (meta.supported) {
                        Text(
                            text = "平台 " + meta.sources.joinToString("/") {
                                it.removePrefix("mf:")
                            }.ifBlank { "未声明" } +
                                " · 能力 " + meta.actions
                                    .map { pluginActionLabel(it) }.distinct()
                                    .joinToString("/").ifBlank { "播放解析" } +
                                if ("musicUrl" !in meta.actions && meta.actions.isNotEmpty())
                                    " · 未声明播放解析，不能在线播放" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val appVersionWarning = com.mucar.player.data.online
                            .PluginVersion.appVersionWarning(
                                meta.appVersionReq,
                                com.mucar.player.data.online.MusicFreeHost
                                    .HOST_APP_VERSION,
                            )
                        if (appVersionWarning.isNotBlank()) {
                            Text(
                                text = "⚠ " + appVersionWarning,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (meta.srcUrl.isNotBlank()) {
                            Text(
                                text = "更新地址 " + com.mucar.player.data
                                    .online.PluginDownload.hostOf(meta.srcUrl) +
                                    "（更新全部时检查）",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (!selecting) {
                IconButton(enabled = index > 0, onClick = {
                    val next = scripts.toMutableList()
                    val p = next.removeAt(index)
                    next.add(index - 1, p)
                    val reprioritized = next.mapIndexed { i, m -> m.copy(priority = i) }
                    scripts = reprioritized
                    com.mucar.player.data.online.PluginStore.save(reprioritized)
                }) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "上移", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(enabled = index < scripts.lastIndex, onClick = {
                    val next = scripts.toMutableList()
                    val p = next.removeAt(index)
                    next.add(index + 1, p)
                    val reprioritized = next.mapIndexed { i, m -> m.copy(priority = i) }
                    scripts = reprioritized
                    com.mucar.player.data.online.PluginStore.save(reprioritized)
                }) {
                    Icon(Icons.Rounded.ArrowDownward, contentDescription = "下移", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(
                    enabled = meta.supported && testingScriptId == null,
                    onClick = {
                        testingScriptId = meta.id
                        scriptTestResults = scriptTestResults - meta.id
                        importScope.launch {
                            val results = runCatching {
                                com.mucar.player.data.online.OnlineSearch.testPlugin(meta)
                            }.getOrDefault(emptyList())
                            scriptTestResults = scriptTestResults + (meta.id to results)
                            testingScriptId = null
                        }
                    },
                ) {
                    Icon(Icons.Rounded.Science, contentDescription = "测试插件", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                IconButton(onClick = { deletePlugins(setOf(meta.id)) }) {
                    Icon(Icons.Rounded.Delete, contentDescription = "删除插件", tint = MaterialTheme.colorScheme.error)
                }
                // 插件整体开关：手动开启恢复自动关闭的平台并清失败计数
                Switch(
                    checked = meta.enabled && meta.supported,
                    enabled = meta.supported,
                    onCheckedChange = { on ->
                        if (on) {
                            com.mucar.player.data.online.ScriptAutoDisableStore
                                .clearStreak(meta.id)
                        }
                        val next = scripts.map {
                            if (it.id == meta.id) {
                                com.mucar.player.data.online.ScriptAutoDisable
                                    .setPluginEnabled(it, on)
                            } else it
                        }
                        scripts = next
                        com.mucar.player.data.online.PluginStore.save(next)
                    },
                )
                }
            }
            // 平台开关：每个声明平台独立开关；连续解析失败达阈值自动关闭并标注，
            // 手动重新开启清该平台失败计数
            if (!selecting && meta.supported && meta.sources.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    meta.sources.chunked(3).forEach { rowPlatforms ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowPlatforms.forEach { lx ->
                                val platformOn = lx !in meta.disabledPlatforms
                                val autoOff = lx in meta.autoDisabledPlatforms
                                val label = lx.removePrefix("mf:")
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
                                        com.mucar.player.data.online.PluginStore.save(next)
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
                    "正在逐平台实测解析直链…（会真实调用插件接口，消耗额度）",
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
            // userVariables 填写：插件声明的自定义变量（如自备接口地址/密钥），
            // 保存后写入 env.userVariables 供插件读取；值只存本机、不进日志
            if (meta.supported && meta.userVariables.isNotEmpty()) {
                var varDraft by remember(meta.id, meta.userVars) {
                    mutableStateOf(meta.userVars)
                }
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Text(
                        "插件变量（userVariables）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    meta.userVariables.forEach { uv ->
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = varDraft[uv.key].orEmpty(),
                            onValueChange = { varDraft = varDraft + (uv.key to it) },
                            label = { Text(uv.name.ifBlank { uv.key }) },
                            placeholder = if (uv.hint.isNotBlank()) {
                                { Text(uv.hint) }
                            } else null,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.End,
                        modifier = Modifier.fillMaxWidth()) {
                        TextButton(
                            enabled = varDraft != meta.userVars,
                            onClick = {
                                val next = scripts.map {
                                    if (it.id == meta.id) it.copy(userVars = varDraft)
                                    else it
                                }
                                scripts = next
                                com.mucar.player.data.online.PluginStore.save(next)
                                Toast.makeText(ctx, "已保存插件变量",
                                    Toast.LENGTH_SHORT).show()
                            },
                        ) { Text("保存变量") }
                    }
                }
            }
            Divider()
        }

        ActionRow(Icons.Rounded.Add, "导入 MusicFree 插件（可多选）",
            "从本地选多个 .js 插件或订阅清单 .json 一次导入，逐个验证，失败不中断其余") {
            if (importProgress == null) filePicker.launch("*/*")
        }
        ActionRow(Icons.Rounded.CloudDownload, "在线导入 MusicFree 插件",
            "粘贴插件或订阅清单链接下载导入，可一次多行多个链接；下载后先验证、确认信息再保存") {
            // 剪贴板里是 http(s) 链接（可多行）时自动预填
            val clip = runCatching {
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                    ?.primaryClip?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
            }.getOrDefault("")
            val lines = clip.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isNotEmpty() && lines.all {
                    com.mucar.player.data.online.PluginDownload.validateUrl(it) == null
                }
            ) {
                onlineUrlText = lines.joinToString("\n")
            }
            onlineError = ""; onlinePending = emptyList(); onlineFailures = emptyList()
            onlineManifestUrls = emptyList()
            showOnlineImport = true
        }
        ActionRow(Icons.Rounded.Add, "粘贴导入 MusicFree 插件",
            "粘贴插件全文或订阅清单 JSON 导入。MuMusic 不内置任何插件") {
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
                text = "还没有插件：在线搜索/播放/下载需要你导入自己的 MusicFree 插件。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        Text(
            text = "提示：在线歌曲按插件优先级多源竞速解析直链，失效自动换源。插件由第三方编写，MuMusic 已记录 SHA-256 供你核对完整性，但无法校验其内容，请自行判断可信度。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )

    }


    // ---------- 订阅源管理 ----------
    SectionHeader("订阅源")
    SettingsCard(cardColor = cardColor) {
        ToggleRow(
            title = "启动时自动更新插件",
            subtitle = "启动后后台同步全部订阅源并检查插件更新地址（srcUrl），" +
                "旧版不覆盖新版；插件总开关关闭时不执行",
            checked = pluginAutoUpdate,
            anchor = "js.subscriptions",
            onChange = {
                pluginAutoUpdate = it
                com.mucar.player.data.Prefs.pluginAutoUpdate = it
            },
        )
        Divider()
        ActionRow(
            Icons.Rounded.Refresh,
            if (syncBusy) "正在更新全部插件…" else "一键更新全部插件",
            "同步全部订阅源，并检查已装插件的更新地址（srcUrl）；" +
                "防降级，旧版不覆盖新版",
        ) {
            launchPluginSync { onProgress ->
                com.mucar.player.data.online.PluginSync
                    .updateAll(onProgress)
            }
        }
        if (syncProgress.isNotBlank()) {
            Text(
                text = syncProgress,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        Divider()
        if (subscriptions.isEmpty()) {
            Text(
                text = "还没有订阅源：添加订阅清单链接后可一键更新全部插件；" +
                    "在线导入订阅清单时也会自动保存到这里。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        } else {
            subscriptions.forEachIndexed { index, sub ->
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            sub.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            com.mucar.player.data.online.PluginSubscriptions
                                .displayUrl(sub.url),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = buildString {
                                if (sub.pluginCount >= 0) {
                                    append("${sub.pluginCount} 个插件 · ")
                                }
                                if (sub.lastSyncMs > 0L) {
                                    append(
                                        "上次同步 " + java.text.SimpleDateFormat(
                                            "MM-dd HH:mm",
                                            java.util.Locale.CHINA,
                                        ).format(java.util.Date(sub.lastSyncMs)),
                                    )
                                    if (sub.lastResult.isNotBlank()) {
                                        append(" · " + sub.lastResult)
                                    }
                                } else {
                                    append("从未同步")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        enabled = !syncBusy,
                        onClick = {
                            launchPluginSync { onProgress ->
                                com.mucar.player.data.online.PluginSync
                                    .syncOne(sub.id, onProgress)
                            }
                        },
                    ) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = "同步此订阅源",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        enabled = !syncBusy,
                        onClick = {
                            subscriptions = com.mucar.player.data.online
                                .PluginSubscriptions.remove(sub.id)
                            Toast.makeText(
                                ctx, "已删除订阅源「${sub.name}」",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                    ) {
                        Icon(
                            Icons.Rounded.Delete,
                            contentDescription = "删除订阅源",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                if (index < subscriptions.lastIndex) Divider()
            }
        }
        Divider()
        ActionRow(
            Icons.Rounded.Add, "添加订阅源",
            "粘贴订阅清单（.json 含 plugins 数组）链接，添加后立即同步一次",
        ) {
            subName = ""; subUrl = ""; subError = ""
            showAddSubscription = true
        }
    }


    if (showAddSubscription) {
        AlertDialog(
            onDismissRequest = { if (!syncBusy) showAddSubscription = false },
            title = { Text("添加订阅源") },
            text = {
                Column {
                    Text(
                        "订阅清单链接（.json 含 plugins 数组）。保存后可在" +
                            "「订阅源」里一键更新全部，也可开启启动自动更新。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = subName, onValueChange = { subName = it },
                        label = { Text("名称（可选，默认域名）") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = subUrl,
                        onValueChange = { subUrl = it; subError = "" },
                        label = { Text("订阅清单链接") },
                        placeholder = {
                            Text("https://example.com/plugins.json")
                        },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    if (com.mucar.player.data.online.PluginDownload
                            .isPlainHttp(subUrl)
                    ) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "⚠ http 明文链接，传输不加密，插件可能被篡改，请谨慎。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (subError.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            subError,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !syncBusy && subUrl.isNotBlank(),
                    onClick = {
                        val urlError = com.mucar.player.data.online
                            .PluginDownload.validateUrl(subUrl)
                        if (urlError != null) {
                            subError = urlError
                        } else {
                            val added = com.mucar.player.data.online
                                .PluginSubscriptions.add(subUrl, subName)
                            if (added == null) {
                                subError = "订阅源链接不合法"
                            } else {
                                val (next, sub, isNew) = added
                                subscriptions = next
                                showAddSubscription = false
                                Toast.makeText(
                                    ctx,
                                    if (isNew) {
                                        "已添加订阅源「${sub.name}」，正在同步…"
                                    } else {
                                        "订阅源已存在，正在同步…"
                                    },
                                    Toast.LENGTH_SHORT,
                                ).show()
                                launchPluginSync { onProgress ->
                                    com.mucar.player.data.online.PluginSync
                                        .syncOne(sub.id, onProgress)
                                }
                            }
                        }
                    },
                ) { Text("添加并同步") }
            },
            dismissButton = {
                TextButton(
                    enabled = !syncBusy,
                    onClick = { showAddSubscription = false },
                ) { Text("取消") }
            },
        )
    }

    if (showImport) {
        AlertDialog(
            onDismissRequest = { showImport = false; importError = "" },
            title = { Text("导入 MusicFree 插件") },
            text = {
                Column {
                    Text("粘贴 MusicFree 插件内容（module.exports 导出）或订阅清单 JSON",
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
                        Text("正在验证插件...", style = MaterialTheme.typography.labelSmall)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && importText.isNotBlank(), onClick = {
                    busy = true
                    importScope.launch {
                        val sub = com.mucar.player.data.online.PluginDownload
                            .parseSubscription(importText)
                        if (sub != null) {
                            // 粘贴的是订阅清单：展开下载、逐个验证后批量导入
                            if (sub.isEmpty()) {
                                busy = false
                                importError = "订阅清单里没有有效的插件链接"
                                return@launch
                            }
                            val (fetched, fetchBad) = com.mucar.player.data.online
                                .PluginDownload.fetchAll(sub.map { it.url })
                            var current = scripts
                            val okNames = mutableListOf<String>()
                            val failures = fetchBad.toMutableList()
                            for (f in fetched) {
                                val init = com.mucar.player.data.online
                                    .PluginStore.initialize(f.text)
                                if (init.ok) {
                                    val result =
                                        mergeImported(current, f.text, init)
                                    current = result.list
                                    if (result.outcome ==
                                        com.mucar.player.data.online
                                            .PluginInstall.Outcome
                                            .DOWNGRADE_REFUSED
                                    ) {
                                        failures += init.name to result.message
                                    } else {
                                        okNames += result.message +
                                            if (result.warning.isNotBlank()) {
                                                "\n⚠ " + result.warning
                                            } else {
                                                ""
                                            }
                                    }
                                } else {
                                    failures += com.mucar.player.data.online
                                        .PluginDownload.hostOf(f.url) to
                                        init.error.ifBlank { "插件初始化失败" }.take(80)
                                }
                            }
                            busy = false
                            if (okNames.isNotEmpty()) {
                                persistImported(current)
                                showImport = false
                                importText = ""
                                importError = ""
                                importSummary = buildString {
                                    append("订阅导入成功 ${okNames.size} 个：\n")
                                    append(okNames.joinToString("\n") { "✓ $it" })
                                    if (failures.isNotEmpty()) {
                                        append("\n失败 ${failures.size} 个：\n")
                                        append(failures.joinToString("\n") {
                                            "✗ ${it.first}：${it.second}"
                                        })
                                    }
                                }
                            } else {
                                importError = "订阅导入全部失败：" +
                                    failures.joinToString("；") { "${it.first} ${it.second}" }
                            }
                            return@launch
                        }
                        val init = com.mucar.player.data.online.PluginStore.initialize(importText)
                        busy = false
                        if (!init.ok) {
                            importError = init.error.ifBlank { "插件初始化失败" }
                        } else {
                            val result = mergeImported(scripts, importText, init)
                            if (result.outcome ==
                                com.mucar.player.data.online.PluginInstall
                                    .Outcome.DOWNGRADE_REFUSED
                            ) {
                                // 防降级拒绝：不保存、弹窗保留并说明原因
                                importError = result.message
                            } else {
                                persistImported(result.list)
                                showImport = false
                                importText = ""
                                importError = ""
                                Toast.makeText(
                                    ctx,
                                    result.message +
                                        if (result.warning.isNotBlank()) {
                                            "\n⚠ " + result.warning
                                        } else {
                                            ""
                                        },
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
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
            title = {
                Text(
                    if (summary.startsWith("插件同步")) "同步结果"
                    else "导入结果",
                )
            },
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
            title = { Text("在线导入 MusicFree 插件") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 440.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        "粘贴插件或订阅清单（.json 含 plugins 数组）链接，每行一个，可多个。在线插件由第三方提供，" +
                            "MuMusic 不内置、不校验内容，请确认来源可信。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = onlineUrlText,
                        onValueChange = {
                            onlineUrlText = it
                            // 改了链接就作废上一轮待确认结果，避免确认错插件
                            onlinePending = emptyList(); onlineFailures = emptyList()
                            onlineManifestUrls = emptyList()
                            onlineError = ""
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp, max = 160.dp),
                        placeholder = { Text("https://example.com/plugin.js 或订阅清单 .json") },
                        enabled = !onlineBusy,
                    )
                    if (urls.any {
                            com.mucar.player.data.online.PluginDownload.isPlainHttp(it)
                        }
                    ) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "⚠ 含 http 明文链接，传输不加密，插件可能被篡改，请谨慎。",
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
                            "已下载并验证通过，确认后导入：" +
                                if (onlineManifestUrls.isNotEmpty()) {
                                    "（其中 ${onlineManifestUrls.size} 个订阅清单" +
                                        "将保存为订阅源，可一键更新）"
                                } else {
                                    ""
                                },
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
                                    append("\n平台 " + pending.init.sources
                                        .joinToString("/") { it.removePrefix("mf:") }
                                        .ifBlank { "未声明" })
                                    append(" · 能力 " + pending.init.actions
                                        .map { pluginActionLabel(it) }.distinct()
                                        .joinToString("/").ifBlank { "播放解析" })
                                    append("\nSHA " + pending.sha256.take(12))
                                    append(" · 来自 " + pending.host)
                                    com.mucar.player.data.online.PluginInstall
                                        .downgradeNote(scripts, pending.init)
                                        ?.let { append("\n⚠ " + it) }
                                    if (pending.init.warning.isNotBlank()) {
                                        append("\n⚠ " + pending.init.warning)
                                    }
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
                                // 多链接并行获取验证（上限 4）；链接是订阅清单时
                                // 展开其中每个插件批量获取，进度按已完成数涨。
                                onlineProgress = "正在获取 0/${urls.size}…"
                                try {
                                    val fetchResult = com.mucar.player
                                        .data.online.PluginDownload
                                        .fetchAllDetailed(urls) { done, total ->
                                            onlineProgress = "正在获取 $done/$total…"
                                        }
                                    val fetched = fetchResult.fetched
                                    val fetchBad = fetchResult.failures
                                    onlineManifestUrls =
                                        fetchResult.manifestUrls
                                    val pending = mutableListOf<PendingOnlineScript>()
                                    val failures = fetchBad.toMutableList()
                                    fetched.forEachIndexed { i, f ->
                                        onlineProgress =
                                            "正在验证 ${i + 1}/${fetched.size}…"
                                        val host = com.mucar.player.data.online
                                            .PluginDownload.hostOf(f.url)
                                            .ifBlank { "链接 ${i + 1}" }
                                        // 导入校验含闸门长排队+繁忙重试，超时须容纳多轮等待
                                        val init = withTimeoutOrNull(90_000L) {
                                            com.mucar.player.data.online
                                                .PluginStore.initialize(f.text)
                                        }
                                        if (init != null && init.ok) {
                                            pending += PendingOnlineScript(
                                                host = host,
                                                content = f.text,
                                                init = init,
                                                sha256 = com.mucar.player.data
                                                    .online.PluginStore
                                                    .computeSha256(f.text),
                                            )
                                        } else {
                                            failures += host to
                                                (init?.error?.ifBlank { null }
                                                    ?: "验证超时/插件初始化失败").take(80)
                                        }
                                    }
                                    onlinePending = pending
                                    onlineFailures = failures
                                    if (pending.isEmpty() && failures.isEmpty()) {
                                        onlineError = "没有可导入的插件"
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
                            var refused = 0
                            var unchanged = 0
                            onlinePending.forEach { pending ->
                                val result = mergeImported(
                                    current, pending.content, pending.init,
                                )
                                current = result.list
                                when (result.outcome) {
                                    com.mucar.player.data.online.PluginInstall
                                        .Outcome.UPDATED -> updated++
                                    com.mucar.player.data.online.PluginInstall
                                        .Outcome.DOWNGRADE_REFUSED -> refused++
                                    com.mucar.player.data.online.PluginInstall
                                        .Outcome.UNCHANGED -> unchanged++
                                    else -> {}
                                }
                            }
                            persistImported(current)
                            // 订阅清单链接自动保存为订阅源，后续一键更新
                            var savedSubs = 0
                            onlineManifestUrls.forEach { manifestUrl ->
                                val added = com.mucar.player.data.online
                                    .PluginSubscriptions.add(manifestUrl)
                                if (added != null && added.third) savedSubs++
                            }
                            if (onlineManifestUrls.isNotEmpty()) {
                                subscriptions = com.mucar.player.data.online
                                    .PluginSubscriptions.all()
                            }
                            Toast.makeText(
                                ctx,
                                "已处理 ${onlinePending.size} 个插件" +
                                    if (savedSubs > 0) {
                                        "，已保存 $savedSubs 个订阅源"
                                    } else {
                                        ""
                                    } +
                                    if (updated > 0) "（更新 $updated 个）" else "" +
                                    if (unchanged > 0) "（已最新 $unchanged 个）" else "" +
                                    if (refused > 0) {
                                        "（拒绝降级 $refused 个，未覆盖新版）"
                                    } else {
                                        ""
                                    },
                                Toast.LENGTH_LONG,
                            ).show()
                            showOnlineImport = false
                            onlineUrlText = ""
                            onlinePending = emptyList()
                            onlineFailures = emptyList()
                            onlineManifestUrls = emptyList()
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

/** 扫描目录黑白名单入口行 + 管理弹窗（SAF 选目录或手动填路径）。 */
@Composable
internal fun ScanDirsRow(events: SettingsEvents) {
    val ctx = LocalContext.current
    var show by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(com.mucar.player.data.Prefs.scanMode) }
    var dirs by remember {
        mutableStateOf(com.mucar.player.data.Prefs.scanDirs.sorted())
    }
    var manualPath by remember { mutableStateOf("") }

    fun persist(newMode: Int, newDirs: List<String>) {
        mode = newMode
        dirs = newDirs.distinct().sorted()
        com.mucar.player.data.Prefs.scanMode = newMode
        com.mucar.player.data.Prefs.scanDirs = dirs.toSet()
        events.onRefreshLibrary()
    }

    val treeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            val docId = runCatching {
                android.provider.DocumentsContract.getTreeDocumentId(uri)
            }.getOrNull()
            val path = docId?.let {
                com.mucar.player.data.ScanFilter.treeDocIdToPath(it)
            }
            if (path.isNullOrBlank()) {
                Toast.makeText(ctx, "这个目录无法转成路径，请手动填路径",
                    Toast.LENGTH_LONG).show()
            } else {
                persist(mode, dirs + path)
                Toast.makeText(ctx, "已添加扫描目录：$path", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val summary = when (mode) {
        com.mucar.player.data.ScanFilter.MODE_WHITELIST ->
            if (dirs.isEmpty()) "白名单未选目录（暂按全部扫描）"
            else "只扫所选 ${dirs.size} 个目录"
        com.mucar.player.data.ScanFilter.MODE_BLACKLIST ->
            if (dirs.isEmpty()) "黑名单未选目录（暂按全部扫描）"
            else "排除所选 ${dirs.size} 个目录"
        else -> "扫描全部目录"
    }
    ActionRow(
        Icons.Rounded.Folder, "扫描目录", summary,
        anchor = "library.scanDirs",
    ) { show = true }

    if (show) {
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text("扫描目录") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 500.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        "按目录过滤曲库（基于系统媒体库，已下载歌曲不受影响）。" +
                            "白名单=只显示所选目录的歌；黑名单=隐藏所选目录的歌。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    SettingsChipRow {
                        ModeChip("全部扫描", mode == 0) { persist(0, dirs) }
                        ModeChip("只扫所选", mode == 1) { persist(1, dirs) }
                        ModeChip("排除所选", mode == 2) { persist(2, dirs) }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (dirs.isEmpty()) {
                        Text(
                            "还没选目录。点下方「选择目录」用系统文件选择器选，" +
                                "或手动填路径（如 /storage/emulated/0/Music）。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        dirs.forEach { dir ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    dir,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = {
                                    persist(mode, dirs - dir)
                                }) { Text("移除") }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        manualPath, { manualPath = it },
                        label = { Text("手动填目录路径") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row {
                        TextButton(onClick = { treeLauncher.launch(null) }) {
                            Text("选择目录")
                        }
                        TextButton(
                            enabled = manualPath.trim().startsWith("/"),
                            onClick = {
                                persist(mode, dirs + manualPath.trim())
                                manualPath = ""
                            },
                        ) { Text("添加路径") }
                    }
                    if (mode != 0 && dirs.isEmpty()) {
                        Text(
                            "注意：已选黑/白名单但没选目录，暂时仍按全部扫描，" +
                                "选好目录后立即生效。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { show = false }) { Text("完成") }
            },
        )
    }
}
