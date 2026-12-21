package com.mucar.player.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mucar.player.data.Recommendations
import com.mucar.player.data.Song
import com.mucar.player.ui.hig.GlassStyle.glassCard
import com.mucar.player.ui.theme.Dimens
import com.mucar.player.ui.theme.LocalAccent
import com.mucar.player.ui.theme.LocalDeviceProfile
import com.mucar.player.ui.theme.TABULAR_NUM_FONT_FEATURE
import com.mucar.player.ui.theme.hyperOsTopSafe
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 3.1.0「发现首页」。
 *
 * 与曲库页分离，专做"发现 + 推荐"：
 * ① 时令问候  ② 快捷入口  ③ 今日推荐 Daily Mix 大卡
 * ④ 最近播放 / 最常播放 / 新发现 / 随便听听 四组横滑
 * ⑤ 听歌统计。
 *
 * 数据源全部来自本地已有信号（playCounts / recentIds / favorites / dateAdded），
 * 干净离线；配色经 [LocalAccent] 跟随当前封面，弱化玻璃、深色优先。
 */
@Composable
fun HomeScreen(
    songs: List<Song>,
    favorites: Set<Long>,
    playCounts: Map<Long, Int>,
    recentIds: List<Long>,
    hasPermission: Boolean,
    loading: Boolean,
    onPlay: (List<Song>, Int) -> Unit,
    onShuffleAll: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenEffects: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: () -> Unit = {},
    subsonicServers: List<com.mucar.player.data.subsonic.SubsonicServer> = emptyList(),
    onOpenSubsonic: (Long) -> Unit = { _ -> },
    onRequestPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = LocalAccent.current.accent
    val profile = LocalDeviceProfile.current
    var mixSalt by remember { mutableStateOf(0L) }

    val dailyMix = remember(songs, favorites, playCounts, recentIds, mixSalt) {
        Recommendations.dailyMix(songs, playCounts, recentIds, favorites, limit = 12, salt = mixSalt)
    }
    val recent = remember(songs, recentIds) { Recommendations.recent(songs, recentIds, limit = 20) }
    val most = remember(songs, playCounts) { Recommendations.mostPlayed(songs, playCounts, limit = 20) }
    val fresh = remember(songs, playCounts) { Recommendations.freshlyAdded(songs, playCounts, limit = 20) }
    val surprise = remember(songs, mixSalt) { Recommendations.surprise(songs, limit = 20, salt = mixSalt) }
    val stats = remember(songs, playCounts, favorites) { Recommendations.stats(songs, playCounts, favorites) }

    val tileWidth = if (profile.isShortHeight || profile.isLandscape) 108.dp else 128.dp

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .hyperOsTopSafe(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
    ) {
        item { GreetingHeader(onOpenSettings = onOpenSettings, onOpenSearch = onOpenSearch, accent = accent) }
        item { Spacer(Modifier.height(20.dp)) }

        item {
            QuickActions(
                accent = accent,
                onShuffle = onShuffleAll,
                onFavorites = onOpenFavorites,
                onRecent = { if (recent.isNotEmpty()) onPlay(recent, 0) },
                onEffects = onOpenEffects,
            )
        }
        if (subsonicServers.isNotEmpty()) {
            item { Spacer(Modifier.height(16.dp)) }
            item {
                SubsonicHomeCard(
                    servers = subsonicServers,
                    onClick = { onOpenSubsonic(it) },
                )
            }
            item { Spacer(Modifier.height(24.dp)) }
        } else {
            item { Spacer(Modifier.height(24.dp)) }
        }

        item {
            DailyMixCard(
                mix = dailyMix,
                accent = accent,
                onPlay = { if (dailyMix.isNotEmpty()) onPlay(dailyMix, 0) },
                onRefresh = { mixSalt++ },
            )
        }
        item { Spacer(Modifier.height(28.dp)) }

        if (!hasPermission) {
            item { PermissionInline(onRequestPermission) }
        } else if (loading) {
            item { LoadingInline() }
        } else if (songs.isEmpty()) {
            item { EmptyInline() }
        } else {
            item {
                SectionRow(
                    title = "最近播放", subtitle = "接着上次继续听",
                    icon = Icons.Rounded.History, accent = accent,
                    songs = recent, tileWidth = tileWidth, onPlay = onPlay,
                )
            }
            item { Spacer(Modifier.height(24.dp)) }

            item {
                SectionRow(
                    title = "最常播放", subtitle = "你的心头好",
                    icon = Icons.Rounded.Favorite, accent = accent,
                    songs = most, tileWidth = tileWidth, onPlay = onPlay,
                )
            }
            item { Spacer(Modifier.height(24.dp)) }

            item {
                SectionRow(
                    title = "新发现", subtitle = "刚入库、还没听过",
                    icon = Icons.Rounded.AutoAwesome, accent = accent,
                    songs = fresh, tileWidth = tileWidth, onPlay = onPlay,
                )
            }
            item { Spacer(Modifier.height(24.dp)) }

            item {
                SectionRow(
                    title = "随便听听", subtitle = "每天换一批",
                    icon = Icons.Rounded.Shuffle, accent = accent,
                    songs = surprise, tileWidth = tileWidth, onPlay = onPlay,
                    onRefresh = { mixSalt++ },
                )
            }
            item { Spacer(Modifier.height(28.dp)) }

            item { StatsCard(stats = stats, accent = accent) }
        }
    }
}

