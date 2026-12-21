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
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Thunderstorm
import androidx.compose.material.icons.rounded.Umbrella
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mucar.player.data.ContinueSession
import com.mucar.player.data.Recommendations
import com.mucar.player.data.SessionResume
import com.mucar.player.data.Song
import com.mucar.player.data.WeatherStore
import com.mucar.player.ui.hig.GlassStyle.glassCard
import com.mucar.player.ui.theme.Dimens
import com.mucar.player.ui.theme.MToken
import com.mucar.player.ui.theme.LocalDeviceProfile
import com.mucar.player.ui.theme.TABULAR_NUM_FONT_FEATURE
import com.mucar.player.ui.theme.hyperOsTopSafe
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 首页「发现」。
 *
 * 结构：问候（含天气）→ 继续播放 → 分类行（随机播放 / 我喜欢的 / 最近添加 / 歌单）
 * → Navidrome 入口 → 今日推荐 → 最近播放网格 → 最常播放 / 新发现 / 随便听听 → 听歌足迹。
 *
 * 推荐数据由 ViewModel 在后台线程防抖计算并缓存为 StateFlow，本页只消费，
 * 避免切歌交接帧在主线程重算推荐造成顿一下。iOS27.2 黑白单色品牌，封面色只做氛围。
 * 无权限 / 加载中 / 空库时只显示问候 + 引导，不展示任何推荐与入口。
 */
