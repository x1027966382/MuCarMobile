package com.mucar.player.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Queue
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.rememberCoroutineScope
import com.mucar.player.data.SongTagOverrides
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mucar.player.data.Song
import com.mucar.player.data.SongDetail
import com.mucar.player.data.SongDetailStore
import com.mucar.player.data.online.OnlineStore
import com.mucar.player.data.online.SourceRegistry
import com.mucar.player.data.online.ArtistInfo
import com.mucar.player.data.online.AlbumInfo
import com.mucar.player.data.online.AlbumSong
import com.mucar.player.data.online.ArtistAlbumStore
import com.mucar.player.data.Prefs
import com.mucar.player.ui.glass.glass
import com.mucar.player.ui.theme.Dimens

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongDetailSheet(
    song: Song,
    playlistNames: List<String>,
    onDismiss: () -> Unit,
    onAddToPlaylist: (String, Song) -> Unit,
    onPlayNext: (Song) -> Unit = {},
    onTagsChanged: () -> Unit = {},
) {
    var detail by remember(song.id) { mutableStateOf<SongDetail?>(null) }
    var online by remember(song.id) { mutableStateOf<OnlineStore.Result?>(null) }
    var artistInfo by remember(song.id) { mutableStateOf<ArtistInfo?>(null) }
    var albumInfo by remember(song.id) { mutableStateOf<AlbumInfo?>(null) }
    var albumSongs by remember(song.id) { mutableStateOf<List<AlbumSong>>(emptyList()) }
    var showAlbumFill by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showEditDialog by remember(song.uri) { mutableStateOf(false) }
    var tagError by remember(song.uri) { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var displayedSong by remember(song) { mutableStateOf(SongTagOverrides.apply(context, song)) }
    var extras by remember(song.uri) { mutableStateOf(SongTagOverrides.extras(context, song)) }
    var removeCover by remember(song.uri) { mutableStateOf(false) }
    var pendingCover by remember(song.uri) { mutableStateOf<Uri?>(null) }
    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { pendingCover = uri; removeCover = false; tagError = false }
    }
    var playerFormat by remember(song.id) {
        mutableStateOf<com.mucar.player.data.SongDetailRows.PlayerFormat?>(null)
    }
    LaunchedEffect(song.id) {
        // 远程曲目编码/采样率/声道/码率取播放器当前 Format（仅正在播这首时有效），
        // 刚打开详情可能还没解码出 Format，短暂轮询几次刷新。
        repeat(6) {
            playerFormat = runCatching {
                val player = com.mucar.player.player.PlayerHolder.playerOrNull
                if (player?.currentMediaItem?.mediaId != song.id.toString()) null
                else {
                    var found: com.mucar.player.data.SongDetailRows.PlayerFormat? = null
                    for (g in player.currentTracks.groups) {
                        if (g.type != androidx.media3.common.C.TRACK_TYPE_AUDIO) continue
                        for (i in 0 until g.length) {
                            if (!g.isTrackSelected(i)) continue
                            val f = g.getTrackFormat(i)
                            found = com.mucar.player.data.SongDetailRows.PlayerFormat(
                                codec = com.mucar.player.data.SongDetailRows
                                    .codecFromMime(f.sampleMimeType ?: f.codecs),
                                sampleRateHz = f.sampleRate.takeIf { it > 0 } ?: 0,
                                channels = f.channelCount.takeIf { it > 0 } ?: 0,
                                bitrateKbps = (f.averageBitrate.takeIf { it > 0 }
                                    ?: f.peakBitrate.takeIf { it > 0 } ?: 0) / 1000,
                            )
                        }
                    }
                    found
                }
            }.getOrNull()
            if (playerFormat != null) return@LaunchedEffect
            kotlinx.coroutines.delay(800L)
        }
    }
    LaunchedEffect(song.id) {
        detail = SongDetailStore.load(song)
        online = OnlineStore.cached(context, song.id)
        // 3.4.18：有命中平台歌手/专辑 id 时，查歌手信息与专辑信息
        val net = online
        val artistId = net?.hitArtistId
        val albumId = net?.hitAlbumId
        if (!artistId.isNullOrBlank()) {
            artistInfo = ArtistAlbumStore.artistInfo(context, artistId, net?.hitArtist ?: song.artist)
        }
        if (!albumId.isNullOrBlank()) {
            albumInfo = ArtistAlbumStore.albumInfo(
                context, albumId, net?.album ?: song.album, net?.hitArtist ?: song.artist,
            )
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp)
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .glass(
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    frost = 14.dp,
                    refraction = 0.3f,
                    curve = 0.5f,
                    edge = 0.2f,
                    tint = MaterialTheme.colorScheme.surface.copy(alpha = 0.34f),
                    fallbackColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    saturation = 1.5f,
                    dispersion = 0.22f,
                )
                .padding(horizontal = 10.dp)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 24.dp, top = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val coverBitmap = remember(extras.cover, extras.cover?.lastModified()) {
                    extras.cover?.let {
                        BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inSampleSize = 4 })
                    }
                }
                if (coverBitmap != null) {
                    Image(coverBitmap.asImageBitmap(), null, Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)), contentScale = ContentScale.Crop)
                } else AlbumArt(song = song, modifier = Modifier.size(64.dp), corner = 14.dp)
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = displayedSong.title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        val d = detail
                        if (d?.isHiRes == true) {
                            Spacer(Modifier.width(8.dp))
                            HiResBadge()
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${displayedSong.artist} · ${displayedSong.album}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            val d = detail
            val remote = com.mucar.player.data.SongDetailRows.isRemote(song.uri, song.path)
            if (d == null && !remote) {
                Box(Modifier.fillMaxWidth().height(80.dp), Alignment.Center) {
                    Text(
                        "读取中...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                // 远程：无数据行隐藏，编码等取播放器 Format，年份/流派与网络信息合并
                com.mucar.player.data.SongDetailRows.rows(
                    remote = remote,
                    detail = d,
                    player = playerFormat,
                    durationMs = song.durationMs,
                    path = song.path,
                    year = extras.year,
                    genre = extras.genre,
                    onlineYear = online?.year,
                    onlineGenre = online?.genre,
                    // 在线曲目显示竞速探活估计的实际音质（请求档不等于实际返回）
                    actualQualityLabel = com.mucar.player.data.online.OnlineUrlCache
                        .peek(song.uri)?.actualQualityLabel(),
                ).forEach { (label, value) -> DetailRow(label, value) }
                if (remote) {
                    DetailRow(
                        "来源",
                        if (song.path.startsWith("subsonic://")) "Navidrome" else "在线歌曲",
                    )
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(
                text = "网络歌曲信息",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            val net = online
            if (net == null || (!net.hasAny && net.hitIds.isEmpty())) {
                Text(
                    text = "暂无网络匹配信息(可在播放页点'匹配'获取)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            } else {
                // 与上方已显示相同的不重复；年份/流派已合并到上方，这里不再出现
                net.hitTitle?.takeIf { it.isNotBlank() && it != displayedSong.title }
                    ?.let { DetailRow("网络歌名", it) }
                net.hitArtist?.takeIf { it.isNotBlank() && it != displayedSong.artist }
                    ?.let { DetailRow("网络歌手", it) }
                net.album?.takeIf { it.isNotBlank() && it != displayedSong.album }
                    ?.let { DetailRow("网络专辑", it) }
                if (net.durationMs > 0L &&
                    kotlin.math.abs(net.durationMs - song.durationMs) > 2_000L
                ) DetailRow("网络时长", formatDuration(net.durationMs))
                if (net.hitIds.isNotEmpty()) {
                    DetailRow(
                        "命中平台",
                        net.hitIds.keys.joinToString("、") { SourceRegistry.labelOf(it) },
                    )
                    DetailRow(
                        "平台曲目 ID",
                        net.hitIds.entries.joinToString("；") {
                            "${SourceRegistry.labelOf(it.key)}:${it.value}"
                        },
                    )
                }
                net.lyricSource?.takeIf { it.isNotBlank() }?.let { DetailRow("歌词来源", it) }
                net.metaSource?.takeIf { it.isNotBlank() }?.let { DetailRow("封面来源", it) }
                if (net.checkedAt > 0L) {
                    DetailRow(
                        "匹配时间",
                        runCatching {
                            java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
                                .format(java.util.Date(net.checkedAt))
                        }.getOrDefault("—"),
                    )
                }
                if (net.note.isNotBlank()) {
                    Text(
                        text = net.note,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            // 歌手/专辑信息：有数据或正在加载才显示整段，无匹配不占屏
            val ai = artistInfo
            val al = albumInfo
            val artistLoading = ai == null && !online?.hitArtistId.isNullOrBlank()
            val albumLoading = al == null && !online?.hitAlbumId.isNullOrBlank()
            if (ai != null || al != null || artistLoading || albumLoading) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "歌手 / 专辑信息",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (ai != null) {
                    if (ai.name.isNotBlank() && ai.name != displayedSong.artist) {
                        DetailRow("歌手", ai.name)
                    }
                    if (ai.songCount > 0) DetailRow("歌曲数", ai.songCount.toString())
                    if (ai.albumCount > 0) DetailRow("专辑数", ai.albumCount.toString())
                } else if (artistLoading) {
                    Text("歌手信息加载中...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (al != null) {
                    if (al.name.isNotBlank() && al.name != displayedSong.album) {
                        DetailRow("专辑", al.name)
                    }
                    if (al.artist.isNotBlank() && al.artist != displayedSong.artist) {
                        DetailRow("专辑歌手", al.artist)
                    }
                    if (al.publishTime > 0L) DetailRow("发行时间", runCatching {
                        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
                            .format(java.util.Date(al.publishTime))
                    }.getOrDefault("—"))
                    if (al.songCount > 0) DetailRow("专辑歌曲数", al.songCount.toString())
                } else if (albumLoading) {
                    Text("专辑信息加载中...", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(8.dp))
            if (!online?.hitAlbumId.isNullOrBlank() && Prefs.pluginEnabled) {
                Surface(
                    shape = RoundedCornerShape(Dimens.RadiusPill),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAlbumFill = true },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Album,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "补全专辑缺失歌曲",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            TextButton(onClick = { tagError = false; showEditDialog = true }) {
                Text("编辑歌曲标签(仅本应用)")
            }
            Text(
                "只修改本应用显示信息，不会写入音频文件或 ID3 标签。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Surface(
                shape = RoundedCornerShape(Dimens.RadiusPill),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onPlayNext(song)
                        showAddDialog = false
                        onDismiss()
                    },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Queue,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "下一首播放",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(Dimens.RadiusPill),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showAddDialog = true },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlaylistAdd,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "添加到歌单",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }

    if (showEditDialog) {
        var title by remember(song.uri, showEditDialog) { mutableStateOf(displayedSong.title) }
        var artist by remember(song.uri, showEditDialog) { mutableStateOf(displayedSong.artist) }
        var album by remember(song.uri, showEditDialog) { mutableStateOf(displayedSong.album) }
        var year by remember(song.uri, showEditDialog) { mutableStateOf(extras.year) }
        var genre by remember(song.uri, showEditDialog) { mutableStateOf(extras.genre) }
        AlertDialog(
            onDismissRequest = { showEditDialog = false },
            title = { Text("编辑歌曲标签") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(title, { title = it }, label = { Text("歌名") }, singleLine = true)
                    OutlinedTextField(artist, { artist = it }, label = { Text("歌手") }, singleLine = true)
                    OutlinedTextField(album, { album = it }, label = { Text("专辑") }, singleLine = true)
                    OutlinedTextField(year, { year = it }, label = { Text("年份(四位，留空恢复原值)") }, singleLine = true)
                    OutlinedTextField(genre, { genre = it }, label = { Text("流派(留空恢复原值)") }, singleLine = true)
                    TextButton(onClick = { coverPicker.launch(arrayOf("image/*")) }) { Text("选择图片作为封面") }
                    if (pendingCover != null) Text("已选择新封面，保存时导入")
                    else if (extras.cover != null && !removeCover) Text("当前使用手选封面")
                    TextButton(onClick = { pendingCover = null; removeCover = true }) { Text("恢复原封面") }
                    Text("仅本应用生效，不写回音频文件 / ID3。", style = MaterialTheme.typography.bodySmall)
                    if (tagError) Text("保存失败：请检查年份及图片(最大 10 MB)", color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = title.isNotBlank() && artist.isNotBlank() && album.isNotBlank() &&
                        (year.isBlank() || (year.trim().length == 4 && year.trim().toIntOrNull() != null)),
                    onClick = {
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) {
                                runCatching {
                                    val imported = pendingCover?.let { SongTagOverrides.importCover(context, song, it) }
                                    if (pendingCover != null && imported == null) false
                                    else SongTagOverrides.save(
                                        context, song, title, artist, album, year, genre,
                                        imported ?: if (removeCover) null else extras.cover,
                                    )
                                }.getOrDefault(false)
                            }
                            if (saved) {
                                displayedSong = SongTagOverrides.apply(context, song)
                                extras = SongTagOverrides.extras(context, song)
                                pendingCover = null
                                removeCover = false
                                onTagsChanged()
                                showEditDialog = false
                            } else tagError = true
                        }
                    },
                ) { Text("保存") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        scope.launch {
                            val original = withContext(Dispatchers.IO) {
                                runCatching {
                                    SongTagOverrides.readOriginal(context, song)?.takeIf {
                                        SongTagOverrides.restore(context, song)
                                    }
                                }.getOrNull()
                            }
                            if (original != null) {
                                displayedSong = original
                                extras = SongTagOverrides.extras(context, song)
                                pendingCover = null
                                removeCover = false
                                onTagsChanged()
                                showEditDialog = false
                            } else tagError = true
                        }
                    }) { Text("恢复原值") }
                    TextButton(onClick = { showEditDialog = false }) { Text("取消") }
                }
            },
        )
    }

    if (showAddDialog) {
        var newName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("添加到歌单") },
            text = {
                Column {
                    playlistNames.forEach { name ->
                        Text(
                            text = name,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onAddToPlaylist(name, song)
                                    showAddDialog = false
                                }
                                .padding(vertical = 10.dp),
                        )
                    }
                    if (playlistNames.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                    }
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        placeholder = { Text("或输入名称新建歌单") },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newName.isNotBlank()) {
                        onAddToPlaylist(newName.trim(), song)
                    }
                    showAddDialog = false
                }) { Text("新建并加入") }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("取消") }
            },
        )
    }

    if (showAlbumFill) {
        var fillLoading by remember { mutableStateOf(false) }
        var fillResult by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
        var fillError by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAlbumFill = false },
            title = { Text("补全专辑缺失歌曲") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (fillLoading) {
                        Text(
                            "正在查询专辑歌曲并解析直链...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (fillError.isNotBlank()) {
                        Text(
                            fillError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else if (fillResult.isEmpty()) {
                        Text(
                            "没有需要补全的缺失歌曲，或未解析到直链。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text(
                            "已补全 ${fillResult.size} 首缺失歌曲：",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                        fillResult.forEach { (title, url) ->
                            Column(modifier = Modifier.padding(vertical = 4.dp)) {
                                Text(title, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    url,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAlbumFill = false }) { Text("关闭") }
            },
            dismissButton = {
                TextButton(onClick = { showAlbumFill = false }) { Text("取消") }
            },
        )
        if (showAlbumFill && !fillLoading && fillResult.isEmpty() && fillError.isEmpty()) {
            scope.launch {
                fillLoading = true
                fillError = ""
                fillResult = emptyMap()
                val net = online
                val albumId = net?.hitAlbumId ?: ""
                if (albumId.isBlank()) {
                    fillLoading = false
                    fillError = "未匹配到平台专辑 id，无法补全。"
                    return@launch
                }
                val songs = ArtistAlbumStore.albumSongs(
                    context, albumId, net?.album ?: song.album, net?.hitArtist ?: song.artist,
                )
                if (songs.isEmpty()) {
                    fillLoading = false
                    fillError = "未查询到专辑歌曲列表。"
                    return@launch
                }
                val localTitles = setOf(song.title)
                fillResult = ArtistAlbumStore.fillAlbumMissingSongs(context, songs, localTitles)
                fillLoading = false
            }
        }
    }
}

@Composable
fun HiResBadge() {
    Text(
        text = "Hi-Res",
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = Color(0xFF14102B),
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(
                Brush.horizontalGradient(listOf(Color(0xFFFFD76A), Color(0xFFFFB347)))
            )
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(84.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f),
        )
    }
}

internal fun formatFileSize(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.2f GB".format(bytes.toDouble() / (1L shl 30))
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes.toDouble() / (1L shl 20))
    bytes >= 1L shl 10 -> "%.0f KB".format(bytes.toDouble() / (1L shl 10))
    else -> "$bytes B"
}