@Composable
private fun GreetingHeader(onOpenSettings: () -> Unit, onOpenSearch: () -> Unit, accent: Color) {
    val greeting = remember {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        when {
            hour < 6 -> "夜深了"
            hour < 11 -> "早上好"
            hour < 14 -> "中午好"
            hour < 18 -> "下午好"
            else -> "晚上好"
        }
    }
    val dateText = remember {
        runCatching {
            SimpleDateFormat("M月d日 EEEE", Locale.CHINESE).format(Date())
        }.getOrDefault("")
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = greeting,
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = dateText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.16f))
                .clickable(onClick = onOpenSearch),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Search,
                contentDescription = "搜索",
                tint = accent,
                modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.16f))
                .clickable(onClick = onOpenSettings),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Settings,
                contentDescription = "设置",
                tint = accent,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun QuickActions(
    accent: Color,
    onShuffle: () -> Unit,
    onFavorites: () -> Unit,
    onRecent: () -> Unit,
    onEffects: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        QuickActionCard(
            icon = Icons.Rounded.Shuffle, label = "随机播放",
            accent = accent, modifier = Modifier.weight(1f), onClick = onShuffle,
        )
        QuickActionCard(
            icon = Icons.Rounded.Favorite, label = "我喜欢的",
            accent = accent, modifier = Modifier.weight(1f), onClick = onFavorites,
        )
        QuickActionCard(
            icon = Icons.Rounded.History, label = "最近播放",
            accent = accent, modifier = Modifier.weight(1f), onClick = onRecent,
        )
        QuickActionCard(
            icon = Icons.Rounded.GraphicEq, label = "音效",
            accent = accent, modifier = Modifier.weight(1f), onClick = onEffects,
        )
    }
}

