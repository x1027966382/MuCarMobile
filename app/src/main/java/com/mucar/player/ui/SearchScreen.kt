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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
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
 * 顶部搜索框 + 四平台聚合网络搜索（哪个平台能播用哪个）+ 本地库过滤。
 */
@Composable
fun SearchScreen(
    onBack: () -> Unit = {},
    query: String,
    onQueryChange: (String) -> Unit,
    localSongs: List<Song>,
    onPlayLocal: (List<Song>, Int) -> Unit,
    onPlayOnlineResults: (List<OnlineSearch.Result>, Int) -> Unit,
    onDownload: (OnlineSearch.Result) -> Unit = {},
    /** 下载中的在线曲目 key 集合（source|songId，与 AppRoot 一致），行内显示进度圈 */
    downloadingKeys: Set<String> = emptySet(),
    favorites: Set<Long> = emptySet(),
    onToggleFavorite: (Song) -> Unit = {},
    /** 全局搜索并入 Navidrome（启用服务器并行 search3），回调歌曲列表 */
    onSearchNavidrome: (String, (List<Song>) -> Unit) -> Unit = { _, done -> done(emptyList()) },
    modifier: Modifier = Modifier,
) {
    var netResults by remember { mutableStateOf<List<OnlineSearch.Result>>(emptyList()) }
    var netLoading by remember { mutableStateOf(false) }
    var netSearched by remember { mutableStateOf(false) }
    var netError by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var netJob by remember { mutableStateOf<Job?>(null) }
    var navResults by remember { mutableStateOf<List<Song>>(emptyList()) }

    LaunchedEffect(query) {
        val keyword = query.trim()
        netJob?.cancel()
        if (keyword.isBlank()) {
            netResults = emptyList(); navResults = emptyList(); netSearched = false; return@LaunchedEffect
        }
        scope.launch {
            kotlinx.coroutines.delay(400)
            if (query.trim() == keyword) {
                onSearchNavidrome(keyword) { songs ->
                    if (query.trim() == keyword) navResults = songs
                }
            }
        }
        netJob = scope.launch {
            kotlinx.coroutines.delay(400) // 防抖：别每个字都打四平台
            netLoading = true; netSearched = true; netError = ""
            netResults = runCatching { OnlineSearch.search(keyword) }
                .onFailure { netError = "网络搜索失败，请检查网络后重试" }
                .getOrDefault(emptyList())
            netLoading = false
        }
    }

    Column(modifier = modifier.fillMaxSize().hyperOsTopSafe().padding(top = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                "搜索",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            placeholder = { Text("搜索歌曲、歌手") },
            leadingIcon = { Icon(Icons.Rounded.MusicNote, contentDescription = null) },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Rounded.Close, contentDescription = "清除搜索")
                    }
                }
            } else null,
            singleLine = true,
            shape = RoundedCornerShape(Dimens.RadiusLarge),
        )

        if (query.isNotBlank()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "聚合搜索 · 哪个平台能播用哪个",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                if (query.isNotBlank() && navResults.isNotEmpty()) {
                item {
                    Text(
                        "Navidrome · ${navResults.size}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 8.dp),
                    )
                }
                itemsIndexed(navResults, key = { _, s -> "nav-${s.id}" }) { index, song ->
                    LocalSearchRow(song = song, onClick = { onPlayLocal(navResults, index) })
                }
            }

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
                        "聚合 · ${netResults.size} 首",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 8.dp),
                    )
                }
                if (!OnlineSearch.hasUsableScript()) {
                    item {
                        Text(
                            "在线播放需要 JS 音源：设置 → 媒体库 → JS 音源，导入你自己的 LX 脚本（MuMusic 不内置音源）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
                itemsIndexed(netResults, key = { _, r -> "net-${r.source}${r.songId}" }) { index, item ->
                    val onlineSong = com.mucar.player.data.online.OnlineTrackRef.fromResult(item).toSong()
                    NetSearchRow(
                        item = item,
                        isFavorite = onlineSong.id in favorites,
                        downloading = "${item.source}|${item.songId}" in downloadingKeys,
                        onClick = { onPlayOnlineResults(netResults, index) },
                        onDownload = { onDownload(item) },
                        onToggleFavorite = { onToggleFavorite(onlineSong) },
                    )
                }
            } else if (netSearched && netResults.isEmpty() && !netLoading && localFiltered.isEmpty()) {
                item {
                    Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text(netError.ifBlank { "没有找到结果" }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
private fun NetSearchRow(
    item: OnlineSearch.Result,
    isFavorite: Boolean = false,
    downloading: Boolean = false,
    onClick: () -> Unit,
    onDownload: () -> Unit = {},
    onToggleFavorite: () -> Unit = {},
) {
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
            val labels = item.platformLabels().map { it.removeSuffix("音乐") }
            Text(
                item.artist + " · " +
                    (if (labels.size > 1) "聚合 " + labels.joinToString("/") else labels.firstOrNull().orEmpty()) +
                    " · " + formatMs(item.durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (!item.coverUrl.isNullOrBlank()) {
            AlbumArt(
                song = com.mucar.player.data.online.OnlineTrackRef.fromResult(item).toSong(),
                modifier = Modifier.size(44.dp), corner = MToken.RadiusSM,
            )
        } else {
            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        }
        IconButton(onClick = onToggleFavorite) {
            Icon(
                if (isFavorite) Icons.Rounded.Favorite
                else Icons.Rounded.FavoriteBorder,
                contentDescription = "收藏",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
        IconButton(onClick = { onDownload() }, enabled = !downloading) {
            if (downloading) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Rounded.Download, contentDescription = "下载到本地", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
            }
        }
        Icon(Icons.Rounded.PlayArrow, contentDescription = "播放", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
    }
}

private fun formatMs(ms: Long): String {
    if (ms <= 0) return "--:--"
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
