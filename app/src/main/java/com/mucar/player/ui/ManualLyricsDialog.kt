package com.mucar.player.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mucar.player.data.Lyrics
import com.mucar.player.data.ManualLyricLogic
import com.mucar.player.data.ManualLyricSearch
import com.mucar.player.data.ManualLyricsStore
import com.mucar.player.data.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 手动搜索歌词并关联保存：改关键词搜候选（插件 + 四源/LrcAPI），
 * 点候选预览前几行，确认关联后保存，优先级最高。
 */
@Composable
internal fun ManualLyricsDialog(
    song: Song,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var keyword by remember(song.id) {
        mutableStateOf("${song.title} ${song.artist}".trim())
    }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var candidates by remember {
        mutableStateOf<List<ManualLyricSearch.Candidate>>(emptyList())
    }
    var preview by remember {
        mutableStateOf<Pair<ManualLyricSearch.Candidate, String>?>(null)
    }
    val existing = remember(song.id) { ManualLyricsStore.entry(ctx, song.id) }

    fun search() {
        if (keyword.isBlank() || busy) return
        busy = true
        status = "正在搜索候选…"
        candidates = emptyList()
        preview = null
        scope.launch {
            val pluginHits = runCatching {
                ManualLyricSearch.searchPlugins(keyword.trim())
            }.getOrDefault(emptyList())
            val builtin = if (pluginHits.isEmpty()) {
                runCatching {
                    val parts = keyword.trim().split(Regex("\\s+"), limit = 2)
                    ManualLyricSearch.searchBuiltin(
                        ctx, song,
                        title = parts.getOrNull(0) ?: song.title,
                        artist = parts.getOrNull(1) ?: song.artist,
                    )
                }.getOrNull()
            } else null
            candidates = pluginHits + listOfNotNull(builtin)
            busy = false
            status = when {
                candidates.isNotEmpty() -> "找到 ${candidates.size} 个候选，点一个预览歌词"
                else -> "没找到候选。换个关键词试试；插件搜索需要先导入 MusicFree 插件"
            }
        }
    }
    LaunchedEffect(song.id) { search() }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("手动搜索歌词") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    "为「${song.title} · ${song.artist}」选一份歌词关联保存，" +
                        "之后优先显示这份，不再自动匹配。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (existing != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "当前已关联：${existing.matchedTitle} · ${existing.matchedArtist}" +
                            "（${existing.source}）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        keyword, { keyword = it },
                        label = { Text("歌名 歌手") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(enabled = !busy, onClick = { search() }) {
                        Text(if (busy) "搜索中…" else "搜索")
                    }
                }
                if (status.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(status, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                candidates.forEach { cand ->
                    Spacer(Modifier.height(4.dp))
                    Column(
                        modifier = Modifier.fillMaxWidth().clickable(enabled = !busy) {
                            busy = true
                            status = "正在取歌词预览…"
                            scope.launch {
                                val lrc = withContext(Dispatchers.IO) {
                                    runCatching {
                                        cand.lrc ?: ManualLyricSearch
                                            .fetchPluginLyric(cand)
                                    }.getOrNull()
                                }
                                busy = false
                                if (lrc.isNullOrBlank()) {
                                    status = "这个候选没取到歌词，换一个试试"
                                } else {
                                    preview = cand to lrc
                                    status = "预览无误就点「关联保存」"
                                }
                            }
                        },
                    ) {
                        Text(
                            "${cand.title} · ${cand.artist}",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            listOf(cand.album, cand.sourceLabel)
                                .filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                preview?.let { (cand, lrc) ->
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "预览：${cand.title}（${ManualLyricLogic.lineCount(lrc)} 行）",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    ManualLyricLogic.previewLines(lrc, 6).forEach { line ->
                        Text(line, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = {
            val p = preview
            TextButton(
                enabled = !busy && p != null,
                onClick = {
                    if (p == null) return@TextButton
                    val ok = ManualLyricsStore.save(
                        ctx, song.id, p.second,
                        source = p.first.sourceLabel,
                        matchedTitle = p.first.title,
                        matchedArtist = p.first.artist,
                    )
                    Toast.makeText(
                        ctx, if (ok) "歌词已关联保存" else "保存失败：歌词为空",
                        Toast.LENGTH_SHORT,
                    ).show()
                    if (ok) {
                        onSaved()
                        onDismiss()
                    }
                },
            ) { Text("关联保存") }
        },
        dismissButton = {
            Row {
                if (existing != null) {
                    TextButton(enabled = !busy, onClick = {
                        ManualLyricsStore.clear(ctx, song.id)
                        Toast.makeText(ctx, "已清除手动关联，恢复自动歌词",
                            Toast.LENGTH_SHORT).show()
                        onSaved()
                        onDismiss()
                    }) { Text("清除关联") }
                }
                TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

/** 简单编辑歌词：改文本/时间戳后保存为手动关联；不做译文。 */
@Composable
internal fun EditLyricsDialog(
    song: Song,
    currentLyrics: Lyrics?,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val ctx = LocalContext.current
    val initial = remember(song.id) {
        ManualLyricsStore.entry(ctx, song.id)?.lrc
            ?: ManualLyricLogic.serialize(currentLyrics)
    }
    var text by remember(song.id) { mutableStateOf(initial) }
    var error by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑歌词") },
        text = {
            Column {
                Text(
                    "改完保存为这首歌的手动歌词，优先显示。带 [00:12.00] " +
                        "时间戳的逐行同步；纯文本逐行显示。不支持译文行。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    text, { text = it; error = "" },
                    label = { Text("歌词文本") },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 220.dp, max = 380.dp),
                )
                if (error.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(error, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val normalized = ManualLyricLogic.normalizeEdited(text)
                if (normalized == null) {
                    error = "歌词为空或没有有效正文，检查后再保存"
                } else {
                    val ok = ManualLyricsStore.save(
                        ctx, song.id, normalized,
                        source = "手动编辑",
                        matchedTitle = song.title,
                        matchedArtist = song.artist,
                    )
                    Toast.makeText(
                        ctx, if (ok) "歌词已保存" else "保存失败",
                        Toast.LENGTH_SHORT,
                    ).show()
                    if (ok) {
                        onSaved()
                        onDismiss()
                    }
                }
            }) { Text("保存歌词") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}
