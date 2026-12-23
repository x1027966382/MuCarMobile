package com.mucar.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mucar.player.data.subsonic.SubsonicEntry
import com.mucar.player.data.subsonic.SubsonicServer
import com.mucar.player.ui.theme.MToken
import com.mucar.player.ui.theme.hyperOsTopSafe

/**
 * Navidrome / Subsonic 浏览器。
 * 根 = 艺术家入口 + 专辑列表；进专辑 = 曲目列表；点曲目 = 整专辑队列从该首播放。
 * 网络请求由 AppRoot 经 vm 在 IO 线程完成，本页只渲染 entries + 回调导航/播放。
 */
@Composable
fun SubsonicBrowserScreen(
    server: SubsonicServer,
    path: String,
    entries: List<SubsonicEntry>,
    error: String,
    loading: Boolean,
    playLoading: Boolean = false,
    offset: Int = 0,
    pageSize: Int = 100,
    /** 用户手动设的每页条数：0=自动自适应 */
    manualPageSize: Int = 0,
    hasMore: Boolean = false,
    onOffsetChange: (Int) -> Unit = {},
    onManualPageSizeChange: (Int) -> Unit = {},
    onEnter: (SubsonicEntry) -> Unit,
    onJumpPath: (String) -> Unit,
    onPlaySong: (songId: String, pageEntries: List<SubsonicEntry>, pathOverride: String?) -> Unit,
    onSearch: (String, (List<SubsonicEntry>, String) -> Unit) -> Unit = { _, done -> done(emptyList(), "") },
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isRoot = path.isBlank() || path == "/"
    var searchQuery by remember(server.id) { mutableStateOf("") }
    var searchResults by remember(server.id) { mutableStateOf<List<SubsonicEntry>?>(null) }
    var searchError by remember(server.id) { mutableStateOf("") }
    var searchLoading by remember(server.id) { mutableStateOf(false) }
    LaunchedEffect(searchQuery) {
        val q = searchQuery.trim()
        if (q.isBlank()) { searchResults = null; searchError = ""; searchLoading = false; return@LaunchedEffect }
        kotlinx.coroutines.delay(400)
        searchLoading = true
        onSearch(q) { entries, err ->
            if (searchQuery.trim() == q) {
                searchResults = entries; searchError = err; searchLoading = false
            }
        }
    }
    val searching = searchQuery.isNotBlank()
    val shownEntries = if (searching) searchResults.orEmpty() else entries

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().hyperOsTopSafe().padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Rounded.ChevronRight, contentDescription = "返回",
                tint = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.size(28.dp).clickable { onBack() }.graphicsLayer(rotationZ = 180f),
            )
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Text(server.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(server.baseUrl, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            placeholder = { Text("搜索歌曲、专辑、艺术家") },
            singleLine = true,
            shape = RoundedCornerShape(MToken.RadiusLG),
        )
        if (isRoot && !searching) SubCategoryBar(onEnter = onEnter)
        SubBreadcrumb(path = path, onJump = onJumpPath)
        if (playLoading) {
            Text(
                text = "正在加载全库播放队列...",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
        Spacer(Modifier.height(6.dp))

        if (loading || (searching && searchLoading)) {
            Box(Modifier.fillMaxWidth().height(120.dp), Alignment.Center) { CircularProgressIndicator() }
        } else if (shownEntries.isEmpty()) {
            Box(Modifier.fillMaxWidth().height(160.dp), Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        when {
                            searching && searchError.isNotBlank() -> "搜索失败"
                            searching -> "没有找到结果"
                            error.isNotBlank() -> "连接失败"
                            else -> "音乐库没有歌曲"
                        },
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        when {
                            searching && searchError.isNotBlank() -> searchError
                            searching -> "换个关键词试试"
                            error.isNotBlank() -> error
                            else -> "请先在 Navidrome 网页端扫描音乐库，然后重新进入"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (error.isNotBlank()) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(shownEntries) { _, e ->
                        // 服务端封面：借 AlbumArt 的缓存/下载通道（coverUrl 带鉴权，不进日志）
                        val coverSong = e.coverArt.takeIf { it.isNotBlank() }?.let {
                            com.mucar.player.data.Song(
                                id = com.mucar.player.data.subsonic.SubsonicClient.stableId(server.id, e.id),
                                uri = "", title = e.name, artist = e.subTitle, album = "",
                                albumId = server.id, durationMs = e.durationMs,
                                path = "subsonic://${server.id}/${e.id}",
                                coverUrl = com.mucar.player.data.subsonic.SubsonicClient.coverUrl(server, it),
                            )
                        }
                        when (e.kind) {
                            "allartists" -> SubDirRow(
                                icon = Icons.Rounded.Person, title = e.name, subtitle = e.subTitle,
                            ) { onEnter(e) }
                            "artist" -> SubDirRow(
                                icon = Icons.Rounded.Person, title = e.name, subtitle = e.subTitle,
                                coverSong = coverSong,
                            ) { onEnter(e) }
                            "album" -> SubDirRow(
                                icon = Icons.Rounded.Album, title = e.name, subtitle = e.subTitle,
                                coverSong = coverSong,
                            ) { onEnter(e) }
                            "playlist" -> SubDirRow(
                                icon = Icons.Rounded.QueueMusic, title = e.name, subtitle = e.subTitle,
                                coverSong = coverSong,
                            ) { onEnter(e) }
                            else -> SubSongRow(
                                title = e.name, subtitle = e.subTitle, durationMs = e.durationMs,
                                coverSong = coverSong,
                            ) { onPlaySong(e.id, shownEntries, if (searching) "search" else null) }
                        }
                    }
                }
                if (isRoot && !searching) {
                    SubPageBar(
                        offset = offset,
                        pageSize = pageSize,
                        manualPageSize = manualPageSize,
                        count = entries.size,
                        hasMore = hasMore,
                        onOffsetChange = onOffsetChange,
                        onManualPageSizeChange = onManualPageSizeChange,
                    )
                }
            }
        }
    }
}

@Composable
private fun SubCategoryBar(onEnter: (SubsonicEntry) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val cats = listOf(
        Triple("albums", "专辑", Icons.Rounded.Album),
        Triple("allartists", "艺术家", Icons.Rounded.Person),
        Triple("playlists", "歌单", Icons.Rounded.QueueMusic),
        Triple("starred", "收藏", Icons.Rounded.Star),
        Triple("random", "随机", Icons.Rounded.Shuffle),
    )
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        cats.forEach { (kind, label, icon) ->
            Row(
                modifier = Modifier.clip(RoundedCornerShape(999.dp))
                    .background(cs.surfaceVariant.copy(alpha = 0.6f))
                    .clickable { onEnter(SubsonicEntry(label, "", kind, true)) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, contentDescription = null, tint = cs.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun SubPageBar(
    offset: Int,
    pageSize: Int,
    manualPageSize: Int,
    count: Int,
    hasMore: Boolean,
    onOffsetChange: (Int) -> Unit,
    onManualPageSizeChange: (Int) -> Unit,
) {
    // 显示当前是第几页（按绝对 offset 反推，页大小变化也不错位）
    val curPage = (offset / pageSize.coerceAtLeast(1)) + 1
    // 用「当前返回条数」算下一页起点，避免上一次自适应页大小变化导致下一页跳过歌曲
    val nextOffset = offset + count.coerceAtLeast(pageSize)
    val prevOffset = if (offset >= pageSize) offset - pageSize else 0
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(cs.surface.copy(alpha = 0.75f))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = { onOffsetChange(prevOffset) }, enabled = offset > 0) {
            Text("上一页", color = if (offset > 0) cs.primary else cs.onSurfaceVariant)
        }
        Text(
            text = "第 $curPage 页 · 本页 ${count} 首 · 每页 $pageSize",
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { onOffsetChange(nextOffset) }, enabled = hasMore) {
            Text("下一页", color = if (hasMore) cs.primary else cs.onSurfaceVariant)
        }
        // 每页条数：点一下在 自动→50→100→200 循环，立即生效并重载本页
        val sizes = listOf(0, 50, 100, 200)
        val curIdx = sizes.indexOf(manualPageSize).takeIf { it >= 0 } ?: 0
        val nextManual = sizes[(curIdx + 1) % sizes.size]
        TextButton(onClick = { onManualPageSizeChange(nextManual) }) {
            Text(
                text = if (manualPageSize == 0) "每页·自动" else "每页·${manualPageSize}",
                color = cs.primary,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun SubBreadcrumb(path: String, onJump: (String) -> Unit) {
    // path: "" | "artists" | "artist/{id}/{name}" | "album/{id}/{name}"
    val crumbs = ArrayList<Pair<String, String>>()
    crumbs.add("全部歌曲" to "")
    if (path == "albums") {
        crumbs.add("专辑" to "albums")
    } else if (path == "playlists") {
        crumbs.add("歌单" to "playlists")
    } else if (path.startsWith("playlist/")) {
        crumbs.add("歌单" to "playlists")
        val name = path.split("/", limit = 3).getOrNull(2).orEmpty()
        if (name.isNotBlank()) crumbs.add(name to path)
    } else if (path == "starred") {
        crumbs.add("收藏" to "starred")
    } else if (path == "random") {
        crumbs.add("随机" to "random")
    } else if (path == "artists") {
        crumbs.add("所有艺术家" to "artists")
    } else if (path.startsWith("artist/")) {
        crumbs.add("所有艺术家" to "artists")
        val name = path.split("/", limit = 3).getOrNull(2).orEmpty()
        if (name.isNotBlank()) crumbs.add(name to path)
    } else if (path.startsWith("album/")) {
        crumbs.add("专辑" to "albums")
        val name = path.split("/", limit = 3).getOrNull(2).orEmpty()
        if (name.isNotBlank()) crumbs.add(name to path)
    }
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        crumbs.forEachIndexed { i, (name, p) ->
            if (i > 0) Text(" / ", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            val isLast = i == crumbs.lastIndex
            Text(
                text = name,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isLast) FontWeight.Bold else FontWeight.Normal,
                color = if (isLast) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                modifier = Modifier.clip(RoundedCornerShape(6.dp))
                    .clickable(enabled = !isLast) { onJump(p) },
            )
        }
    }
}

@Composable
private fun SubDirRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String, coverSong: com.mucar.player.data.Song? = null, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(MToken.RadiusLG))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (coverSong != null) AlbumArt(song = coverSong, modifier = Modifier.size(44.dp), corner = MToken.RadiusSM)
        else Icon(icon, contentDescription = null, tint = cs.primary, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = cs.onSurfaceVariant,
            modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun SubSongRow(title: String, subtitle: String, durationMs: Long, coverSong: com.mucar.player.data.Song? = null, onPlay: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(MToken.RadiusLG))
            .clickable(onClick = onPlay)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (coverSong != null) AlbumArt(song = coverSong, modifier = Modifier.size(44.dp), corner = MToken.RadiusSM)
        else Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = cs.onSurfaceVariant,
            modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = buildString {
                if (subtitle.isNotBlank()) append(subtitle)
                if (durationMs > 0) {
                    if (isNotBlank()) append(" · ")
                    val s = durationMs / 1000
                    append("${s / 60}:${(s % 60).toString().padStart(2, '0')}")
                }
            }
            if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Rounded.PlayArrow, contentDescription = "从这首开始播放", tint = cs.primary,
            modifier = Modifier.size(26.dp))
    }
}
