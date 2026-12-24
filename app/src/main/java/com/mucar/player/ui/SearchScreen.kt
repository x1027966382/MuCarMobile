package com.mucar.player.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mucar.player.data.Song
import com.mucar.player.data.online.OnlineSearch
import com.mucar.player.data.online.PluginCatalog
import com.mucar.player.ui.hig.GlassStyle.glassCard
import com.mucar.player.ui.theme.Dimens
import com.mucar.player.ui.theme.MToken
import com.mucar.player.ui.theme.hyperOsTopSafe
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 手机端搜索页（v1 · 设计 Token 版）。
 * 顶部搜索框 + MusicFree 插件聚合搜索（歌曲/专辑/歌手/歌单）+ 本地库过滤。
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
    /** 专辑/歌手/歌单结果点击进发现页详情 */
    onOpenCatalogEntry: (PluginCatalog.Entry) -> Unit = {},
    /** 搜索历史（新词在前）；回车搜索或点开结果时记录，避免输入中间态污染 */
    searchHistory: List<String> = emptyList(),
    onRecordSearch: (String) -> Unit = {},
    onRemoveSearchHistory: (String) -> Unit = {},
    onClearSearchHistory: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var netResults by remember { mutableStateOf<List<OnlineSearch.Result>>(emptyList()) }
    var netLoading by remember { mutableStateOf(false) }
    var netSearched by remember { mutableStateOf(false) }
    var netError by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    var netJob by remember { mutableStateOf<Job?>(null) }
    var navResults by remember { mutableStateOf<List<Song>>(emptyList()) }
    // 搜索类型：music 歌曲 / album 专辑 / artist 歌手 / sheet 歌单（插件 search type）
    var searchType by remember { mutableStateOf("music") }
    var catalogResults by remember {
        mutableStateOf<List<PluginCatalog.Entry>>(emptyList())
    }
    var catalogLoading by remember { mutableStateOf(false) }

    LaunchedEffect(query, searchType) {
        val keyword = query.trim()
        netJob?.cancel()
        if (keyword.isBlank()) {
            netResults = emptyList(); navResults = emptyList()
            catalogResults = emptyList(); netSearched = false; return@LaunchedEffect
        }
        if (searchType != "music") {
            netJob = scope.launch {
                kotlinx.coroutines.delay(400)
                catalogLoading = true
                catalogResults = runCatching {
                    PluginCatalog.searchEntries(keyword, searchType)
                }.getOrDefault(emptyList())
                catalogLoading = false
            }
            return@LaunchedEffect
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
            kotlinx.coroutines.delay(400) // 防抖：别每个字都打插件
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
            placeholder = { Text("搜索歌曲、专辑、歌手、歌单（本地支持拼音）") },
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
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = { if (query.isNotBlank()) onRecordSearch(query) },
            ),
        )

        Row(
            modifier = Modifier.fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            listOf(
                "music" to "歌曲", "album" to "专辑",
                "artist" to "歌手", "sheet" to "歌单",
            ).forEach { (type, label) ->
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (searchType == type) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.clickable { searchType = type },
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (searchType == type) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
            }
        }

        if (query.isNotBlank() && searchType == "music") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "插件聚合搜索 · 哪个插件能播用哪个",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
                if (searchType == "music" && netLoading) {
                    Spacer(Modifier.width(8.dp))
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                }
            }
        }

        val localFiltered = remember(query, localSongs) {
            if (query.isBlank()) emptyList() else localSongs.filter { s ->
                com.mucar.player.data.PinyinSearch.matchesSong(s, query)
            }
        }

        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (query.isBlank()) {
                if (searchHistory.isEmpty()) {
                    item {
                        Text(
                            "暂无搜索历史。输入关键词后按回车搜索，或点开一条结果，就会记在这里。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                        )
                    }
                } else {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.History,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "搜索历史",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            androidx.compose.material3.TextButton(
                                onClick = onClearSearchHistory,
                            ) { Text("清空") }
                        }
                    }
                    itemsIndexed(
                        searchHistory,
                        key = { _, term -> "hist-$term" },
                    ) { _, term ->
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable {
                                    onRecordSearch(term)
                                    onQueryChange(term)
                                }
                                .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                term,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { onRemoveSearchHistory(term) }) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "删除这条搜索历史",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
            if (searchType != "music" && query.isNotBlank()) {
                if (catalogLoading) {
                    item {
                        Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                } else if (catalogResults.isEmpty()) {
                    item {
                        Box(modifier = Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                            Text(
                                "没有找到结果（需插件声明 search 并支持该类型）",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    itemsIndexed(
                        catalogResults,
                        key = { _, e -> "cat-${e.pluginId}-${e.id}-${e.title}" },
                    ) { _, entry ->
                        CatalogEntryRow(entry) { onRecordSearch(query); onOpenCatalogEntry(entry) }
                    }
                }
            }
            if (searchType == "music" && query.isNotBlank() && navResults.isNotEmpty()) {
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
                    LocalSearchRow(song = song, onClick = { onRecordSearch(query); onPlayLocal(navResults, index) })
                }
            }

            if (searchType == "music" && query.isNotBlank() && localFiltered.isNotEmpty()) {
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
                    LocalSearchRow(song = song, onClick = { onRecordSearch(query); onPlayLocal(localFiltered, index) })
                }
            }

            if (netLoading) {
                item {
                    Box(modifier = Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            } else if (searchType == "music" && netSearched && netResults.isNotEmpty()) {
                item {
                    Text(
                        "聚合 · ${netResults.size} 首",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 8.dp),
                    )
                }
                if (!OnlineSearch.hasUsablePlugin()) {
                    item {
                        Text(
                            "在线播放需要 MusicFree 插件：设置 → 媒体库 → MusicFree 插件，导入你自己的 MusicFree 插件（MuMusic 不内置插件）",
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
                        onClick = { onRecordSearch(query); onPlayOnlineResults(netResults, index) },
                        onDownload = { onDownload(item) },
                        onToggleFavorite = { onToggleFavorite(onlineSong) },
                    )
                }
            } else if (searchType == "music" && netSearched && netResults.isEmpty() && !netLoading && localFiltered.isEmpty()) {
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
