package com.mucar.player.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mucar.player.data.Song
import com.mucar.player.data.online.OnlineSearch
import com.mucar.player.data.online.OnlineTrackRef
import com.mucar.player.data.online.PlaylistImportLink
import com.mucar.player.data.online.PluginCatalog
import com.mucar.player.data.online.PluginStore
import com.mucar.player.ui.hig.GlassStyle.glassCard
import com.mucar.player.ui.theme.MToken
import com.mucar.player.ui.theme.hyperOsTopSafe
import kotlinx.coroutines.launch

/**
 * 发现页：MusicFree 插件榜单 / 推荐歌单 / 链接导入。
 * 详情页（榜单/歌单/专辑/歌手）歌曲可整队播放、单曲收藏、保存为本地歌单。
 * 无声明对应能力的插件时给导入引导，不占位假装有内容。
 */
@Composable
fun DiscoverScreen(
    onBack: () -> Unit,
    initialTab: Int = 0,
    initialTabTick: Int = 0,
    initialEntry: PluginCatalog.Entry? = null,
    onConsumeInitial: () -> Unit = {},
    favorites: Set<Long> = emptySet(),
    onToggleFavorite: (Song) -> Unit = {},
    onPlayOnlineResults: (List<OnlineSearch.Result>, Int) -> Unit = { _, _ -> },
    onSavePlaylist: (String, List<OnlineSearch.Result>) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
) {
    var tab by remember { mutableIntStateOf(0) } // 0 榜单 1 推荐歌单 2 导入
    var detailEntry by remember { mutableStateOf<PluginCatalog.Entry?>(null) }

    // 首页「导入收藏歌单」直达链接导入 tab（tick 变化才跳，不抢用户手动切 tab）
    LaunchedEffect(initialTabTick) {
        if (initialTabTick > 0) {
            tab = initialTab.coerceIn(0, 2)
            detailEntry = null
        }
    }
    LaunchedEffect(initialEntry) {
        if (initialEntry != null) {
            detailEntry = initialEntry
            onConsumeInitial()
        }
    }
    BackHandler(enabled = detailEntry != null) { detailEntry = null }

    Column(modifier = modifier.fillMaxSize().hyperOsTopSafe().padding(top = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = {
                if (detailEntry != null) detailEntry = null else onBack()
            }) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                detailEntry?.title ?: "发现",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        val entry = detailEntry
        if (entry != null) {
            CatalogDetail(
                entry = entry,
                favorites = favorites,
                onToggleFavorite = onToggleFavorite,
                onPlayOnlineResults = onPlayOnlineResults,
                onSavePlaylist = onSavePlaylist,
                onOpenEntry = { detailEntry = it },
                modifier = Modifier.weight(1f),
            )
            return@Column
        }

        Row(
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            listOf("榜单", "推荐歌单", "链接导入").forEachIndexed { i, label ->
                DiscoverChip(label = label, selected = tab == i) { tab = i }
                Spacer(Modifier.width(8.dp))
            }
        }
        when (tab) {
            0 -> TopListsTab(onOpenEntry = { detailEntry = it }, Modifier.weight(1f))
            1 -> RecommendTab(onOpenEntry = { detailEntry = it }, Modifier.weight(1f))
            else -> ImportTab(
                favorites = favorites,
                onToggleFavorite = onToggleFavorite,
                onPlayOnlineResults = onPlayOnlineResults,
                onSavePlaylist = onSavePlaylist,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun DiscoverChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer
        else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun PluginPicker(
    plugins: List<PluginStore.Meta>,
    selectedId: String?,
    onSelect: (PluginStore.Meta) -> Unit,
) {
    if (plugins.size <= 1) return
    Row(
        modifier = Modifier.fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        plugins.forEach { meta ->
            DiscoverChip(meta.name, selected = meta.id == selectedId) { onSelect(meta) }
            Spacer(Modifier.width(8.dp))
        }
    }
}

@Composable
private fun EmptyHint(text: String) {
    Box(
        modifier = Modifier.fillMaxWidth().padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LoadingBox() {
    Box(
        modifier = Modifier.fillMaxWidth().padding(32.dp),
        contentAlignment = Alignment.Center,
    ) { CircularProgressIndicator() }
}

private fun entryCoverSong(entry: PluginCatalog.Entry): Song =
    OnlineTrackRef(
        source = "mf:" + entry.pluginId,
        sourceLabel = entry.pluginName,
        songId = entry.id.ifBlank { entry.title },
        songmid = "",
        title = entry.title,
        artist = entry.subtitle,
        album = "",
        durationMs = 0L,
        coverUrl = entry.coverUrl,
        mfScriptId = entry.pluginId,
        mfItemJson = entry.itemJson,
    ).toSong()

@Composable
internal fun CatalogEntryRow(
    entry: PluginCatalog.Entry,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(MToken.RadiusLG))
            .glassCard(shape = RoundedCornerShape(MToken.RadiusLG))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!entry.coverUrl.isNullOrBlank()) {
            AlbumArt(
                song = remember(entry.pluginId, entry.id, entry.title) {
                    entryCoverSong(entry)
                },
                modifier = Modifier.size(48.dp),
                corner = MToken.RadiusSM,
            )
        } else {
            Icon(
                Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(28.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                entry.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = listOf(entry.subtitle, entry.pluginName)
                .filter { it.isNotBlank() }.distinct().joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(
                    sub,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TopListsTab(
    onOpenEntry: (PluginCatalog.Entry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val plugins = remember { PluginCatalog.pluginsWith("getTopLists") }
    var selected by remember { mutableStateOf(plugins.firstOrNull()) }
    var groups by remember { mutableStateOf<List<PluginCatalog.Group>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(selected?.id) {
        val meta = selected ?: return@LaunchedEffect
        loading = true
        groups = runCatching { PluginCatalog.topLists(meta) }.getOrDefault(emptyList())
        loading = false
    }
    Column(modifier = modifier.fillMaxSize()) {
        PluginPicker(plugins, selected?.id) { selected = it }
        when {
            plugins.isEmpty() -> EmptyHint(
                "还没有声明榜单能力的 MusicFree 插件。\n" +
                    "到 设置 → 媒体库 → 插件 导入插件后，这里会展示插件榜单。",
            )
            loading -> LoadingBox()
            groups.isEmpty() -> EmptyHint("该插件没有返回榜单")
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                groups.forEach { group ->
                    item(key = "g-${group.title}") {
                        Text(
                            group.title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(
                                start = 16.dp, top = 14.dp, bottom = 6.dp,
                            ),
                        )
                    }
                    items(group.entries, key = { "tl-${it.pluginId}-${it.id}-${it.title}" }) {
                        CatalogEntryRow(it) { onOpenEntry(it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecommendTab(
    onOpenEntry: (PluginCatalog.Entry) -> Unit,
    modifier: Modifier = Modifier,
) {
    val plugins = remember {
        PluginCatalog.pluginsWith("getRecommendPlaylistsByTag")
    }
    var selected by remember { mutableStateOf(plugins.firstOrNull()) }
    var tagGroups by remember {
        mutableStateOf<List<PluginCatalog.TagGroup>>(emptyList())
    }
    var tag by remember { mutableStateOf<PluginCatalog.Tag?>(null) }
    var entries by remember { mutableStateOf<List<PluginCatalog.Entry>>(emptyList()) }
    var page by remember { mutableIntStateOf(1) }
    var isEnd by remember { mutableStateOf(true) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(selected?.id) {
        val meta = selected ?: return@LaunchedEffect
        loading = true
        tagGroups = runCatching { PluginCatalog.recommendTags(meta) }
            .getOrDefault(emptyList())
        tag = tagGroups.firstOrNull()?.tags?.firstOrNull()
        loading = false
    }
    LaunchedEffect(selected?.id, tag?.id, tag?.title) {
        val meta = selected ?: return@LaunchedEffect
        val t = tag ?: return@LaunchedEffect
        loading = true
        page = 1
        val (list, end) = runCatching {
            PluginCatalog.recommendPlaylists(meta, t, 1)
        }.getOrDefault(emptyList<PluginCatalog.Entry>() to true)
        entries = list
        isEnd = end
        loading = false
    }

    Column(modifier = modifier.fillMaxSize()) {
        PluginPicker(plugins, selected?.id) { selected = it }
        when {
            plugins.isEmpty() -> EmptyHint(
                "还没有声明推荐歌单能力的 MusicFree 插件。\n" +
                    "到 设置 → 媒体库 → 插件 导入插件后，这里会展示推荐歌单。",
            )
            loading && entries.isEmpty() -> LoadingBox()
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                tagGroups.forEach { group ->
                    item(key = "tg-${group.title}") {
                        Column {
                            Text(
                                group.title,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(
                                    start = 16.dp, top = 12.dp, bottom = 6.dp,
                                ),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 16.dp),
                            ) {
                                group.tags.forEach { t ->
                                    DiscoverChip(
                                        t.title,
                                        selected = tag?.id == t.id &&
                                            tag?.title == t.title,
                                    ) { tag = t }
                                    Spacer(Modifier.width(8.dp))
                                }
                            }
                        }
                    }
                }
                if (!loading && entries.isEmpty()) {
                    item { EmptyHint("该分类没有返回歌单") }
                }
                items(entries, key = { "rec-${it.pluginId}-${it.id}-${it.title}" }) {
                    CatalogEntryRow(it) { onOpenEntry(it) }
                }
                if (!isEnd && entries.isNotEmpty()) {
                    item {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            OutlinedButton(
                                enabled = !loading,
                                onClick = {
                                    val meta = selected ?: return@OutlinedButton
                                    val t = tag ?: return@OutlinedButton
                                    scope.launch {
                                        loading = true
                                        val next = page + 1
                                        val (list, end) = runCatching {
                                            PluginCatalog.recommendPlaylists(
                                                meta, t, next,
                                            )
                                        }.getOrDefault(
                                            emptyList<PluginCatalog.Entry>() to true,
                                        )
                                        entries = entries + list
                                        page = next
                                        isEnd = end
                                        loading = false
                                    }
                                },
                            ) { Text(if (loading) "加载中…" else "加载更多") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogSongRow(
    result: OnlineSearch.Result,
    index: Int,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(MToken.RadiusLG))
            .glassCard(shape = RoundedCornerShape(MToken.RadiusLG))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${index + 1}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(28.dp),
        )
        if (!result.coverUrl.isNullOrBlank()) {
            AlbumArt(
                song = remember(result.source, result.songId) {
                    OnlineTrackRef.fromResult(result).toSong()
                },
                modifier = Modifier.size(44.dp),
                corner = MToken.RadiusSM,
            )
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                result.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOf(result.artist, result.album)
                    .filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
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
        Icon(
            Icons.Rounded.PlayArrow,
            contentDescription = "播放",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(28.dp),
        )
    }
}

@Composable
private fun SavePlaylistButton(
    defaultName: String,
    songs: List<OnlineSearch.Result>,
    onSavePlaylist: (String, List<OnlineSearch.Result>) -> Unit,
) {
    val ctx = LocalContext.current
    var showDialog by remember { mutableStateOf(false) }
    var name by remember(defaultName) { mutableStateOf(defaultName) }
    OutlinedButton(
        enabled = songs.isNotEmpty(),
        onClick = { showDialog = true },
    ) {
        Icon(Icons.Rounded.PlaylistAdd, contentDescription = null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("保存为歌单")
    }
    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text("保存为本地歌单") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("歌单名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = name.isNotBlank(),
                    onClick = {
                        onSavePlaylist(name.trim(), songs)
                        showDialog = false
                        Toast.makeText(
                            ctx, "已保存 ${songs.size} 首到歌单「${name.trim()}」",
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun CatalogDetail(
    entry: PluginCatalog.Entry,
    favorites: Set<Long>,
    onToggleFavorite: (Song) -> Unit,
    onPlayOnlineResults: (List<OnlineSearch.Result>, Int) -> Unit,
    onSavePlaylist: (String, List<OnlineSearch.Result>) -> Unit,
    onOpenEntry: (PluginCatalog.Entry) -> Unit,
    modifier: Modifier = Modifier,
) {
    var detail by remember(entry.pluginId, entry.id, entry.title) {
        mutableStateOf<PluginCatalog.Detail?>(null)
    }
    var page by remember(entry.pluginId, entry.id, entry.title) {
        mutableIntStateOf(1)
    }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(entry.pluginId, entry.id, entry.title) {
        val meta = PluginCatalog.pluginById(entry.pluginId)
        if (meta == null) {
            detail = PluginCatalog.Detail()
            return@LaunchedEffect
        }
        loading = true
        detail = runCatching { PluginCatalog.detail(meta, entry, 1) }
            .getOrDefault(PluginCatalog.Detail())
        loading = false
    }

    val d = detail
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                val subtitle = d?.subtitle?.ifBlank { entry.subtitle }
                    ?: entry.subtitle
                if (subtitle.isNotBlank()) {
                    Text(
                        subtitle + " · " + entry.pluginName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val desc = d?.description?.ifBlank { entry.description }
                    ?: entry.description
                if (desc.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (d != null && d.songs.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Row {
                        Button(onClick = { onPlayOnlineResults(d.songs, 0) }) {
                            Icon(
                                Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("播放全部（${d.songs.size}）")
                        }
                        Spacer(Modifier.width(8.dp))
                        SavePlaylistButton(entry.title, d.songs, onSavePlaylist)
                    }
                }
            }
        }
        if (loading && d == null) {
            item { LoadingBox() }
        } else if (d != null && d.songs.isEmpty() && d.entries.isEmpty()) {
            item { EmptyHint("插件没有返回内容（可能需要登录或该条目已失效）") }
        }
        if (d != null) {
            items(d.entries, key = { "sub-${it.pluginId}-${it.id}-${it.title}" }) {
                CatalogEntryRow(it) { onOpenEntry(it) }
            }
            itemsIndexed(
                d.songs,
                key = { i, r -> "song-$i-${r.source}-${r.songId}" },
            ) { index, result ->
                val song = remember(result.source, result.songId) {
                    OnlineTrackRef.fromResult(result).toSong()
                }
                CatalogSongRow(
                    result = result,
                    index = index,
                    isFavorite = song.id in favorites,
                    onClick = { onPlayOnlineResults(d.songs, index) },
                    onToggleFavorite = { onToggleFavorite(song) },
                )
            }
            if (!d.isEnd && (d.songs.isNotEmpty() || d.entries.isNotEmpty())) {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        OutlinedButton(
                            enabled = !loading,
                            onClick = {
                                val meta = PluginCatalog.pluginById(entry.pluginId)
                                    ?: return@OutlinedButton
                                scope.launch {
                                    loading = true
                                    val next = page + 1
                                    val more = runCatching {
                                        PluginCatalog.detail(meta, entry, next)
                                    }.getOrDefault(PluginCatalog.Detail())
                                    detail = d.copy(
                                        songs = d.songs + more.songs,
                                        entries = d.entries + more.entries,
                                        isEnd = more.isEnd,
                                    )
                                    page = next
                                    loading = false
                                }
                            },
                        ) { Text(if (loading) "加载中…" else "加载更多") }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportTab(
    favorites: Set<Long>,
    onToggleFavorite: (Song) -> Unit,
    onPlayOnlineResults: (List<OnlineSearch.Result>, Int) -> Unit,
    onSavePlaylist: (String, List<OnlineSearch.Result>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var songs by remember { mutableStateOf<List<OnlineSearch.Result>>(emptyList()) }
    var note by remember { mutableStateOf("") }
    var importedPlatform by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val canMusic = remember { PluginCatalog.pluginsWith("importMusicItem").isNotEmpty() }
    val canPlaylist = remember { PluginCatalog.pluginsWith("importPlaylist").isNotEmpty() }
    val recognized = remember(text) { PlaylistImportLink.recognize(text) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 16.dp),
    ) {
        item {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(
                    "导入收藏歌单",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "在 QQ音乐 / 网易云 / 酷狗 / 酷我 / 哔哩哔哩 / 汽水等平台" +
                        "打开收藏歌单，点分享复制链接，把整段分享文本粘贴到这里。" +
                        "自动识别平台，由对应 MusicFree 插件解析，保存为本地歌单。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("粘贴分享链接或整段分享文本…") },
                    minLines = 3,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (text.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (recognized != null) {
                            "已识别：${recognized.platformLabel} · ${recognized.url}"
                        } else {
                            "还没有识别到链接，请确认粘贴的是分享链接/分享文本"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (recognized != null) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row {
                    Button(
                        enabled = !busy && recognized != null && canPlaylist,
                        onClick = {
                            busy = true; note = ""
                            scope.launch {
                                val list = runCatching {
                                    PluginCatalog.importPlaylist(text)
                                }.getOrDefault(emptyList())
                                songs = list
                                importedPlatform = recognized?.platformLabel ?: ""
                                note = if (list.isEmpty()) {
                                    "没有插件能解析这个歌单链接。确认歌单是公开/可分享的，" +
                                        "且已导入对应平台的 MusicFree 插件后重试。"
                                } else {
                                    "已解析 ${list.size} 首，点「保存为歌单」导入为本地歌单。"
                                }
                                busy = false
                            }
                        },
                    ) { Text("导入收藏歌单") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            clipboard.getText()?.text?.takeIf { it.isNotBlank() }
                                ?.let { text = it }
                        },
                    ) { Text("粘贴") }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    enabled = !busy && recognized != null && canMusic,
                    onClick = {
                        busy = true; note = ""
                        scope.launch {
                            val r = runCatching {
                                PluginCatalog.importMusic(text)
                            }.getOrNull()
                            songs = listOfNotNull(r)
                            importedPlatform = recognized?.platformLabel ?: ""
                            note = if (r == null) {
                                "没有插件能解析这个链接（单曲）"
                            } else ""
                            busy = false
                        }
                    },
                ) { Text("导入单曲") }
                if (!canMusic && !canPlaylist) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "还没有声明链接导入能力的 MusicFree 插件。" +
                            "到 设置 → 媒体库 → 插件 导入插件后再来。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (!canPlaylist) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "当前插件没有声明 importPlaylist 歌单导入能力，" +
                            "请导入支持歌单导入的 MusicFree 插件。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (busy) {
                    Spacer(Modifier.height(12.dp))
                    CircularProgressIndicator(modifier = Modifier.size(22.dp))
                }
                if (note.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        note,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (songs.isEmpty()) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                if (songs.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Row {
                        Button(onClick = { onPlayOnlineResults(songs, 0) }) {
                            Icon(
                                Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("播放全部（${songs.size}）")
                        }
                        Spacer(Modifier.width(8.dp))
                        SavePlaylistButton(
                            if (importedPlatform.isNotBlank() &&
                                importedPlatform != "未知平台"
                            ) {
                                "${importedPlatform}收藏歌单"
                            } else {
                                "导入歌单"
                            },
                            songs,
                            onSavePlaylist,
                        )
                    }
                }
            }
        }
        itemsIndexed(songs, key = { i, r -> "imp-$i-${r.source}-${r.songId}" }) { index, result ->
            val song = remember(result.source, result.songId) {
                OnlineTrackRef.fromResult(result).toSong()
            }
            CatalogSongRow(
                result = result,
                index = index,
                isFavorite = song.id in favorites,
                onClick = { onPlayOnlineResults(songs, index) },
                onToggleFavorite = { onToggleFavorite(song) },
            )
        }
    }
}

/**
 * 首页「发现」固定块：入口 + 首个榜单插件的榜单横向预览。
 * 无插件时只显示入口与导入引导文案。
 */
@Composable
fun DiscoverHomeCard(
    onOpenDiscover: (PluginCatalog.Entry?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var preview by remember { mutableStateOf<List<PluginCatalog.Entry>>(emptyList()) }
    var hasPlugin by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val plugins = PluginCatalog.pluginsWith("getTopLists")
        hasPlugin = plugins.isNotEmpty()
        val meta = plugins.firstOrNull() ?: return@LaunchedEffect
        preview = runCatching { PluginCatalog.topLists(meta) }
            .getOrDefault(emptyList())
            .flatMap { it.entries }
            .take(10)
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(MToken.RadiusLG))
                .glassCard(shape = RoundedCornerShape(MToken.RadiusLG))
                .clickable { onOpenDiscover(null) }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Rounded.Explore,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(26.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "发现 · 插件榜单推荐",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    // 必须显式给色：根 Surface 透明、默认内容色是黑，
                    // 纯黑底上不给色就是黑字深底看不见（1.4.29 修）
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    if (hasPlugin) "榜单 / 推荐歌单 / 链接导入"
                    else "导入 MusicFree 插件后，这里展示榜单与推荐歌单",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (preview.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            LazyRow(
                contentPadding = PaddingValues(horizontal = 2.dp),
            ) {
                items(preview, key = { "home-${it.pluginId}-${it.id}-${it.title}" }) { entry ->
                    Column(
                        modifier = Modifier.width(104.dp)
                            .clickable { onOpenDiscover(entry) }
                            .padding(end = 10.dp),
                    ) {
                        if (!entry.coverUrl.isNullOrBlank()) {
                            AlbumArt(
                                song = remember(entry.pluginId, entry.id, entry.title) {
                                    entryCoverSong(entry)
                                },
                                modifier = Modifier.size(94.dp),
                                corner = MToken.RadiusSM,
                            )
                        } else {
                            Box(
                                modifier = Modifier.size(94.dp)
                                    .clip(RoundedCornerShape(MToken.RadiusSM))
                                    .glassCard(
                                        shape = RoundedCornerShape(MToken.RadiusSM),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Rounded.MusicNote,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            entry.title,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
