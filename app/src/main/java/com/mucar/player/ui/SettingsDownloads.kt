package com.mucar.player.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mucar.player.data.online.DownloadQueueLogic
import com.mucar.player.data.online.DownloadQueueManager
import com.mucar.player.data.online.DownloadStatus
import com.mucar.player.data.online.OnlineDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 设置 · 下载管理：队列（排队/下载中/暂停/失败）+ 并发设置 + 已下载管理。
 * 入口：设置 → 网络与存储 → 下载管理；在线歌曲点下载后进这里看进度。
 * 暂停保留断点残片，继续时 Range 续传（服务器不支持则整首重下）。
 */
@Composable
internal fun SettingsDownloadsSection(events: SettingsEvents) {
    val ctx = LocalContext.current
    val card = MaterialTheme.colorScheme.surface
    val scope = rememberCoroutineScope()
    val tasks by DownloadQueueManager.tasks.collectAsStateWithLifecycle()
    var concurrency by remember { mutableStateOf(DownloadQueueManager.concurrency) }
    var downloaded by remember {
        mutableStateOf<List<OnlineDownloader.DownloadedEntry>?>(null)
    }
    var deleteCandidate by remember {
        mutableStateOf<OnlineDownloader.DownloadedEntry?>(null)
    }

    fun refreshDownloaded() {
        scope.launch {
            downloaded = withContext(Dispatchers.IO) {
                OnlineDownloader.downloadedEntries(ctx)
            }
        }
    }
    LaunchedEffect(Unit) {
        DownloadQueueManager.restore(ctx)
        refreshDownloaded()
    }
    // 有任务完成时刷新已下载列表
    LaunchedEffect(tasks.count { it.status == DownloadStatus.Done }) {
        refreshDownloaded()
    }

    SectionHeader("下载队列")
    SettingsCard(cardColor = card) {
        Column(
            modifier = Modifier.fillMaxWidth().settingsAnchor("network.downloadQueue")
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("同时下载", style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onBackground)
                    Text("并发越高越快，也越占网速；改动立即生效",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                SettingsValueText("$concurrency 首")
            }
            Spacer(Modifier.height(10.dp))
            SettingsChipRow {
                listOf(1, 2, 3, 5).forEach { n ->
                    ModeChip(label = "$n 首", selected = concurrency == n) {
                        concurrency = n
                        DownloadQueueManager.setConcurrency(n)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row {
                TextButton(
                    enabled = tasks.any { DownloadQueueLogic.canPause(it.status) },
                    onClick = { DownloadQueueManager.pauseAll() },
                ) { Text("全部暂停") }
                TextButton(
                    enabled = tasks.any { it.status == DownloadStatus.Paused },
                    onClick = { DownloadQueueManager.resumeAll() },
                ) { Text("全部继续") }
                TextButton(
                    enabled = tasks.any {
                        it.status == DownloadStatus.Done ||
                            it.status == DownloadStatus.Cancelled
                    },
                    onClick = { DownloadQueueManager.clearFinished() },
                ) { Text("清除已完成") }
            }
        }
    }

    SettingsCard(cardColor = card) {
        if (tasks.isEmpty()) {
            Text(
                "队列是空的。在线搜索或播放页点「下载」的歌会出现在这里，可暂停、继续、重试。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            )
        } else {
            tasks.forEachIndexed { i, task ->
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(task.title, style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${task.artist} · ${task.statusLabel}" +
                                    if (task.error.isNotBlank() &&
                                        task.status == DownloadStatus.Failed
                                    ) " · ${task.error}" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (task.status == DownloadStatus.Failed) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (DownloadQueueLogic.canPause(task.status)) {
                            TextButton(onClick = { DownloadQueueManager.pause(task.id) }) {
                                Text("暂停")
                            }
                        }
                        if (DownloadQueueLogic.canResume(task.status)) {
                            TextButton(onClick = { DownloadQueueManager.resume(task.id) }) {
                                Text("继续")
                            }
                        }
                        if (task.status == DownloadStatus.Failed ||
                            task.status == DownloadStatus.Cancelled
                        ) {
                            TextButton(onClick = { DownloadQueueManager.retry(task.id) }) {
                                Text("重试")
                            }
                        }
                        if (DownloadQueueLogic.canCancel(task.status)) {
                            TextButton(onClick = { DownloadQueueManager.cancel(task.id) }) {
                                Text("取消")
                            }
                        }
                        IconButton(onClick = { DownloadQueueManager.remove(task.id) }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "移除记录",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (task.status == DownloadStatus.Running ||
                        task.status == DownloadStatus.Paused
                    ) {
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { task.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = MaterialTheme.colorScheme.onBackground,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                    }
                }
                if (i < tasks.lastIndex) ThinDivider()
            }
        }
    }

    SectionHeader("已下载歌曲")
    SettingsCard(cardColor = card) {
        val entries = downloaded
        when {
            entries == null -> Text(
                "正在读取下载清单…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            )
            entries.isEmpty() -> Text(
                "还没有已下载歌曲。下载完成的歌会出现在这里，也会进曲库。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            )
            else -> {
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(
                        "共 ${entries.size} 首 · " +
                            com.mucar.player.data.CacheManager.formatBytes(
                                entries.sumOf { it.bytes },
                            ) + "（含同名歌词）",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        "批量删除在「网络与存储 · 已下载歌曲」里；这里可单首删除。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Divider()
                entries.take(100).forEachIndexed { i, entry ->
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.CloudDownload, contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.title, style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(entry.artist, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        SettingsValueText(
                            com.mucar.player.data.CacheManager.formatBytes(entry.bytes),
                        )
                        IconButton(onClick = { deleteCandidate = entry }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除下载",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (i < minOf(entries.size, 100) - 1) ThinDivider()
                }
                if (entries.size > 100) {
                    Text(
                        "只显示最近 100 首，其余在「网络与存储 · 已下载歌曲」批量管理。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }

    deleteCandidate?.let { entry ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("删除这首下载？") },
            text = {
                Text(
                    "将删除「${entry.title}」的音频与同名歌词，并从曲库移除。删掉后可重新下载。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteCandidate = null
                    scope.launch {
                        val n = withContext(Dispatchers.IO) {
                            OnlineDownloader.deleteDownloadedPaths(ctx, setOf(entry.path))
                        }
                        Toast.makeText(
                            ctx, if (n > 0) "已删除下载" else "删除失败",
                            Toast.LENGTH_SHORT,
                        ).show()
                        refreshDownloaded()
                        events.onRefreshLibrary()
                    }
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) { Text("取消") }
            },
        )
    }
}