@Composable
private fun QuickActionCard(
    icon: ImageVector,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .height(96.dp)
            .glassCard()
            .clip(RoundedCornerShape(Dimens.RadiusLarge))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(17.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DailyMixCard(
    mix: List<Song>,
    accent: Color,
    onPlay: () -> Unit,
    onRefresh: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(184.dp)
            .glassCard()
            .clip(RoundedCornerShape(Dimens.RadiusLarge))
            .clickable(onClick = onPlay),
    ) {
        // 强调色柔光层（弱化处理，只是淡淡一层）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.linearGradient(
                        listOf(
                            accent.copy(alpha = 0.26f),
                            accent.copy(alpha = 0.06f),
                            Color.Transparent,
                        )
                    )
                ),
        )
        Row(modifier = Modifier.fillMaxSize().padding(18.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "今日推荐",
                        style = MaterialTheme.typography.labelLarge,
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Daily Mix",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (mix.isEmpty()) "听几首歌，专属推荐就会出现"
                    else "为你精选 ${mix.size} 首 · 每天更新",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(accent),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.PlayArrow,
                            contentDescription = "播放今日推荐",
                            tint = Color.White,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Icon(
                        Icons.Rounded.Refresh,
                        contentDescription = "换一批",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(20.dp)
                            .clickable(onClick = onRefresh),
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            // 2×2 封面拼贴
            Box(modifier = Modifier.size(132.dp)) {
                val cells = mix.take(4)
                if (cells.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(Dimens.RadiusMedium))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(40.dp),
                        )
                    }
                } else {
                    val cell = 64.dp
                    val gap = 4.dp
                    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                        for (row in 0..1) {
                            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                for (col in 0..1) {
                                    val idx = row * 2 + col
                                    if (idx < cells.size) {
                                        AlbumArt(
                                            song = cells[idx],
                                            modifier = Modifier.size(cell),
                                            corner = 12.dp,
                                        )
                                    } else {
                                        Spacer(Modifier.size(cell))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    songs: List<Song>,
    tileWidth: androidx.compose.ui.unit.Dp,
    onPlay: (List<Song>, Int) -> Unit,
    onRefresh: (() -> Unit)? = null,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (onRefresh != null) {
                Icon(
                    Icons.Rounded.Refresh,
                    contentDescription = "换一批",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable(onClick = onRefresh),
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        if (songs.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(96.dp)
                    .glassCard()
                    .clip(RoundedCornerShape(Dimens.RadiusMedium)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "暂无内容，多听几首歌吧",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(end = 4.dp),
            ) {
                items(songs, key = { it.id }) { song ->
                    SongTile(
                        song = song,
                        width = tileWidth,
                        onClick = { onPlay(songs, songs.indexOf(song)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SongTile(song: Song, width: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    Column(modifier = Modifier.width(width).clickable(onClick = onClick)) {
        AlbumArt(
            song = song,
            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
            corner = Dimens.RadiusMedium,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = song.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = song.artist,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StatsCard(stats: Recommendations.Stats, accent: Color) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCard()
            .clip(RoundedCornerShape(Dimens.RadiusLarge))
            .padding(18.dp),
    ) {
        Text(
            text = "听歌足迹",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(16.dp))
        Row {
            StatItem("歌曲", stats.songCount.toString(), accent, Modifier.weight(1f))
            StatItem("专辑", stats.albumCount.toString(), accent, Modifier.weight(1f))
            StatItem("歌手", stats.artistCount.toString(), accent, Modifier.weight(1f))
            StatItem("播放", stats.playedCount.toString(), accent, Modifier.weight(1f))
        }
        Spacer(Modifier.height(16.dp))
        Row {
            StatItem("收藏", stats.favoriteCount.toString(), accent, Modifier.weight(1f))
            StatItem(
                "累计时长",
                if (stats.totalMinutes >= 60) "${stats.totalMinutes / 60}h ${stats.totalMinutes % 60}m"
                else "${stats.totalMinutes}m",
                accent,
                Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun StatItem(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineSmall.copy(
                fontFeatureSettings = TABULAR_NUM_FONT_FEATURE,
            ),
            fontWeight = FontWeight.Bold,
            color = accent,
            maxLines = 1,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PermissionInline(onRequestPermission: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .glassCard()
            .clip(RoundedCornerShape(Dimens.RadiusLarge))
            .clickable(onClick = onRequestPermission)
            .padding(20.dp),
    ) {
        Column {
            Text(
                text = "需要读取音乐库的权限",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "点此授权后，首页会按你的听歌习惯生成专属推荐。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LoadingInline() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(120.dp)
            .glassCard()
            .clip(RoundedCornerShape(Dimens.RadiusLarge)),
        contentAlignment = Alignment.Center,
    ) {
        Text("正在整理你的音乐...", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun EmptyInline() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(120.dp)
            .glassCard()
            .clip(RoundedCornerShape(Dimens.RadiusLarge)),
        contentAlignment = Alignment.Center,
    ) {
        Text("音乐库还是空的，先去放几首歌吧", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 首页 Navidrome/Subsonic 音乐库入口横幅：有多台服务器时显示，点某台进浏览器。 */
@Composable
private fun SubsonicHomeCard(servers: List<com.mucar.player.data.subsonic.SubsonicServer>, onClick: (Long) -> Unit) {
    val accent = LocalAccent.current.accent
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCard(shape = RoundedCornerShape(Dimens.RadiusLarge))
            .clip(RoundedCornerShape(Dimens.RadiusLarge))
            .clickable { onClick(servers.first().id) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Lan, contentDescription = null, tint = accent, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Navidrome 音乐库", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    "${servers.size} 台服务器 · 点此浏览专辑、整专辑播放",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        }
    }
}
