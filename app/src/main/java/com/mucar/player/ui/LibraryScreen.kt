package com.mucar.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import com.mucar.player.ui.theme.hyperOsTopSafe
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mucar.player.data.AlbumGroup
import com.mucar.player.data.ArtistGroup
import com.mucar.player.data.Playlist
import com.mucar.player.data.Prefs
import com.mucar.player.data.Song
import com.mucar.player.data.online.OnlineSearch
import com.mucar.player.data.online.OnlineSearch.Result
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.mucar.player.ui.theme.Dimens
import java.io.File

private const val PL_RECENT = "播放历史"
private const val PL_TOP = "最常播放"

@Composable
fun LibraryScreen(
    songs: List<Song>,
    favorites: Set<Long>,
    favOnly: Boolean,
    sortMode: Int,
    loading: Boolean,
    hasPermission: Boolean,
    query: String,
    playlists: List<Playlist>,
    playlistImportStatus: String?,
    onImportPlaylist: () -> Unit,
    playCounts: Map<Long, Int>,
    recentIds: List<Long>,
    playHistory: List<com.mucar.player.data.PlayHistoryEntry> = emptyList(),
    onRemovePlayHistory: (Long) -> Unit = {},
    onClearPlayHistory: () -> Unit = {},
    playlistSortMode: Int = com.mucar.player.data.PlaylistSort.ADDED_ORDER,
    onPlaylistSortChange: (Int) -> Unit = {},
    isPlaying: Boolean,
    onQueryChange: (String) -> Unit,
    onRequestPermission: () -> Unit,
    currentSongId: Long?,
    onPlay: (List<Song>, Int) -> Unit,
    onShuffleAll: () -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onDeletePlaylist: (String) -> Unit,
    onSongDetail: (Song) -> Unit,
    onOpenEffects: () -> Unit,
    onOpenSettings: () -> Unit,
    onToggleFavOnly: () -> Unit,
    onToggleFavorite: (Song) -> Unit,
    onSortChange: (Int) -> Unit,
    onPlayOnlineResults: (List<Result>, Int) -> Unit = { _, _ -> },
    onDownloadOnline: (Result) -> Unit = {},
    onlineSongs: List<Song> = emptyList(),
    /** 首页分类跳转请求：(目标 tab, 递增计数)；计数变化时切到目标 tab 并退出歌单详情 */
    tabRequest: Pair<Int, Int> = 0 to 0,
    /** 首页专辑/艺人跳转：(目标, 递增计数)，计数变化时套用筛选进歌曲列表/艺人页 */
    albumRequest: Pair<Long, Int> = 0L to 0,
    artistRequest: Pair<String, Int> = "" to 0,
    modifier: Modifier = Modifier,
) {
    var tab by remember { mutableStateOf(0) }
    var albumFilter by remember { mutableStateOf<Long?>(null) }
    var artistFilter by remember { mutableStateOf<String?>(null) }
    var folderFilter by remember { mutableStateOf<String?>(null) }
    var folderBrowsePath by remember { mutableStateOf<String?>(null) }
    var openPlaylist by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(tabRequest.second) {
        if (tabRequest.second > 0) {
            tab = tabRequest.first
            openPlaylist = null
        }
    }
    LaunchedEffect(albumRequest.second) {
        if (albumRequest.second > 0) {
            tab = 0
            openPlaylist = null
            albumFilter = albumRequest.first
            artistFilter = null
            folderFilter = null
        }
    }
    LaunchedEffect(artistRequest.second) {
        if (artistRequest.second > 0) {
            tab = 0
            openPlaylist = null
            artistFilter = artistRequest.first
            albumFilter = null
            folderFilter = null
        }
    }
    // 系统返回先退曲库内层级（歌单详情/文件夹/筛选），不直接退出 App
    BackHandler(
        enabled = openPlaylist != null || folderBrowsePath != null ||
            albumFilter != null || artistFilter != null || folderFilter != null,
    ) {
        when {
            openPlaylist != null -> openPlaylist = null
            folderBrowsePath != null -> {
                val root = com.mucar.player.data.FolderBrowse
                    .rootDir(songs.filter { it.path.startsWith("/") }.map { it.path })
                folderBrowsePath = if (folderBrowsePath == root) null
                else com.mucar.player.data.FolderBrowse.parentOf(folderBrowsePath!!)
                    .takeIf { it == root || it.startsWith("$root/") }
            }
            else -> {
                albumFilter = null
                artistFilter = null
                folderFilter = null
            }
        }
    }
    var sortMenuOpen by remember { mutableStateOf(false) }
    var showNewPlaylistDialog by remember { mutableStateOf(false) }
    var deleteCandidate by remember { mutableStateOf<String?>(null) }
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var playlistSortMenuOpen by remember { mutableStateOf(false) }
    // 3.4.19：网络搜索合并到曲库搜索
    var netResults by remember { mutableStateOf<List<OnlineSearch.Result>>(emptyList()) }
    var netLoading by remember { mutableStateOf(false) }
    var netSearched by remember { mutableStateOf(false) }
    var netError by remember { mutableStateOf("") }
    var playingKey by remember { mutableStateOf<String?>(null) } // 正在解析播放的行
    val scope = rememberCoroutineScope()
    var netSearchJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    val songsById = remember(songs, onlineSongs) {
        (songs + onlineSongs).distinctBy { it.id }.associateBy { it.id }
    }

    val filtered = remember(songs, onlineSongs, query, albumFilter, artistFilter, folderFilter, favOnly, favorites) {
        val base = if (favOnly) {
            (songs + onlineSongs.filter { it.id in favorites }).distinctBy { it.id }
        } else songs
        base.filter { song ->
            (!favOnly || song.id in favorites) &&
                (albumFilter == null || song.albumId == albumFilter) &&
                (artistFilter == null || song.artist == artistFilter) &&
                (folderFilter == null || File(song.path).parent == folderFilter) &&
                (
                    query.isBlank() ||
                        com.mucar.player.data.PinyinSearch.matchesSong(song, query)
                    )
        }
    }

    // 3.4.19：搜索框有内容时，并发搜索网络歌曲
    LaunchedEffect(query) {
        val keyword = query.trim()
        netSearchJob?.cancel()
        if (keyword.isBlank()) {
            netResults = emptyList()
            netSearched = false
            return@LaunchedEffect
        }
        netSearchJob = scope.launch {
            delay(400) // 防抖
            netLoading = true
            netSearched = true
            netError = ""
            netResults = runCatching { OnlineSearch.search(keyword) }
                .onFailure { netError = "网络搜索失败，请检查网络后重试" }
                .getOrDefault(emptyList())
            netLoading = false
        }
    }

    val albums = remember(filtered) {
        filtered.groupBy { it.albumId }
            .map { (albumId, list) ->
                AlbumGroup(albumId, list.first().album, list.first().artist, list)
            }
            .sortedBy { it.name }
    }

    val artists = remember(filtered) {
        filtered.groupBy { it.artist }
            .map { (name, list) -> ArtistGroup(name, list, list.map { it.albumId }.distinct().size) }
            .sortedBy { it.name }
    }

    val folders = remember(filtered) {
        filtered.groupBy { File(it.path).parent ?: "未知目录" }
            .map { (dir, list) -> Triple(dir, list, dir.substringAfterLast('/')) }
            .sortedBy { it.first }
    }

    val playlistSongs = remember(
        openPlaylist, songsById, songs, onlineSongs, recentIds, playCounts, playlists,
        playHistory, playlistSortMode,
    ) {
        when (openPlaylist) {
            PL_RECENT -> playHistory.mapNotNull { songsById[it.songId] }
            PL_TOP -> (songs + onlineSongs).distinctBy { it.id }
                .filter { (playCounts[it.id] ?: 0) > 0 }
                .sortedByDescending { playCounts[it.id] ?: 0 }
            null -> null
            else -> playlists.find { it.name == openPlaylist }
                ?.let { p ->
                    com.mucar.player.data.PlaylistSort.sort(
                        p.songIds.mapNotNull { songsById[it] }, playlistSortMode,
                    )
                }
        }
    }

    Column(modifier = modifier.fillMaxSize().hyperOsTopSafe()) {
        // ---------- 顶栏 ----------
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 4.dp, top = 16.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (favOnly) "我喜欢的音乐" else "我的音乐",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = when {
                        openPlaylist != null -> "$openPlaylist · ${playlistSongs?.size ?: 0} 首"
                        else -> "${filtered.size} 首本地歌曲"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            IconButton(onClick = onShuffleAll) {
                Icon(
                    imageVector = Icons.Rounded.Shuffle,
                    contentDescription = "随机播放全部",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }

            IconButton(onClick = onToggleFavOnly) {
                Icon(
                    imageVector = if (favOnly) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "只看收藏",
                    tint = if (favOnly) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Box {
                IconButton(onClick = { sortMenuOpen = true }) {
                    Icon(
                        imageVector = Icons.Rounded.Sort,
                        contentDescription = "排序",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                    val options = listOf(
                        "按标题" to Prefs.SORT_TITLE,
                        "按艺术家" to Prefs.SORT_ARTIST,
                        "按时长" to Prefs.SORT_DURATION,
                        "最近添加" to Prefs.SORT_RECENT,
                    )
                    options.forEach { (label, mode) ->
                        DropdownMenuItem(
                            text = {
                                Text(
                        text = if (sortMode == mode) "· $label" else label,
                                    color = if (sortMode == mode) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface,
                                )
                            },
                            onClick = {
                                onSortChange(mode)
                                sortMenuOpen = false
                            },
                        )
                    }
                }
            }

            IconButton(onClick = onOpenEffects) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = "音效",
                    tint = MaterialTheme.colorScheme.primary,
                )
            }

            IconButton(onClick = onOpenSettings) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = "设置",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            placeholder = { Text("搜索歌曲、歌手、专辑（支持拼音）") },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(50.dp), // iOS 26 胶囊搜索框
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                focusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
                unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent,
            ),
        )

        playlistImportStatus?.let { status ->
            Text(
                text = status,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 2.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // 无胶囊 chips，分类入口在列表顶部单色行（见内容区）
        if (tab != 0 && openPlaylist == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { tab = 0 }) {
                    Text(
                        text = "< 资料库",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                Text(
                    text = when (tab) {
                        1 -> "专辑"
                        2 -> "艺人"
                        3 -> "文件夹"
                        else -> "歌单"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }

        // ---------- iOS 27 艺人页头：封面融入页面，颜色定氛围，随机播放在名字下方 ----------
        if (artistFilter != null && albumFilter == null && folderFilter == null) {
            val artistSongs = filtered
            Box(modifier = Modifier.fillMaxWidth().height(190.dp)) {
                AlbumArt(
                    song = artistSongs.firstOrNull(),
                    modifier = Modifier.fillMaxSize().blur(48.dp),
                    corner = 0.dp,
                )
                Box(
                    modifier = Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            listOf(
                                MaterialTheme.colorScheme.background.copy(alpha = 0.25f),
                                MaterialTheme.colorScheme.background,
                            )
                        )
                    )
                )
                Column(
                    modifier = Modifier.align(Alignment.BottomStart)
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = artistFilter!!,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${artistSongs.size} 首歌曲",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.clickable {
                                if (artistSongs.isNotEmpty()) {
                                    onPlay(artistSongs.shuffled(), 0)
                                }
                            },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    Icons.Rounded.Shuffle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(17.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    "随机播放",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            }
                        }
                        PillChip(text = "清除筛选", selected = false) { artistFilter = null }
                    }
                }
            }
        } else if (albumFilter != null || artistFilter != null || folderFilter != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val label = when {
                    folderFilter != null -> "文件夹：${folderFilter!!.substringAfterLast('/')}"
                    artistFilter != null -> "歌手：$artistFilter"
                    else -> "专辑筛选"
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                PillChip(text = "清除筛选", selected = false) {
                    albumFilter = null
                    artistFilter = null
                    folderFilter = null
                }
            }
        } else if (openPlaylist != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                    PillChip(text = "< $openPlaylist", selected = true) { openPlaylist = null }
                TextButton(onClick = {
                    playlistSongs?.let { if (it.isNotEmpty()) onPlay(it, 0) }
                }) {
                    Text("播放全部")
                }
                if (openPlaylist != PL_RECENT && openPlaylist != PL_TOP) {
                    Box {
                        TextButton(onClick = { playlistSortMenuOpen = true }) {
                            Text(
                                "歌单排序：" +
                                    com.mucar.player.data.PlaylistSort
                                        .label(playlistSortMode),
                            )
                        }
                        DropdownMenu(
                            expanded = playlistSortMenuOpen,
                            onDismissRequest = { playlistSortMenuOpen = false },
                        ) {
                            com.mucar.player.data.PlaylistSort.MODES.forEach { mode ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = if (playlistSortMode == mode) {
                                                "· " + com.mucar.player.data
                                                    .PlaylistSort.label(mode)
                                            } else {
                                                com.mucar.player.data
                                                    .PlaylistSort.label(mode)
                                            },
                                            color = if (playlistSortMode == mode) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                        )
                                    },
                                    onClick = {
                                        onPlaylistSortChange(mode)
                                        playlistSortMenuOpen = false
                                    },
                                )
                            }
                        }
                    }
                }
                if (openPlaylist == PL_RECENT && playHistory.isNotEmpty()) {
                    TextButton(onClick = { showClearHistoryDialog = true }) {
                        Text("清空历史")
                    }
                }
            }
        }

        // ---------- 内容 ----------
        Box(modifier = Modifier.fillMaxSize().padding(top = 4.dp)) {
            when {
                !hasPermission -> PermissionHint(onRequestPermission)
                loading -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator()
                }
                songs.isEmpty() -> EmptyHint()
                openPlaylist != null -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 12.dp),
                ) {
                    if (openPlaylist == PL_RECENT && (playlistSongs ?: emptyList()).isEmpty()) {
                        item {
                            Text(
                                "暂无播放历史，播一首歌就会记在这里。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                            )
                        }
                    }
                    itemsIndexed(playlistSongs ?: emptyList(), key = { _, s -> s.id }, contentType = { _, _ -> "song" }) { index, song ->
                        val historyEntry = if (openPlaylist == PL_RECENT) {
                            playHistory.firstOrNull { it.songId == song.id }
                        } else null
                        SongRow(
                            song = song,
                            isCurrent = song.id == currentSongId,
                            isCurrentPlaying = song.id == currentSongId && isPlaying,
                            isFavorite = song.id in favorites,
                            onClick = { onPlay(playlistSongs ?: emptyList(), index) },
                            onLongPress = { onSongDetail(song) },
                            onToggleFavorite = { onToggleFavorite(song) },
                            trailingLabel = historyEntry?.let {
                                com.mucar.player.data.PlayHistoryLogic.timeLabel(
                                    it.playedAtMs, System.currentTimeMillis(),
                                )
                            },
                            onDelete = if (historyEntry != null) {
                                { onRemovePlayHistory(song.id) }
                            } else null,
                        )
                    }
                }
                tab == 4 -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 12.dp),
                ) {
                    item {
                        CategoryRow(Icons.Rounded.History, "播放历史", playHistory.size) {
                            openPlaylist = PL_RECENT
                        }
                        CategoryRow(Icons.Rounded.LocalFireDepartment, "最常播放", playCounts.count { it.value > 0 }) {
                            openPlaylist = PL_TOP
                        }
                        playlists.forEach { playlist ->
                            CategoryRow(Icons.Rounded.QueueMusic, playlist.name, playlist.songIds.size) {
                                openPlaylist = playlist.name
                                albumFilter = null
                                artistFilter = null
                                folderFilter = null
                            }
                        }
                        CategoryRow(Icons.Rounded.Add, "新建歌单", -1) { showNewPlaylistDialog = true }
                        CategoryRow(Icons.Rounded.Folder, "导入 M3U/M3U8 歌单", -1) { onImportPlaylist() }
                    }
                }
                tab == 0 -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 12.dp),
                ) {
                    if (query.isBlank() && albumFilter == null && artistFilter == null &&
                        folderFilter == null && !favOnly
                    ) {
                        item {
                            // iOS 27.2：分类单色行
                            CategoryRow(Icons.Rounded.QueueMusic, "歌单", playlists.size + 2) { tab = 4 }
                            CategoryRow(Icons.Rounded.Person, "艺人", artists.size) { tab = 2 }
                            CategoryRow(Icons.Rounded.Album, "专辑", albums.size) { tab = 1 }
                            CategoryRow(Icons.Rounded.MusicNote, "歌曲", songs.size) { }
                            CategoryRow(Icons.Rounded.Folder, "文件夹", folders.size) { tab = 3 }
                            Spacer(Modifier.height(18.dp))
                            Text(
                                text = "最近添加",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.padding(start = 20.dp, bottom = 10.dp),
                            )
                            val recentAlbums = albums
                                .sortedByDescending { a -> a.songs.maxOf { it.dateAdded } }
                                .take(6)
                            recentAlbums.chunked(3).forEach { rowAlbums ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    rowAlbums.forEach { album ->
                                        Box(modifier = Modifier.weight(1f)) {
                                            AlbumCard(album) {
                                                albumFilter = album.albumId
                                                artistFilter = null
                                                folderFilter = null
                                            }
                                        }
                                    }
                                    repeat(3 - rowAlbums.size) { Spacer(Modifier.weight(1f)) }
                                }
                                Spacer(Modifier.height(14.dp))
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "歌曲",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.padding(start = 20.dp, bottom = 4.dp),
                            )
                        }
                    }
                    itemsIndexed(filtered, key = { _, s -> "local-" + s.id }, contentType = { _, _ -> "song" }) { index, song ->
                        SongRow(
                            song = song,
                            isCurrent = song.id == currentSongId,
                            isCurrentPlaying = song.id == currentSongId && isPlaying,
                            isFavorite = song.id in favorites,
                            onClick = { onPlay(filtered, index) },
                            onLongPress = { onSongDetail(song) },
                            onToggleFavorite = { onToggleFavorite(song) },
                        )
                    }
                    // 3.4.19：网络搜索结果合并到同一列表
                    if (query.isNotBlank()) {
                        if (netLoading) {
                            item {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "正在搜索网络歌曲...?",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        } else if (netSearched && netResults.isNotEmpty()) {
                            item {
                                Text(
                                    "网络歌曲 (${netResults.size})",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 4.dp),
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
                            if (netError.isNotBlank()) {
                                item {
                                    Text(
                                        netError,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                    )
                                }
                            }
                            itemsIndexed(netResults, key = { _, it -> "net-" + it.source + it.songId }) { index, item ->
                                val onlineSong = com.mucar.player.data.online.OnlineTrackRef.fromResult(item).toSong()
                                NetSongRow(
                                    item = item,
                                    isPlaying = playingKey == "net-" + item.source + item.songId,
                                    isFavorite = onlineSong.id in favorites,
                                    onClick = { onPlayOnlineResults(netResults, index) },
                                    onDownload = { onDownloadOnline(item) },
                                    onToggleFavorite = { onToggleFavorite(onlineSong) },
                                )
                            }
                        }
                    }
                }
                tab == 1 -> LazyVerticalGrid(
                    columns = GridCells.Fixed(2),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(albums, key = { it.albumId }, contentType = { "album" }) { album ->
                        AlbumCard(album) {
                            albumFilter = album.albumId
                            artistFilter = null
                            folderFilter = null
                            tab = 0
                        }
                    }
                }
                tab == 2 -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(artists, key = { _, a -> a.name }) { _, artist ->
                        ArtistRow(artist) {
                            artistFilter = artist.name
                            albumFilter = null
                            folderFilter = null
                            tab = 0
                        }
                    }
                }
                else -> {
                    // 文件夹层级浏览：面包屑 + 子目录 + 本目录歌曲
                    val localSongs = songs.filter { it.path.startsWith("/") }
                    val root = com.mucar.player.data.FolderBrowse
                        .rootDir(localSongs.map { it.path })
                    val currentDir = folderBrowsePath
                        ?.takeIf { it == root || it.startsWith("$root/") } ?: root
                    val (subDirs, herePaths) = com.mucar.player.data.FolderBrowse
                        .childrenOf(localSongs.map { it.path }, currentDir)
                    val byPath = localSongs.associateBy { it.path }
                    val hereSongs = herePaths.mapNotNull { byPath[it] }
                    val crumbs = com.mucar.player.data.FolderBrowse
                        .breadcrumbs(root, currentDir)
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (currentDir != root) {
                                    TextButton(onClick = {
                                        folderBrowsePath =
                                            com.mucar.player.data.FolderBrowse
                                                .parentOf(currentDir)
                                    }) { Text("< 上级") }
                                }
                                Text(
                                    text = crumbs.joinToString(" / ") { it.first },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (subDirs.isEmpty() && hereSongs.isEmpty()) {
                                Text(
                                    "这个目录下没有歌曲",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(
                                        horizontal = 20.dp, vertical = 12.dp,
                                    ),
                                )
                            }
                        }
                        itemsIndexed(subDirs, key = { _, d -> d.path }) { _, dir ->
                            FolderRow(dir.songCount, dir.name, dir.path) {
                                folderBrowsePath = dir.path
                            }
                        }
                        itemsIndexed(
                            hereSongs, key = { _, s -> "folder-" + s.id },
                            contentType = { _, _ -> "song" },
                        ) { index, song ->
                            SongRow(
                                song = song,
                                isCurrent = song.id == currentSongId,
                                isCurrentPlaying = song.id == currentSongId && isPlaying,
                                isFavorite = song.id in favorites,
                                onClick = { onPlay(hereSongs, index) },
                                onLongPress = { onSongDetail(song) },
                                onToggleFavorite = { onToggleFavorite(song) },
                            )
                        }
                    }
                }
            }
        }
    }

    // ---------- 对话框 ----------
    if (showNewPlaylistDialog) {
        var name by remember { mutableStateOf(TextFieldValue("")) }
        AlertDialog(
            onDismissRequest = { showNewPlaylistDialog = false },
            title = { Text("新建歌单") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text("歌单名称") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onCreatePlaylist(name.text)
                    showNewPlaylistDialog = false
                }) { Text("创建") }
            },
            dismissButton = {
                TextButton(onClick = { showNewPlaylistDialog = false }) { Text("取消") }
            },
        )
    }

    if (showClearHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showClearHistoryDialog = false },
            title = { Text("清空播放历史") },
            text = { Text("确定清空全部播放历史吗？首页「最近播放」也会一起清掉，播放次数不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    onClearPlayHistory()
                    showClearHistoryDialog = false
                }) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryDialog = false }) { Text("取消") }
            },
        )
    }

    deleteCandidate?.let { name ->
        AlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = { Text("删除歌单") },
            text = { Text("确定删除歌单'$name'吗？歌单里的歌曲文件不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    onDeletePlaylist(name)
                    if (openPlaylist == name) openPlaylist = null
                    deleteCandidate = null
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) { Text("取消") }
            },
        )
    }
}