@Composable
fun HomeScreen(
    recommendations: Recommendations.HomeRecommendations,
    favoriteCount: Int,
    continueSession: ContinueSession?,
    isPlaying: Boolean,
    hasSongs: Boolean,
    hasPermission: Boolean,
    loading: Boolean,
    onPlay: (List<Song>, Int) -> Unit,
    onShuffleAll: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenRecentlyAdded: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onResume: () -> Unit,
    onRefreshDailyMix: () -> Unit,
    onRefreshSurprise: () -> Unit,
    onOpenAlbum: (Long) -> Unit = {},
    onOpenArtist: (String) -> Unit = {},
    onWeatherLoaded: (Int, Int) -> Unit = { _, _ -> },
    weatherEnabled: Boolean = true,
    subsonicServers: List<com.mucar.player.data.subsonic.SubsonicServer> = emptyList(),
    onOpenSubsonic: (Long) -> Unit = { _ -> },
    onRequestPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // iOS27.2 单色品牌：首页品牌元素黑/白，封面色只做氛围（Daily Mix 柔光）
    val accent = MaterialTheme.colorScheme.onBackground
    val profile = LocalDeviceProfile.current
    val tileWidth = if (profile.isShortHeight || profile.isLandscape) 108.dp else 128.dp
    val dailyMix = recommendations.dailyMix
    val recent = recommendations.recent

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .hyperOsTopSafe(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
    ) {
        item { GreetingHeader(onWeatherLoaded = onWeatherLoaded, weatherEnabled = weatherEnabled) }
        item { Spacer(Modifier.height(20.dp)) }

        if (!hasPermission) {
            item { PermissionInline(onRequestPermission) }
        } else if (loading) {
            item { LoadingInline() }
        } else if (!hasSongs) {
            item { EmptyInline() }
        } else {
            if (SessionResume.shouldShowContinue(continueSession != null, isPlaying)) {
                item {
                    ContinueCard(session = continueSession!!, accent = accent, onResume = onResume)
                }
                item { Spacer(Modifier.height(16.dp)) }
            }

            item {
                CategoryRows(
                    favoriteCount = favoriteCount,
                    onShuffle = onShuffleAll,
                    onFavorites = onOpenFavorites,
                    onRecentlyAdded = onOpenRecentlyAdded,
                    onPlaylists = onOpenPlaylists,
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
            }
            item { Spacer(Modifier.height(24.dp)) }

            item {
                DailyMixCard(
                    mix = dailyMix,
                    accent = accent,
                    onPlay = { if (dailyMix.isNotEmpty()) onPlay(dailyMix, 0) },
                    onRefresh = onRefreshDailyMix,
                )
            }
            item { Spacer(Modifier.height(28.dp)) }

            // 场景歌单：天气 + 时段（无天气数据时纯时段），口味分同 Daily Mix
            if (recommendations.scene.songs.isNotEmpty()) {
                item {
                    SectionRow(
                        title = recommendations.scene.title,
                        subtitle = recommendations.scene.subtitle,
                        icon = when {
                            "雨" in recommendations.scene.title -> Icons.Rounded.Umbrella
                            "雪" in recommendations.scene.title -> Icons.Rounded.AcUnit
                            "夜" in recommendations.scene.title -> Icons.Rounded.Schedule
                            "多云" in recommendations.scene.title || "雾" in recommendations.scene.title ->
                                Icons.Rounded.Cloud
                            else -> Icons.Rounded.WbSunny
                        }, accent = accent,
                        songs = recommendations.scene.songs, tileWidth = tileWidth, onPlay = onPlay,
                    )
                }
                item { Spacer(Modifier.height(24.dp)) }
            }

            if (recommendations.recentAlbums.isNotEmpty()) {
                item {
                    RecentAlbumsRow(
                        albums = recommendations.recentAlbums,
                        tileWidth = tileWidth,
                        onOpenAlbum = onOpenAlbum,
                    )
                }
                item { Spacer(Modifier.height(24.dp)) }
            }

            if (recommendations.topArtists.isNotEmpty()) {
                item {
                    TopArtistsRow(
                        artists = recommendations.topArtists,
                        onOpenArtist = onOpenArtist,
                    )
                }
                item { Spacer(Modifier.height(24.dp)) }
            }

            item { RecentGrid(songs = recent, onPlay = onPlay) }
            item { Spacer(Modifier.height(24.dp)) }

            item {
                SectionRow(
                    title = "最常播放", subtitle = "你的心头好",
                    icon = Icons.Rounded.Favorite, accent = accent,
                    songs = recommendations.mostPlayed, tileWidth = tileWidth, onPlay = onPlay,
                )
            }
            item { Spacer(Modifier.height(24.dp)) }

            item {
                SectionRow(
                    title = "新发现", subtitle = "刚入库、还没听过",
                    icon = Icons.Rounded.AutoAwesome, accent = accent,
                    songs = recommendations.freshlyAdded, tileWidth = tileWidth, onPlay = onPlay,
                )
            }
            item { Spacer(Modifier.height(24.dp)) }

            item {
                SectionRow(
                    title = "随便听听", subtitle = "每天换一批",
                    icon = Icons.Rounded.Shuffle, accent = accent,
                    songs = recommendations.surprise, tileWidth = tileWidth, onPlay = onPlay,
                    onRefresh = onRefreshSurprise,
                )
            }
            item { Spacer(Modifier.height(28.dp)) }

            item { StatsCard(stats = recommendations.stats, accent = accent) }
        }
    }
}

/** 继续播放卡：上次会话的歌曲 / 进度 / 队列，一键从原进度恢复；播放中隐藏。 */
@Composable
private fun ContinueCard(session: ContinueSession, accent: Color, onResume: () -> Unit) {
    val song = session.song
    val fraction = if (song.durationMs > 0L) {
        (session.positionMs.toFloat() / song.durationMs).coerceIn(0f, 1f)
    } else 0f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassCard()
            .clip(RoundedCornerShape(Dimens.RadiusLarge))
            .clickable(onClick = onResume)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AlbumArt(song = song, modifier = Modifier.size(56.dp), corner = 12.dp)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "继续播放",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = song.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${song.artist} · ${formatClock(session.positionMs)} / ${formatClock(song.durationMs)}" +
                    " · 队列第 ${session.index + 1}/${session.queueSize} 首",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accent.copy(alpha = 0.18f)),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(3.dp)
                        .background(accent),
                )
            }
        }
        Spacer(Modifier.width(14.dp))
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(accent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.PlayArrow,
                contentDescription = "继续播放",
                tint = MaterialTheme.colorScheme.background,
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

private fun formatClock(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L).toInt()
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val sec = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

@Composable
private fun GreetingHeader(onWeatherLoaded: (Int, Int) -> Unit = { _, _ -> }, weatherEnabled: Boolean = true) {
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
    // 问候天气：先显示缓存（离线也有上次的），再后台刷新；无权限只问一次，拒绝就只有问候
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var weather by remember(weatherEnabled) {
        mutableStateOf(if (weatherEnabled) WeatherStore.cached() else null)
    }
    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) scope.launch { weather = WeatherStore.load(context) ?: weather }
    }
    // 天气一到就回填 ViewModel，场景歌单随之按天气重算
    LaunchedEffect(weather?.code, weather?.tempC) {
        weather?.let { onWeatherLoaded(it.code, it.tempC) }
    }
    LaunchedEffect(weatherEnabled) {
        if (!weatherEnabled) {
            weather = null
            return@LaunchedEffect
        }
        when {
            WeatherStore.hasPermission(context) ->
                weather = WeatherStore.load(context) ?: weather
            !WeatherStore.permissionAsked() -> {
                WeatherStore.markPermissionAsked()
                locationLauncher.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
        }
    }
    Column {
        Text(
            text = greeting,
            style = MaterialTheme.typography.headlineLarge.copy(fontSize = MToken.Display),
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = dateText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        weather?.let { w ->
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    weatherIcon(w.code),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = buildString {
                        append("${w.tempC}°")
                        val cond = WeatherStore.conditionText(w.code)
                        if (cond.isNotEmpty()) append(" $cond")
                        w.city?.let { append(" · $it") }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** WMO weather code → 单色图标（与问候区灰字同色，不抢封面）。 */
private fun weatherIcon(code: Int): ImageVector = when (code) {
    0, 1 -> Icons.Rounded.WbSunny
    2, 3, 45, 48 -> Icons.Rounded.Cloud
    51, 53, 55, 56, 57 -> Icons.Rounded.WaterDrop
    61, 63, 65, 66, 67, 80, 81, 82 -> Icons.Rounded.Umbrella
    71, 73, 75, 77, 85, 86 -> Icons.Rounded.AcUnit
    95, 96, 99 -> Icons.Rounded.Thunderstorm
    else -> Icons.Rounded.Cloud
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
                            accent.copy(alpha = 0.10f),
                            accent.copy(alpha = 0.03f),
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
                            tint = MaterialTheme.colorScheme.background,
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
private fun SongTile(
    song: Song,
    width: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .then(if (width > 0.dp) Modifier.width(width) else Modifier)
            .clickable(onClick = onClick)
    ) {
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
                "曲库总时长",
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

/** iOS 27.2 单色分类行：黑/白图标+文字+计数/箭头，内缩发丝分隔线，无卡片 */
@Composable
private fun CategoryRows(
    favoriteCount: Int,
    onShuffle: () -> Unit,
    onFavorites: () -> Unit,
    onRecentlyAdded: () -> Unit,
    onPlaylists: () -> Unit,
) {
    val mono = MaterialTheme.colorScheme.onBackground
    Column {
        CategoryRow(Icons.Rounded.Shuffle, "随机播放", mono, onShuffle)
        CategoryRow(Icons.Rounded.Favorite, "我喜欢的", mono, onFavorites, count = favoriteCount)
        CategoryRow(Icons.Rounded.Schedule, "最近添加", mono, onRecentlyAdded)
        CategoryRow(Icons.Rounded.QueueMusic, "歌单", mono, onPlaylists, last = true)
    }
}

@Composable
private fun CategoryRow(
    icon: ImageVector,
    label: String,
    mono: Color,
    onClick: () -> Unit,
    count: Int? = null,
    last: Boolean = false,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
                .padding(vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = mono, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(14.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = mono,
                modifier = Modifier.weight(1f),
            )
            if (count != null) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFeatureSettings = TABULAR_NUM_FONT_FEATURE,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
            }
            Icon(
                Icons.Rounded.ChevronRight, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.size(20.dp),
            )
        }
        if (!last) {
            Box(
                Modifier.fillMaxWidth().padding(start = 38.dp).height(0.5.dp)
                    .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
            )
        }
    }
}

/** 最近播放 3 列封面网格（Apple Music 资料库式），取前 6 首 */
@Composable
private fun RecentGrid(songs: List<Song>, onPlay: (List<Song>, Int) -> Unit) {
    Column {
        Text(
            text = "最近播放",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(12.dp))
        if (songs.isEmpty()) {
            Text(
                "暂无内容，多听几首歌吧",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            val shown = songs.take(6)
            for (rowStart in shown.indices step 3) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    for (col in 0 until 3) {
                        val idx = rowStart + col
                        if (idx < shown.size) {
                            SongTile(
                                song = shown[idx],
                                width = 0.dp,
                                onClick = { onPlay(songs, idx) },
                                modifier = Modifier.weight(1f),
                            )
                        } else {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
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
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCard()
            .clip(RoundedCornerShape(Dimens.RadiusLarge))
            .padding(20.dp),
    ) {
        Text(
            text = "音乐库还是空的",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "把音乐文件放进手机后，到曲库页重新扫描；也可以在设置里添加 Navidrome 服务器直连 NAS 音乐库。入库后这里会生成专属推荐。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 首页 Navidrome/Subsonic 入口：一台直达，多台展开选择（不再默认进第一台）。 */
@Composable
private fun SubsonicHomeCard(servers: List<com.mucar.player.data.subsonic.SubsonicServer>, onClick: (Long) -> Unit) {
    val accent = MaterialTheme.colorScheme.onBackground
    var expanded by remember { mutableStateOf(false) }
    val multi = servers.size > 1
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCard(shape = RoundedCornerShape(Dimens.RadiusLarge))
            .clip(RoundedCornerShape(Dimens.RadiusLarge))
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { if (multi) expanded = !expanded else onClick(servers.first().id) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Lan, contentDescription = null, tint = accent, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Navidrome 音乐库", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    if (multi) "${servers.size} 台服务器 · 点此选择要浏览的一台"
                    else "${servers.first().name} · 点此浏览专辑、整专辑播放",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                if (multi && expanded) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight,
                contentDescription = if (multi) "选择服务器" else null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
        }
        if (multi && expanded) {
            Spacer(Modifier.height(8.dp))
            servers.forEach { server ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onClick(server.id) }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            server.name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            server.baseUrl,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}


/** 最近添加专辑横滑：点进曲库该专辑筛选（艺人页同款筛选机制）。 */
@Composable
private fun RecentAlbumsRow(
    albums: List<com.mucar.player.data.AlbumGroup>,
    tileWidth: androidx.compose.ui.unit.Dp,
    onOpenAlbum: (Long) -> Unit,
) {
    Column {
        Text(
            text = "最近添加的专辑",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(12.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(end = 4.dp),
        ) {
            items(albums, key = { it.albumId }) { album ->
                Column(
                    modifier = Modifier.width(tileWidth)
                        .clickable { onOpenAlbum(album.albumId) },
                ) {
                    AlbumArt(
                        song = album.coverSong,
                        modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                        corner = Dimens.RadiusMedium,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = album.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${album.artist} · ${album.songs.size} 首",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 常听艺人横滑：圆形封面 + 播放次数，点进曲库艺人页。单色文字，不抢封面。 */
@Composable
private fun TopArtistsRow(
    artists: List<Recommendations.TopArtist>,
    onOpenArtist: (String) -> Unit,
) {
    Column {
        Text(
            text = "常听艺人",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(12.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(end = 4.dp),
        ) {
            items(artists, key = { it.name }) { artist ->
                Column(
                    modifier = Modifier.width(84.dp)
                        .clickable { onOpenArtist(artist.name) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AlbumArt(
                        song = artist.coverSong,
                        modifier = Modifier.size(72.dp),
                        corner = 36.dp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = artist.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (artist.playCount > 0) "播放 ${artist.playCount} 次"
                        else "${artist.songCount} 首歌",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
