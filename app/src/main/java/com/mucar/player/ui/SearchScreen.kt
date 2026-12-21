package com.mucar.player.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mucar.player.data.Song
import com.mucar.player.data.online.OnlineSearch
import com.mucar.player.ui.hig.GlassStyle.glassCard
import com.mucar.player.ui.theme.Dimens
import com.mucar.player.ui.theme.MToken
import com.mucar.player.ui.theme.hyperOsTopSafe
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 手机端搜索页（v1 · 设计 Token 版）。
 * 顶部搜索框 + 四平台并发去重网络搜索 + 本地库过滤，体现「4源并发 · 去重」优势。
 */
@Composable
fun SearchScreen(
    query: String,
    onQueryChange: (String) -> Unit,
    localSongs: List<Song>,
    onPlayLocal: (List<Song>, Int) -> Unit,
    onPlayOnline: (String, String, String, String, String) -> Unit,
    onDownload: (OnlineSearch.Result) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var netResults by remember { mutableStateOf<List<OnlineSearch.Result>>(emptyList()) }
    var netLoading by remember { mutableStateOf(false) }
    var netSearched by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var netJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(query) {
        val keyword = query.trim()
        netJob?.cancel()
        if (keyword.isBlank()) {
            netResults = emptyList(); netSearched = false; return@LaunchedEffect
        }
        netJob = scope.launch {
            netLoading = true; netSearched = true
            netResults = OnlineSearch.search(keyword)
            netLoading = false
        }
    }

    Column(modifier = modifier.fillMaxSize().hyperOsTopSafe().padding(top = 12.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            placeholder = { Text("搜索歌曲、歌手") },
            leadingIcon = { Icon(Icons.Rounded.MusicNote, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(Dimens.RadiusLarge),
        )

        if (query.isNotBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "4源并发 · 已去重",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                if (netLoading) {
                    Spacer(Modifier.width(8.dp))
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                }
            }
        }

        val localFiltered = remember(query, localSongs) {
            if (query.isBlank()) emptyList() else localSongs.filter { s ->
                s.title.contains(query, ignoreCase = true) ||
                    s.artist.contains(query, ignoreCase = true) ||
                    s.album.contains(query, ignoreCase = true)
            }
        }

        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (query.isNotBlank() && localFiltered.isNotEmpty()) {
                item {
                    Text(
                        "本地 · ${localFiltered.size}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(start = 16.dp, top = 4.dp, bottom = 8.dp),
                    )
                }
                itemsIndexed(localFiltered, key = { _, s -> "loc-${s.id}" }) { index, song ->
                    LocalSearchRow(song = song, onClick = { onPlayLocal(localFiltered, index) })
                }
            }

            if (netLoading) {
                item {
                    Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            } else if (netSearched && netResults.isNotEmpty()) {
                item {
                    Text(
                        "网络 · ${netResults.size}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 8.dp),
                    )
                }
                itemsIndexed(netResults, key = { _, r -> "net-${r.source}${r.songId}" }) { _, item ->
                    NetSearchRow(item = item, onClick = {
                        scope.launch {
                            val resolved = OnlineSearch.resolveUrl(item)
                            if (resolved != null) {
                                onPlayOnline(resolved.first, item.title, item.artist, item.album, resolved.second)
                            }
                        }
                    }, onDownload = { onDownload(item) })
                }
            } else if (netSearched && netResults.isEmpty() && !netLoading && localFiltered.isEmpty()) {
                item {
                    Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text("没有找到结果", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalSearchRow(song: Song, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(MToken.RadiusLG))
            .glassCard(shape = RoundedCornerShape(MToken.RadiusLG))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AlbumArt(song = song, modifier = Modifier.size(44.dp), corner = MToken.RadiusSM)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(song.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artist, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Rounded.PlayArrow, contentDescription = "播放", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
    }
}

@Composable
private fun NetSearchRow(item: OnlineSearch.Result, onClick: () -> Unit, onDownload: () -> Unit = {}) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(MToken.RadiusLG))
            .glassCard(shape = RoundedCornerShape(MToken.RadiusLG))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${item.artist} · ${item.sourceLabel} · ${formatMs(item.durationMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (!item.coverUrl.isNullOrBlank()) {
            AlbumArt(
                song = Song(0L, item.coverUrl ?: "", item.title, item.artist, item.album, 0L, item.durationMs),
                modifier = Modifier.size(44.dp), corner = MToken.RadiusSM,
            )
        } else {
            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        }
        IconButton(onClick = { onDownload() }) {
            Icon(Icons.Rounded.Download, contentDescription = "下载到本地", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        }
        Icon(Icons.Rounded.PlayArrow, contentDescription = "播放", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
    }
}

private fun formatMs(ms: Long): String {
    if (ms <= 0) return "--:--"
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
