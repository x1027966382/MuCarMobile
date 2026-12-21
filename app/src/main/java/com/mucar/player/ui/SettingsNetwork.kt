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
internal fun SettingsNetworkSection(state: SettingsState, events: SettingsEvents) {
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
    SectionHeader("Navidrome 音乐库")
    SettingsCard(cardColor = card) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("在 NAS 上用 Docker 部署 Navidrome，把音乐目录交给它管理。填它的地址与账号即可直连播放。地址支持局域网 IP，也支持公网域名加端口（如 http://music.example.com:4533），不限局域网。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    SettingsCard(cardColor = card) {
        if (state.subsonicServers.isEmpty()) {
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text("未添加服务器。", style = MaterialTheme.typography.bodySmall,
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

CacheManagementSection(card)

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


/**
 * 缓存管理：封面/歌词/节拍/天气四类占用 + 单清/全清（确认后执行，IO 线程）。
 * 只清可再生缓存，用户手选封面与歌曲详情/匹配记录不动（见 CacheManager）。
 */
@Composable
internal fun CacheManagementSection(card: Color) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var stats by remember { mutableStateOf<List<com.mucar.player.data.CacheStat>?>(null) }
    var busy by remember { mutableStateOf(false) }
    // null = 不弹窗；Kind = 清一类；ALL 哨兵用单独布尔
    var confirmKind by remember { mutableStateOf<com.mucar.player.data.CacheKind?>(null) }
    var confirmAll by remember { mutableStateOf(false) }

    fun refresh() {
        scope.launch {
            stats = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.mucar.player.data.CacheManager.stats(ctx)
            }
        }
    }
    LaunchedEffect(Unit) { refresh() }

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
                            com.mucar.player.data.CacheManager.formatBytes(stat.bytes),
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
                        com.mucar.player.data.CacheManager.formatBytes(
                            com.mucar.player.data.CacheManager.totalBytes(current),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Spacer(Modifier.width(8.dp))
                    TextButton(
                        enabled = !busy &&
                            com.mucar.player.data.CacheManager.totalBytes(current) > 0L,
                        onClick = { confirmAll = true },
                    ) { Text("全部清除") }
                }
            }
        }
    }

    val kind = confirmKind
    if (kind != null || confirmAll) {
        AlertDialog(
            onDismissRequest = { confirmKind = null; confirmAll = false },
            title = { Text(if (confirmAll) "清除全部缓存？" else "清除${kind?.label}？") },
            text = {
                Text(
                    if (confirmAll) {
                        "封面、歌词、节拍分析与天气缓存都会清掉，之后按需重新下载/分析。" +
                            "歌曲文件、手选封面与匹配记录不受影响。"
                    } else {
                        kind?.note.orEmpty() + "。"
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = kind
                    val all = confirmAll
                    confirmKind = null; confirmAll = false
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
                TextButton(onClick = { confirmKind = null; confirmAll = false }) { Text("取消") }
            },
        )
    }
}
