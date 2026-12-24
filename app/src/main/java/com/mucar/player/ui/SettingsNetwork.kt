package com.mucar.player.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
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
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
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
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.launch

/** 设置 · 网络与存储：Navidrome/Subsonic 服务器管理 + 缓存管理。 */

@Composable
internal fun SettingsNetworkSection(state: SettingsState, events: SettingsEvents, onOpenDownloads: () -> Unit = {}) {
    val ctx = LocalContext.current
    val card = MaterialTheme.colorScheme.surface
    var showSubsonicDialog by remember { mutableStateOf(false) }
    var subsonicBusy by remember { mutableStateOf(false) }
    var wdName by remember { mutableStateOf("") }
    var wdUrl by remember { mutableStateOf("") }
    var wdUser by remember { mutableStateOf("") }
    var wdPass by remember { mutableStateOf("") }
    var wdMsg by remember { mutableStateOf("") }
    var subsonicTestingId by remember { mutableStateOf(-1L) }
    var subsonicTestResult by remember { mutableStateOf<Map<Long, Pair<Boolean, String>>>(emptyMap()) }
    // 离开本页后，仍在飞的回调可能触发本地状态写入；加 alive 防护避免渲染异常
    var settingsAlive by remember { mutableStateOf(true) }
    DisposableEffect(Unit) {
        onDispose { settingsAlive = false }
    }
    SectionHeader("下载")
    SettingsCard(cardColor = card) {
        NavRow(Icons.Rounded.CloudDownload, "下载管理",
            "下载队列 · 暂停/继续/重试 · 并发 · 已下载歌曲",
            anchor = "network.downloadQueue") { onOpenDownloads() }
    }
    SectionHeader("Navidrome 音乐库")
    SettingsCard(cardColor = card) {
        if (state.subsonicServers.isEmpty()) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text("未添加服务器。填 NAS 上 Navidrome 的地址与账号即可直连播放，支持局域网 IP 与公网域名。", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            state.subsonicServers.forEachIndexed { i, srv ->
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(srv.name, style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium)
                            Text(srv.baseUrl, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(enabled = subsonicTestingId != srv.id,
                            onClick = {
                                subsonicTestingId = srv.id
                                subsonicTestResult = subsonicTestResult - srv.id
                                events.onTestSubsonicServer(srv.id) { ok, msg ->
                                    if (settingsAlive) {
                                        subsonicTestingId = -1L
                                        subsonicTestResult = subsonicTestResult + (srv.id to (ok to msg))
                                    }
                                }
                            }) {
                            Icon(Icons.Rounded.Speed, contentDescription = "测试连接延迟",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp))
                        }
                        BrandSwitch(checked = srv.enabled,
                            onCheckedChange = { events.onToggleSubsonicServer(srv.id, it) })
                        IconButton(onClick = { events.onRemoveSubsonicServer(srv.id) }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp))
                        }
                    }
                    if (subsonicTestingId == srv.id) {
                        Text("正在测试连接并测量延迟…", style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    subsonicTestResult[srv.id]?.let { (ok, msg) ->
                        Text((if (ok) "● " else "● ") + msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (ok) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.error)
                    }
                }
                if (i < state.subsonicServers.lastIndex) ThinDivider()
            }
        }
    }
    SettingsCard(cardColor = card) {
        ActionRow(Icons.Rounded.Add, "添加 Navidrome 服务器",
            "填地址 / 账号 / 密码，先测连接再入库", anchor = "network.navidrome") { wdMsg = ""; showSubsonicDialog = true }
    }

    SettingsCard(cardColor = card) {
        Column(
            modifier = Modifier.fillMaxWidth().settingsAnchor("network.pageSize")
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Navidrome 每页条数", style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground)
                    Text("自动 = 按网络快慢动态决定；改动后下次打开浏览页生效",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(10.dp))
                SettingsValueText(SettingsValues.subsonicPageSizeLabel(state.subsonicPageSize))
            }
            Spacer(Modifier.height(10.dp))
            SettingsChipRow {
                listOf(0, 50, 100, 200).forEach { size ->
                    ModeChip(
                        label = if (size == 0) "自动" else "$size 首",
                        selected = state.subsonicPageSize == size,
                    ) {
                        events.onSubsonicPageSize(size)
                    }
                }
            }
        }
    }

    DownloadSettingsSection(card, state, events)
    LrcApiSettingsSection(card)
    CacheManagementSection(card, events)


