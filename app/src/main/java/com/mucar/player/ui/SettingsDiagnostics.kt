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

/** 设置 · 数据与诊断（权限总览/备份/日志/崩溃/播放诊断）。关于页见 SettingsAbout。 */

@Composable
internal fun SettingsDiagnosticsSection(events: SettingsEvents) {
    val ctx = LocalContext.current
    val card = MaterialTheme.colorScheme.surface
    var diagText by remember { mutableStateOf<String?>(null) }
    var crashText by remember { mutableStateOf<String?>(null) }
    var showLogChoice by remember { mutableStateOf(false) }
    var showClearLog by remember { mutableStateOf(false) }
    var showBackup by remember { mutableStateOf(false) }
    var logFilter by remember {
        mutableStateOf(com.mucar.player.data.LogFilter.ALL)
    }

    // ---------- 权限总览 ----------
    var permTick by remember { mutableStateOf(0) }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { permTick++ }
    fun openPermSettings(intent: Intent) {
        runCatching { permLauncher.launch(intent) }
            .onFailure { runCatching { ctx.startActivity(intent) } }
    }
    // permTick 变化时重读四项权限状态（从系统设置返回后刷新）
    val permStates = remember(permTick) {
        val notifGranted = if (Build.VERSION.SDK_INT >= 33) {
            androidx.core.content.ContextCompat.checkSelfPermission(
                ctx, android.Manifest.permission.POST_NOTIFICATIONS,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val notifEnabled = androidx.core.app.NotificationManagerCompat
            .from(ctx).areNotificationsEnabled()
        listOf(
            Triple(
                "通知",
                if (notifGranted && notifEnabled) "已允许" else "未允许",
                "播放条 / 锁屏控制需要通知权限",
            ),
            Triple(
                "所有文件访问",
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R ||
                    android.os.Environment.isExternalStorageManager()
                ) "已允许" else "未允许",
                "读取歌曲同目录 .lrc 歌词需要",
            ),
            Triple(
                "悬浮窗",
                if (android.provider.Settings.canDrawOverlays(ctx)) "已允许" else "未允许",
                "桌面浮动歌词需要显示在其他应用上层",
            ),
            Triple(
                "定位（粗略）",
                if (com.mucar.player.data.WeatherStore.hasPermission(ctx)) "已允许" else "未允许",
                "首页问候天气与场景推荐需要",
            ),
        )
    }
    SectionHeader("权限总览")
    SettingsCard(cardColor = card) {
        Column(modifier = Modifier.fillMaxWidth().settingsAnchor("diagnostics.permissions")) {
            permStates.forEachIndexed { i, (title, status, note) ->
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .clickable {
                            when (i) {
                                0 -> openPermSettings(
                                    Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(
                                            android.provider.Settings.EXTRA_APP_PACKAGE,
                                            ctx.packageName,
                                        ),
                                )
                                1 -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                    openPermSettings(
                                        Intent(
                                            android.provider.Settings
                                                .ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                            android.net.Uri.parse("package:${ctx.packageName}"),
                                        ),
                                    )
                                }
                                2 -> openPermSettings(
                                    Intent(
                                        android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        android.net.Uri.parse("package:${ctx.packageName}"),
                                    ),
                                )
                                else -> openPermSettings(
                                    Intent(
                                        android.provider.Settings
                                            .ACTION_APPLICATION_DETAILS_SETTINGS,
                                        android.net.Uri.parse("package:${ctx.packageName}"),
                                    ),
                                )
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground)
                        Text(note, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        status,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (status == "已允许") {
                            MaterialTheme.colorScheme.onBackground
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp))
                }
                if (i < permStates.lastIndex) Divider()
            }
        }
    }

    SectionHeader("数据与诊断")
    SettingsCard(cardColor = card) {
        ActionRow(Icons.Rounded.BugReport, "播放诊断",
            "某首歌没声音/播不了时，先播一下再看这里", anchor = "diagnostics.playback") { diagText = events.onDiagnostics() }
        Divider()
        ActionRow(Icons.Rounded.BugReport, "查看崩溃记录",
            "闪退后这里会保存出错原因，可复制发给开发者", anchor = "diagnostics.crash") {
            val log = CrashReporter.lastCrash(ctx)
            if (log == null) Toast.makeText(ctx, "暂无崩溃记录", Toast.LENGTH_SHORT).show()
            else crashText = log
        }
        Divider()
        ActionRow(Icons.Rounded.Backup, "备份与恢复",
            "勾选分类导出到文件/WebDAV，恢复前预览、选追加或替换",
            anchor = "diagnostics.backupExport") { showBackup = true }
        Divider()
        ActionRow(Icons.Rounded.Restore, "WebDAV 备份",
            "把备份传到 NAS，或从 NAS 拉回恢复（密码加密存储）",
            anchor = "diagnostics.backupImport") { showBackup = true }
        Divider()
        ActionRow(Icons.Rounded.BugReport, "诊断日志",
            "播放/歌词/封面/通知链路的完整 debug 日志，可复制或分享", anchor = "diagnostics.log") {
            showLogChoice = true
        }
        Divider()
        ActionRow(Icons.Rounded.DeleteOutline, "清除调试日志",
            "删除全部历史日志与崩溃记录，新日志从空开始", anchor = "diagnostics.clearLog") {
            showClearLog = true
        }
    }

    if (showBackup) {
        BackupDialog(
            onDismiss = { showBackup = false },
            onRestored = { events.onBackupRestored() },
        )
    }
    if (showClearLog) {
        AlertDialog(
            onDismissRequest = { showClearLog = false },
            title = { Text("清除调试日志") },
            text = {
                Text(
                    "将删除全部历史调试日志、崩溃记录和分享导出的日志文件，无法恢复。" +
                        "旧日志里可能有插件的请求参数，停用插件后建议清掉。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showClearLog = false
                    val r = com.mucar.player.data.AppLog.clearAll(ctx)
                    val msg = if (r.failedFiles > 0) {
                        "已清除 ${r.deletedFiles} 个文件，${r.failedFiles} 个删除失败"
                    } else if (r.deletedFiles == 0) {
                        "没有可清除的日志"
                    } else {
                        "已清除全部调试日志（${r.deletedFiles} 个文件）"
                    }
                    Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                }) { Text("清除") }
            },
            dismissButton = {
                TextButton(onClick = { showClearLog = false }) { Text("取消") }
            },
        )
    }

    if (showLogChoice) {
        AlertDialog(
            onDismissRequest = { showLogChoice = false },
            title = { Text("诊断日志") },
            text = {
                Column {
                    Text(
                        "完整 debug 日志（播放/歌词/封面/通知链路），选一种方式发给开发者。日志太长发不完整时，先选过滤档位只复制相关段落。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    SettingsChipRow {
                        com.mucar.player.data.LogFilter.entries.forEach { f ->
                            ModeChip(f.label, logFilter == f) { logFilter = f }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    ActionRow(Icons.Rounded.BugReport, "复制日志", "复制到剪贴板，自己粘贴发送") {
                        showLogChoice = false
                        val text = com.mucar.player.data.AppLog.filterExport(events.onExportLog(), logFilter)
                        if (text.isBlank()) {
                            Toast.makeText(ctx, "暂时没有日志可导出，先播一首歌再试", Toast.LENGTH_SHORT).show()
                        } else {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("MuMusic log", text.take(200_000)))
                            val msg = if (text.length > 200_000) {
                                "日志过长已截断，可用分享发完整文件"
                            } else {
                                "已复制${logFilter.label}日志到剪贴板"
                            }
                            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                    ActionRow(Icons.Rounded.BugReport, "分享日志", "以文件方式用微信/QQ/邮件发送完整日志") {
                        showLogChoice = false
                        val text = com.mucar.player.data.AppLog.filterExport(events.onExportLog(), logFilter)
                        if (text.isBlank()) {
                            Toast.makeText(ctx, "暂时没有日志可导出", Toast.LENGTH_SHORT).show()
                        } else {
                            // 全文塞 EXTRA_TEXT 会超 Binder 事务上限，chooser 起不来；
                            // 改写 cacheDir 文件 + FileProvider 以附件分享。
                            val file = runCatching {
                                val stamp = java.text.SimpleDateFormat(
                                    "yyyyMMdd-HHmmss", java.util.Locale.US,
                                ).format(java.util.Date())
                                java.io.File(ctx.cacheDir, "mumusic-log-$stamp.txt").apply {
                                    writeText(text, Charsets.UTF_8)
                                }
                            }.getOrNull()
                            if (file == null) {
                                Toast.makeText(ctx, "日志文件写入失败，请改用复制", Toast.LENGTH_SHORT).show()
                            } else runCatching {
                                val uri = androidx.core.content.FileProvider.getUriForFile(
                                    ctx, "${ctx.packageName}.fileprovider", file,
                                )
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "MuMusic diagnostic log")
                                    putExtra(Intent.EXTRA_TEXT, "MuMusic 诊断日志（${logFilter.label}），见附件。")
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                ctx.startActivity(Intent.createChooser(send, "分享 MuMusic 日志"))
                            }.onFailure {
                                Toast.makeText(ctx, "没有可用的分享应用", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLogChoice = false }) { Text("取消") }
            },
        )
    }
    diagText?.let { log ->
        InfoDialog(title = "播放诊断", text = log, onClose = { diagText = null }, ctx = ctx, label = "MuMusic diag")
    }
    crashText?.let { log ->
        AlertDialog(
            onDismissRequest = { crashText = null },
            title = { Text("崩溃日志") },
            text = { Text(log, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("MuMusic crash", log))
                    Toast.makeText(ctx, "已复制到剪贴板", Toast.LENGTH_SHORT).show()
                    crashText = null
                }) { Text("复制") }
            },
            dismissButton = {
                TextButton(onClick = {
                    CrashReporter.clear(ctx)
                    Toast.makeText(ctx, "已清除", Toast.LENGTH_SHORT).show()
                    crashText = null
                }) { Text("清除") }
            },
        )
    }
}