// ---------- iOS 27.2 分类单色行 ----------

@Composable
private fun CategoryRow(icon: ImageVector, label: String, count: Int, onClick: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(start = 20.dp, end = 12.dp, top = 11.dp, bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(24.dp),
            )
            Spacer(Modifier.width(14.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            if (count >= 0) {
                Text(
                    text = "$count",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(4.dp))
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                modifier = Modifier.size(20.dp),
            )
        }
        HorizontalDivider(
            modifier = Modifier.padding(start = 58.dp),
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

// ---------- 歌单横条 ----------

@Composable
private fun PlaylistStrip(
    playlists: List<Playlist>,
    recentCount: Int,
    topCount: Int,
    onOpen: (String) -> Unit,
    onCreate: () -> Unit,
    onDelete: (String) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(vertical = 4.dp),
    ) {
        item {
            PlaylistCard(
                icon = Icons.Rounded.History,
                name = PL_RECENT,
                count = recentCount,
                tint = MaterialTheme.colorScheme.secondary,
                onClick = { onOpen(PL_RECENT) },
                onLongPress = null,
            )
        }
        item {
            PlaylistCard(
                icon = Icons.Rounded.LocalFireDepartment,
                name = PL_TOP,
                count = topCount,
                tint = Color(0xFFFF7043),
                onClick = { onOpen(PL_TOP) },
                onLongPress = null,
            )
        }
        items(playlists.size, key = { playlists[it].name }) { i ->
            val p = playlists[i]
            PlaylistCard(
                icon = Icons.Rounded.QueueMusic,
                name = p.name,
                count = p.songIds.size,
                tint = MaterialTheme.colorScheme.primary,
                onClick = { onOpen(p.name) },
                onLongPress = { onDelete(p.name) },
            )
        }
        item {
            PlaylistCard(
                icon = Icons.Rounded.Add,
                name = "新建歌单",
                count = -1,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                onClick = onCreate,
                onLongPress = null,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlaylistCard(
    icon: ImageVector,
    name: String,
    count: Int,
    tint: Color,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)?,
) {
    Box(
        modifier = Modifier
            .width(104.dp)
            .clip(RoundedCornerShape(Dimens.RadiusLarge))
            .background(
                Brush.verticalGradient(
                    listOf(tint.copy(alpha = 0.30f), tint.copy(alpha = 0.10f)),
                )
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongPress ?: {},
            ),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(vertical = 14.dp, horizontal = 8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(tint.copy(alpha = 0.28f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = if (count >= 0) "$count 首" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SongRow(
    song: Song,
    isCurrent: Boolean,
    isCurrentPlaying: Boolean,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onToggleFavorite: () -> Unit,
    /** 播放历史行：副标题后附播放时刻，并显示单删按钮 */
    trailingLabel: String? = null,
    onDelete: (() -> Unit)? = null,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth()) {
    Box {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                else Color.Transparent
            )
            .combinedClickable(onClick = onClick, onLongClick = { menuOpen = true })
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AlbumArt(song = song, modifier = Modifier.size(48.dp), corner = 8.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "${song.artist} · ${song.album}" +
                    (trailingLabel?.let { " · $it" } ?: ""),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (isCurrentPlaying) {
            EqualizerBars(
                color = MaterialTheme.colorScheme.primary,
                playing = true,
                modifier = Modifier
                    .padding(end = 6.dp)
                    .size(width = 18.dp, height = 18.dp),
            )
        } else {
            Text(
                text = formatDuration(song.durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onDelete != null) {
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Rounded.DeleteOutline,
                    contentDescription = "删除这条播放历史",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        } else {
            Spacer(Modifier.width(12.dp))
        }
    }
    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
        DropdownMenuItem(
            text = { Text(if (isFavorite) "取消收藏" else "收藏") },
            onClick = { menuOpen = false; onToggleFavorite() },
        )
        DropdownMenuItem(
            text = { Text("歌曲详情") },
            onClick = { menuOpen = false; onLongPress() },
        )
    }
    }
    HorizontalDivider(
        modifier = Modifier.padding(start = 80.dp, end = 0.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
    }
}

@Composable
private fun AlbumCard(album: AlbumGroup, onClick: () -> Unit) {
    Column(
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        AlbumArt(
            song = album.coverSong,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
            corner = 10.dp,
        )
        Column(modifier = Modifier.padding(horizontal = 2.dp, vertical = 8.dp)) {
            Text(
                text = album.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "${album.songs.size} 首 · ${album.artist}",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ArtistRow(artist: ArtistGroup, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = artist.name.take(1).ifBlank { "?" },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = artist.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = "${artist.songs.size} 首 · ${artist.albumCount} 张专辑",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FolderRow(count: Int, name: String, path: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = path,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = "$count 首",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PermissionHint(onRequestPermission: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "需要读取本机音乐",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "只读取媒体库里的音乐文件，不联网、不上传。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onRequestPermission) {
            Text("授权")
        }
    }
}

@Composable
private fun EmptyHint() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "没有找到音乐",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = "把 mp3 / flac 放到手机 Music 目录，或到设置里重新扫描一下。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * 3.4.19：网络搜索结果行。展示歌曲/歌手/专辑/来源/封面，点击解析播放直链。
 * 用行内加载态显示解析进度，不覆盖列表。
 */
@Composable
private fun NetSongRow(
    item: Result,
    isPlaying: Boolean,
    isFavorite: Boolean = false,
    onClick: () -> Unit,
    onDownload: () -> Unit = {},
    onToggleFavorite: () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(44.dp), contentAlignment = Alignment.Center) {
            if (!item.coverUrl.isNullOrBlank()) {
                AlbumArt(
                    song = com.mucar.player.data.online.OnlineTrackRef.fromResult(item).toSong(),
                    modifier = Modifier.size(44.dp),
                    corner = 8.dp,
                )
            } else {
                Icon(
                    Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${item.artist} · ${item.album.ifBlank { "未知专辑" }} · ${item.sourceLabel}" +
                    if (item.alternates.isNotEmpty()) " (+${item.alternates.size}平台可试)" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (item.durationMs > 0) {
            Text(
                text = formatNetDuration(item.durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onToggleFavorite) {
            Icon(
                if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = "收藏",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
        IconButton(onClick = onDownload) {
            Icon(
                Icons.Rounded.Download,
                contentDescription = "下载到本地",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
        if (isPlaying) {
            Spacer(Modifier.width(8.dp))
            CircularProgressIndicator(modifier = Modifier.size(20.dp))
        } else {
            Spacer(Modifier.width(8.dp))
            Icon(
                Icons.Rounded.PlayCircle,
                contentDescription = "播放",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

private fun formatNetDuration(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}