if (showSubsonicDialog) {
    AlertDialog(
        onDismissRequest = { if (!subsonicBusy) showSubsonicDialog = false },
        title = { Text("添加 Navidrome 服务器") },
        text = {
            Column {
                OutlinedTextField(wdName, { wdName = it }, label = { Text("名称（如 家里NAS）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(wdUrl, { wdUrl = it }, label = { Text("地址 http://域名:4533 或 http://192.168.1.5:4533") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(wdUser, { wdUser = it }, label = { Text("用户名") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(wdPass, { wdPass = it }, label = { Text("密码") }, singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                if (wdMsg.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(wdMsg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (subsonicBusy) {
                    Spacer(Modifier.height(8.dp))
                    Text("正在连接测试…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !subsonicBusy, onClick = {
                subsonicBusy = true
                events.onAddSubsonicServer(wdName, wdUrl, wdUser, wdPass) { err ->
                    subsonicBusy = false
                    if (err.isBlank()) {
                        showSubsonicDialog = false
                        wdName = ""; wdUrl = ""; wdUser = ""; wdPass = ""
                        Toast.makeText(ctx, "Navidrome 已添加并扫描", Toast.LENGTH_SHORT).show()
                    } else wdMsg = err
                }
            }) { Text("添加") }
        },
        dismissButton = { TextButton(enabled = !subsonicBusy, onClick = { showSubsonicDialog = false }) { Text("取消") } },
    )
}

}


/** 在线与下载设置：播放音质 + 下载默认音质 + 下载目录（SAF）。改目录只影响新下载。 */
@Composable
internal fun DownloadSettingsSection(card: Color, state: SettingsState, events: SettingsEvents) {
    val ctx = LocalContext.current
    var quality by remember {
        mutableStateOf(
            com.mucar.player.data.online.DownloadQuality.normalize(
                com.mucar.player.data.Prefs.downloadQuality,
            ),
        )
    }
    var treeName by remember { mutableStateOf(com.mucar.player.data.Prefs.downloadTreeName) }
    val treeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            // 持久化读写授权，重启后仍能写该目录/播已下载歌曲
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            val name = runCatching {
                val docId = android.provider.DocumentsContract.getTreeDocumentId(uri)
                docId.substringAfterLast(':').substringAfterLast('/')
                    .ifBlank { docId }
            }.getOrDefault("所选目录")
            com.mucar.player.data.Prefs.downloadTreeUri = uri.toString()
            com.mucar.player.data.Prefs.downloadTreeName = name
            treeName = name
            Toast.makeText(ctx, "下载目录已改为 $name（新下载生效）", Toast.LENGTH_SHORT).show()
        }
    }
    var playQuality by remember {
        mutableStateOf(
            com.mucar.player.data.online.DownloadQuality.normalize(
                com.mucar.player.data.Prefs.playQuality,
            ),
        )
    }
    SectionHeader("在线与下载")
    SettingsCard(cardColor = card) {
        ToggleRow(
            title = "移动网络播放",
            subtitle = "关闭后在移动数据等计费网络下不播放在线与 Navidrome 歌曲" +
                "（本地歌曲不受影响，正在播的歌不中断、下一首起拦截）",
            checked = state.cellularPlayAllowed,
            anchor = "network.cellularPlay",
            onChange = events.onCellularPlayAllowed,
        )
        Divider()
        ToggleRow(
            title = "移动网络下载",
            subtitle = "关闭后在计费网络下下载任务排队等待，连上 Wi-Fi 自动开始" +
                "（已在下载的任务不中断）",
            checked = state.cellularDownloadAllowed,
            anchor = "network.cellularDownload",
            onChange = events.onCellularDownloadAllowed,
        )
        Divider()
        Column(
            modifier = Modifier.fillMaxWidth().settingsAnchor("network.playQuality")
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Text(
                "在线播放音质", style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                "竞速优先所选档，疑似低档会短等更高档；插件不支持时自动降档，能播优先",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            SettingsChipRow {
                com.mucar.player.data.online.DownloadQuality.TIERS.forEach { tier ->
                    ModeChip(
                        label = com.mucar.player.data.online.DownloadQuality.label(tier)
                            .substringBefore("（"),
                        selected = playQuality == tier,
                    ) {
                        playQuality = tier
                        com.mucar.player.data.Prefs.playQuality = tier
                    }
                }
            }
        }
        Divider()
        Column(
            modifier = Modifier.fillMaxWidth().settingsAnchor("network.downloadQuality")
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Text(
                "默认下载音质", style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                "下载前可临时改这一首；插件/平台不支持所选档时自动降档",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            SettingsChipRow {
                com.mucar.player.data.online.DownloadQuality.TIERS.forEach { tier ->
                    ModeChip(
                        label = com.mucar.player.data.online.DownloadQuality.label(tier)
                            .substringBefore("（"),
                        selected = quality == tier,
                    ) {
                        quality = tier
                        com.mucar.player.data.Prefs.downloadQuality = tier
                    }
                }
            }
        }
        Divider()
        NavRow(
            icon = Icons.Rounded.Folder,
            title = "下载目录",
            subtitle = if (treeName.isBlank()) {
                "App 私有目录；点选改到任意文件夹，新下载进新目录"
            } else {
                "已下载歌曲不迁移、仍可播放；新下载进此目录"
            },
            value = treeName.ifBlank { "默认" },
            anchor = "network.downloadDir",
        ) { treeLauncher.launch(null) }
        if (treeName.isNotBlank()) {
            NavRow(
                icon = Icons.Rounded.Restore,
                title = "恢复默认目录",
                subtitle = "新下载回到 App 私有目录，已下载不受影响",
            ) {
                com.mucar.player.data.Prefs.downloadTreeUri = ""
                com.mucar.player.data.Prefs.downloadTreeName = ""
                treeName = ""
            }
        }
    }
}

/** LrcAPI 自建歌词/封面服务：地址为空不启用；鉴权 key 加密存储、不进日志。 */
@Composable
internal fun LrcApiSettingsSection(card: Color) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var base by remember { mutableStateOf(com.mucar.player.data.Prefs.lrcApiBase) }
    var auth by remember { mutableStateOf(com.mucar.player.data.Prefs.lrcApiAuth) }
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    SectionHeader("LrcAPI 歌词服务")
    SettingsCard(cardColor = card) {
        Column(
            modifier = Modifier.fillMaxWidth().settingsAnchor("network.lrcapi")
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Text(
                "自建 LrcAPI（NAS）优先补歌词/封面，失败回退在线四源。地址留空不启用。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                base, { base = it },
                label = { Text("地址 http://192.168.1.5:28883") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                auth, { auth = it },
                label = { Text("鉴权 key（服务端没设 --auth 就留空）") },
                singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    enabled = !testing,
                    onClick = {
                        com.mucar.player.data.Prefs.lrcApiBase = base
                        com.mucar.player.data.Prefs.lrcApiAuth = auth
                        Toast.makeText(
                            ctx,
                            if (base.isBlank()) "LrcAPI 已停用" else "LrcAPI 已保存",
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                ) { Text("保存") }
                Spacer(Modifier.width(8.dp))
                TextButton(
                    enabled = !testing && base.isNotBlank(),
                    onClick = {
                        testing = true
                        result = null
                        scope.launch {
                            result = com.mucar.player.data.online.LrcApi
                                .testConnection(base, auth)
                            testing = false
                        }
                    },
                ) { Text(if (testing) "测试中…" else "测试连接") }
            }
            result?.let { (ok, msg) ->
                Text(
                    (if (ok) "● " else "● ") + msg,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (ok) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/**
 * 存储占用 + 下载管理 + 缓存管理（设置 · 网络与存储）：
 * - 占用分解：已下载歌曲 / 可再生缓存 / 未登记文件与合计，单色比例条；
 * - 下载管理：多选批量删除（只删清单登记的音频+.lrc），删后刷新曲库；
 * - 缓存管理：封面/歌词/节拍/天气四类单清/全清（原有，只清可再生缓存）。
 * 三块共用一次 IO 扫描，避免重复遍历目录。
 */
@Composable
internal fun CacheManagementSection(card: Color, events: SettingsEvents) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var stats by remember { mutableStateOf<List<com.mucar.player.data.CacheStat>?>(null) }
    var downloads by remember {
        mutableStateOf<List<com.mucar.player.data.online.OnlineDownloader.DownloadedEntry>?>(null)
    }
    var downloadsDirBytes by remember { mutableStateOf(0L) }
    var orphanBytes by remember { mutableStateOf(0L) }
    var orphanCount by remember { mutableStateOf(0) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var busy by remember { mutableStateOf(false) }
    var confirmKind by remember { mutableStateOf<com.mucar.player.data.CacheKind?>(null) }
    var confirmAllCache by remember { mutableStateOf(false) }
    var confirmDeleteDownloads by remember { mutableStateOf(false) }
    var confirmClearOrphans by remember { mutableStateOf(false) }

    fun refresh() {
        scope.launch {
            val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val downloader = com.mucar.player.data.online.OnlineDownloader
                val entries = downloader.downloadedEntries(ctx)
                val orphans = downloader.orphanDownloadFiles(ctx)
                Triple(
                    com.mucar.player.data.CacheManager.stats(ctx),
                    entries,
                    Triple(
                        downloader.downloadsDirUsage(ctx).first,
                        orphans.sumOf { it.length() },
                        orphans.size,
                    ),
                )
            }
            stats = loaded.first
            downloads = loaded.second
            downloadsDirBytes = loaded.third.first
            orphanBytes = loaded.third.second
            orphanCount = loaded.third.third
            selected = DownloadSelection.retainExisting(
                selected, loaded.second.map { it.path },
            )
        }
    }
    LaunchedEffect(Unit) { refresh() }

    val cacheTotal = stats?.let { com.mucar.player.data.CacheManager.totalBytes(it) } ?: 0L
    val downloadedBytes = downloads?.sumOf { it.bytes } ?: 0L
    val storageTotal = downloadsDirBytes + cacheTotal
    val format = com.mucar.player.data.CacheManager::formatBytes

    // ---------- 存储占用分解 ----------
    SectionHeader("存储占用")
    SettingsCard(cardColor = card) {
        Column(
            modifier = Modifier.fillMaxWidth().settingsAnchor("network.storage")
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            if (stats == null || downloads == null) {
                Text(
                    "正在统计存储占用…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                // 单色比例条：黑=下载歌曲，灰=缓存（iOS 27.2 黑白品牌）
                if (storageTotal > 0L) {
                    Row(
                        modifier = Modifier.fillMaxWidth().height(8.dp)
                            .clip(RoundedCornerShape(50)),
                    ) {
                        val downloadWeight =
                            (downloadsDirBytes.toFloat() / storageTotal).coerceIn(0.02f, 0.98f)
                        Box(
                            modifier = Modifier.weight(downloadWeight).fillMaxHeight()
                                .background(MaterialTheme.colorScheme.onBackground),
                        )
                        Box(
                            modifier = Modifier.weight(1f - downloadWeight).fillMaxHeight()
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                }
                StorageBreakdownRow(
                    "已下载歌曲", "${downloads?.size ?: 0} 首 · 含同名歌词",
                    format(downloadedBytes),
                )
                StorageBreakdownRow(
                    "缓存", "封面 / 歌词 / 节拍 / 天气，可再生",
                    format(cacheTotal),
                )
                if (orphanCount > 0) {
                    StorageBreakdownRow(
                        "未登记文件", "$orphanCount 个 · 多为下载中断残留",
                        format(orphanBytes),
                    )
                }
                Divider()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "合计", style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        format(storageTotal),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
                Text(
                    "本地曲库歌曲在系统媒体库里，不计入这里。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }

    // ---------- 下载管理（批量删除） ----------
    SectionHeader("已下载歌曲")
    SettingsCard(cardColor = card) {
        Column(modifier = Modifier.fillMaxWidth().settingsAnchor("network.downloads")) {
            val entries = downloads
            when {
                entries == null -> Text(
                    "正在读取下载清单…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                )
                entries.isEmpty() -> Text(
                    "还没有已下载歌曲。在线搜索里下载的歌会出现在这里，可批量删除。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                )
                else -> {
                    val allPaths = entries.map { it.path }
                    val selectedBytes = entries.filter { it.path in selected }
                        .sumOf { it.bytes }
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = DownloadSelection.isAllSelected(selected, allPaths),
                            onCheckedChange = {
                                selected = DownloadSelection.toggleAll(selected, allPaths)
                            },
                            colors = CheckboxDefaults.colors(
                                checkedColor = MaterialTheme.colorScheme.onBackground,
                                checkmarkColor = MaterialTheme.colorScheme.background,
                            ),
                        )
                        Text(
                            if (selected.isEmpty()) "全选（共 ${entries.size} 首）"
                            else "已选 ${selected.size} 首 · ${format(selectedBytes)}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            enabled = !busy && selected.isNotEmpty(),
                            onClick = {
                                confirmDeleteDownloads = true
                            },
                        ) {
                            Text(
                                "删除所选",
                                color = if (selected.isEmpty()) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            )
                        }
                    }
                    Divider()
                    entries.take(DOWNLOAD_LIST_MAX).forEachIndexed { i, entry ->
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    selected = DownloadSelection.toggle(selected, entry.path)
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = entry.path in selected,
                                onCheckedChange = {
                                    selected = DownloadSelection.toggle(selected, entry.path)
                                },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = MaterialTheme.colorScheme.onBackground,
                                    checkmarkColor = MaterialTheme.colorScheme.background,
                                ),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    entry.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    entry.artist,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            SettingsValueText(format(entry.bytes))
                            Spacer(Modifier.width(8.dp))
                        }
                        if (i < minOf(entries.size, DOWNLOAD_LIST_MAX) - 1) ThinDivider()
                    }
                    if (entries.size > DOWNLOAD_LIST_MAX) {
                        Text(
                            "只显示最近 ${DOWNLOAD_LIST_MAX} 首，其余 ${entries.size - DOWNLOAD_LIST_MAX} 首" +
                                "包含在「全选」里。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        )
                    }
                }
            }
            if (orphanCount > 0) {
                Divider()
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "未登记文件", style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            "$orphanCount 个 · ${format(orphanBytes)}，清理不影响曲库",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        enabled = !busy,
                        onClick = { confirmClearOrphans = true },
                    ) { Text("清理") }
                }
            }
        }
    }

    // ---------- 缓存管理（原有四类） ----------
    SectionHeader("缓存管理")
    SettingsCard(cardColor = card) {
        Column(modifier = Modifier.fillMaxWidth().settingsAnchor("network.cache")) {
            val current = stats
            if (current == null) {
                Text(
                    "正在统计缓存占用…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                )
            } else {
                current.forEachIndexed { i, stat ->
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stat.kind.label, style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onBackground)
                            Text(
                                "${stat.kind.note} · ${stat.count} 项",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            format(stat.bytes),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Spacer(Modifier.width(8.dp))
                        TextButton(
                            enabled = !busy && stat.bytes > 0L,
                            onClick = { confirmKind = stat.kind },
                        ) { Text("清除") }
                    }
                    if (i < current.lastIndex) Divider()
                }
                Divider()
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("全部缓存", style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onBackground)
                        Text("只清可再生缓存，不删歌曲与手选封面",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        format(cacheTotal),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        enabled = !busy && cacheTotal > 0L,
                        onClick = { confirmAllCache = true },
                    ) { Text("全部清除") }
                }
            }
        }
    }

    // ---------- 确认弹窗 ----------
    if (confirmDeleteDownloads) {
        val count = selected.size
        val bytes = downloads?.filter { it.path in selected }?.sumOf { it.bytes } ?: 0L
        AlertDialog(
            onDismissRequest = { confirmDeleteDownloads = false },
            title = { Text("删除所选 $count 首下载？") },
            text = {
                Text(
                    "将删除这 $count 首已下载歌曲的音频与同名歌词（共 ${format(bytes)}），" +
                        "并从曲库移除。本地曲库里的其它歌曲不受影响，删掉后可重新下载。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteDownloads = false
                    val paths = selected
                    busy = true
                    scope.launch {
                        val deleted = kotlinx.coroutines.withContext(
                            kotlinx.coroutines.Dispatchers.IO,
                        ) {
                            com.mucar.player.data.online.OnlineDownloader
                                .deleteDownloadedPaths(ctx, paths)
                        }
                        busy = false
                        selected = emptySet()
                        refresh()
                        events.onRefreshLibrary()
                        Toast.makeText(
                            ctx, "已删除 $deleted 首下载", Toast.LENGTH_SHORT,
                        ).show()
                    }
                }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteDownloads = false }) { Text("取消") }
            },
        )
    }
    if (confirmClearOrphans) {
        AlertDialog(
            onDismissRequest = { confirmClearOrphans = false },
            title = { Text("清理未登记文件？") },
            text = {
                Text(
                    "$orphanCount 个文件（共 ${format(orphanBytes)}）不在下载清单里，" +
                        "多为下载中断的残留。清理不影响曲库与已下载歌曲。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearOrphans = false
                    busy = true
                    scope.launch {
                        val cleared = kotlinx.coroutines.withContext(
                            kotlinx.coroutines.Dispatchers.IO,
                        ) {
                            com.mucar.player.data.online.OnlineDownloader
                                .clearOrphanDownloads(ctx)
                        }
                        busy = false
                        refresh()
                        Toast.makeText(
                            ctx, "已清理 $cleared 个文件", Toast.LENGTH_SHORT,
                        ).show()
                    }
                }) { Text("清理") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearOrphans = false }) { Text("取消") }
            },
        )
    }
    val kind = confirmKind
    if (kind != null || confirmAllCache) {
        AlertDialog(
            onDismissRequest = { confirmKind = null; confirmAllCache = false },
            title = { Text(if (confirmAllCache) "清除全部缓存？" else "清除${kind?.label}？") },
            text = {
                Text(
                    if (confirmAllCache) {
                        "封面、歌词、节拍分析与天气缓存都会清掉，之后按需重新下载/分析。" +
                            "歌曲文件、已下载歌曲、手选封面与匹配记录不受影响。"
                    } else {
                        kind?.note.orEmpty() + "。"
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = kind
                    val all = confirmAllCache
                    confirmKind = null; confirmAllCache = false
                    busy = true
                    scope.launch {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            if (all) {
                                com.mucar.player.data.CacheManager.clearAll(ctx)
                            } else if (target != null) {
                                com.mucar.player.data.CacheManager.clear(ctx, target)
                            }
                        }
                        busy = false
                        refresh()
                        Toast.makeText(ctx, "缓存已清除", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("清除") }
            },
            dismissButton = {
                TextButton(onClick = { confirmKind = null; confirmAllCache = false }) {
                    Text("取消")
                }
            },
        )
    }
}

private const val DOWNLOAD_LIST_MAX = 50

@Composable
private fun StorageBreakdownRow(title: String, note: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground)
            Text(note, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(10.dp))
        SettingsValueText(value)
    }
}
