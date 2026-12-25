package com.mucar.player.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Thunderstorm
import androidx.compose.material.icons.rounded.Umbrella
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mucar.player.data.ContinueSession
import com.mucar.player.data.HomeSection
import com.mucar.player.data.HomeSectionStore
import com.mucar.player.data.HomeSections
import com.mucar.player.data.HomeSongAction
import com.mucar.player.data.HourForecast
import com.mucar.player.data.ListeningLog
import com.mucar.player.data.Recommendations
import com.mucar.player.data.SessionResume
import com.mucar.player.data.Song
import com.mucar.player.data.WeatherStore
import com.mucar.player.data.homeSongActions
import com.mucar.player.data.online.OnlineTrack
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

/** 封面长按菜单的动作回调打包，避免每个板块层层透传四个参数。 */
private class SongMenuActions(
    val favorites: Set<Long>,
    val onPlayNext: (Song) -> Unit,
    val onToggleFavorite: (Song) -> Unit,
    val onDownload: (Song) -> Unit,
)

/** 首页纵向块：固定块 + 可定制板块，统一成列表渲染（天气详情跳场景歌单靠下标定位）。 */
private sealed class HomeBlock(val key: String) {
    class Fixed(val name: String) : HomeBlock("fixed:$name")
    class Section(val section: HomeSection) : HomeBlock("section:${section.key}")
}

/**
 * 首页「发现」。
 *
 * 结构：问候（含天气，点开逐小时预报）→ 继续播放 → 分类行 → Navidrome 入口
 * → 可定制板块（今日推荐 / 场景歌单 / 本周听歌报告 / 专辑 / 艺人 / 最近 /
 * 最常 / 新发现 / 随便听听 / 听歌足迹，显隐与排序持久化，见 HomeSections）。
 * 下拉刷新重扫曲库 + 强制刷新天气；首次加载（无歌）显示骨架屏，
 * 已有内容时刷新不 blank 页面、只转下拉指示器。
 * 封面长按菜单：播放 / 下一首播放 / 收藏（与曲库长按一致）/ 在线曲目下载。
 *
 * 推荐数据由 ViewModel 在后台线程防抖计算并缓存为 StateFlow，本页只消费。
 * iOS27.2 黑白单色品牌，封面色只做氛围。
 * 无权限 / 加载中 / 空库时只显示问候 + 引导，不展示任何推荐与入口。
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    onOpenDiscover: (com.mucar.player.data.online.PluginCatalog.Entry?) -> Unit = {},
    onImportFavoritePlaylist: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    favorites: Set<Long> = emptySet(),
    onPlayNext: (Song) -> Unit = {},
    onToggleFavorite: (Song) -> Unit = {},
    onDownload: (Song) -> Unit = {},
    onPullRefresh: () -> Unit = {},
    weeklyReport: ListeningLog.Report = ListeningLog.Report(),
    onRequestPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // iOS27.2 单色品牌：首页品牌元素黑/白，封面色只做氛围（Daily Mix 柔光）
    val accent = MaterialTheme.colorScheme.onBackground
    val profile = LocalDeviceProfile.current
    val tileWidth = if (profile.isShortHeight || profile.isLandscape) 108.dp else 128.dp
    val dailyMix = recommendations.dailyMix
    val recent = recommendations.recent
    val menu = SongMenuActions(favorites, onPlayNext, onToggleFavorite, onDownload)

    // 板块配置：本地状态 + 立即持久化（按档案隔离，见 HomeSectionStore）
    var sectionEntries by remember { mutableStateOf(HomeSectionStore.load()) }
    var showCustomize by remember { mutableStateOf(false) }
    fun updateSections(next: List<HomeSections.Entry>) {
        sectionEntries = HomeSections.normalize(next)
        HomeSectionStore.save(sectionEntries)
    }

    // 下拉刷新顺带强制刷新问候天气（GreetingHeader 监听 tick）
    var weatherRefreshTick by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    val showContent = hasPermission && hasSongs
    val blocks: List<HomeBlock> = buildList {
        add(HomeBlock.Fixed("greeting"))
        when {
            !hasPermission -> {
                add(HomeBlock.Fixed("permission"))
                add(HomeBlock.Fixed("quickActions"))
            }
            loading && !hasSongs -> add(HomeBlock.Fixed("skeleton"))
            !hasSongs -> {
                add(HomeBlock.Fixed("empty"))
                add(HomeBlock.Fixed("quickActions"))
                add(HomeBlock.Fixed("discover"))
            }
            else -> {
                if (SessionResume.shouldShowContinue(continueSession != null, isPlaying)) {
                    add(HomeBlock.Fixed("continue"))
                }
                add(HomeBlock.Fixed("categories"))
                add(HomeBlock.Fixed("quickActions"))
                add(HomeBlock.Fixed("discover"))
                if (subsonicServers.isNotEmpty()) add(HomeBlock.Fixed("subsonic"))
                add(HomeBlock.Fixed("edit"))
                HomeSections.visibleSections(sectionEntries).forEach { section ->
                    // 无内容的板块不占位（与旧行为一致）；其余板块空态有占位文案
                    val hasBlockContent = when (section) {
                        HomeSection.SCENE -> recommendations.scene.songs.isNotEmpty()
                        HomeSection.RECENT_ALBUMS -> recommendations.recentAlbums.isNotEmpty()
                        HomeSection.TOP_ARTISTS -> recommendations.topArtists.isNotEmpty()
                        else -> true
                    }
                    if (hasBlockContent) add(HomeBlock.Section(section))
                }
            }
        }
    }

    // 天气详情「场景歌单」链接：板块在首页可见就滚过去，被隐藏/无内容就直接播放
    val onSceneLink: () -> Unit = {
        val idx = blocks.indexOfFirst {
            it is HomeBlock.Section && it.section == HomeSection.SCENE
        }
        if (idx >= 0) {
            scope.launch { listState.animateScrollToItem(idx) }
        } else if (recommendations.scene.songs.isNotEmpty()) {
            onPlay(recommendations.scene.songs, 0)
        }
    }

    PullToRefreshBox(
        isRefreshing = loading && hasSongs,
        onRefresh = {
            weatherRefreshTick++
            onPullRefresh()
        },
        modifier = modifier.fillMaxSize(),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .hyperOsTopSafe(),
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp,
            ),
        ) {
            items(blocks, key = { it.key }) { block ->
                when (block) {
                    is HomeBlock.Fixed -> when (block.name) {
                        "greeting" -> Column {
                            GreetingHeader(
                                onWeatherLoaded = onWeatherLoaded,
                                weatherEnabled = weatherEnabled,
                                refreshTick = weatherRefreshTick,
                                scene = recommendations.scene,
                                onSceneLink = onSceneLink,
                            )
                            Spacer(Modifier.height(20.dp))
                        }
                        "permission" -> PermissionInline(onRequestPermission)
                        "skeleton" -> SkeletonHome()
                        "empty" -> EmptyInline()
                        "continue" -> Column {
                            ContinueCard(
                                session = continueSession!!,
                                accent = accent,
                                onResume = onResume,
                            )
                            Spacer(Modifier.height(16.dp))
                        }
                        "categories" -> CategoryRows(
                            favoriteCount = favoriteCount,
                            onShuffle = onShuffleAll,
                            onFavorites = onOpenFavorites,
                            onRecentlyAdded = onOpenRecentlyAdded,
                            onPlaylists = onOpenPlaylists,
                        )
                        "subsonic" -> Column {
                            Spacer(Modifier.height(16.dp))
                            SubsonicHomeCard(
                                servers = subsonicServers,
                                onClick = { onOpenSubsonic(it) },
                            )
                        }
                        "quickActions" -> Column {
                            Spacer(Modifier.height(16.dp))
                            HomeQuickActions(
                                onImportFavoritePlaylist = onImportFavoritePlaylist,
                                onOpenDownloads = onOpenDownloads,
                            )
                        }
                        "discover" -> Column {
                            Spacer(Modifier.height(16.dp))
                            DiscoverHomeCard(onOpenDiscover = onOpenDiscover)
                        }
                        "edit" -> EditSectionsRow(onClick = { showCustomize = true })
                        else -> Unit
                    }
                    is HomeBlock.Section -> Column {
                        when (block.section) {
                            HomeSection.DAILY_MIX -> DailyMixCard(
                                mix = dailyMix,
                                accent = accent,
                                onPlay = { if (dailyMix.isNotEmpty()) onPlay(dailyMix, 0) },
                                onRefresh = onRefreshDailyMix,
                            )
                            HomeSection.SCENE -> SectionRow(
                                title = recommendations.scene.title,
                                subtitle = recommendations.scene.subtitle,
                                icon = when {
                                    "雨" in recommendations.scene.title -> Icons.Rounded.Umbrella
                                    "雪" in recommendations.scene.title -> Icons.Rounded.AcUnit
                                    "夜" in recommendations.scene.title -> Icons.Rounded.Schedule
                                    "多云" in recommendations.scene.title ||
                                        "雾" in recommendations.scene.title ->
                                        Icons.Rounded.Cloud
                                    else -> Icons.Rounded.WbSunny
                                },
                                accent = accent,
                                songs = recommendations.scene.songs,
                                tileWidth = tileWidth,
                                onPlay = onPlay,
                                menu = menu,
                            )
                            HomeSection.WEEKLY_REPORT -> WeeklyReportCard(
                                report = weeklyReport,
                                accent = accent,
                            )
                            HomeSection.RECENT_ALBUMS -> RecentAlbumsRow(
                                albums = recommendations.recentAlbums,
                                tileWidth = tileWidth,
                                onOpenAlbum = onOpenAlbum,
                            )
                            HomeSection.TOP_ARTISTS -> TopArtistsRow(
                                artists = recommendations.topArtists,
                                onOpenArtist = onOpenArtist,
                            )
                            HomeSection.RECENT -> RecentGrid(
                                songs = recent,
                                onPlay = onPlay,
                                menu = menu,
                            )
                            HomeSection.MOST_PLAYED -> SectionRow(
                                title = "最常播放", subtitle = "你的心头好",
                                icon = Icons.Rounded.Favorite, accent = accent,
                                songs = recommendations.mostPlayed,
                                tileWidth = tileWidth, onPlay = onPlay, menu = menu,
                            )
                            HomeSection.FRESH -> SectionRow(
                                title = "新发现", subtitle = "刚入库、还没听过",
                                icon = Icons.Rounded.AutoAwesome, accent = accent,
                                songs = recommendations.freshlyAdded,
                                tileWidth = tileWidth, onPlay = onPlay, menu = menu,
                            )
                            HomeSection.SURPRISE -> SectionRow(
                                title = "随便听听", subtitle = "每天换一批",
                                icon = Icons.Rounded.Shuffle, accent = accent,
                                songs = recommendations.surprise,
                                tileWidth = tileWidth, onPlay = onPlay, menu = menu,
                                onRefresh = onRefreshSurprise,
                            )
                            HomeSection.STATS -> StatsCard(
                                stats = recommendations.stats,
                                accent = accent,
                            )
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }
    }

    if (showCustomize && showContent) {
        CustomizeSectionsSheet(
            entries = sectionEntries,
            onToggle = { updateSections(HomeSections.toggled(sectionEntries, it)) },
            onMove = { from, to ->
                updateSections(HomeSections.moved(sectionEntries, from, to))
            },
            onReset = { updateSections(HomeSections.defaults()) },
            onDismiss = { showCustomize = false },
        )
    }
}

/** 板块编辑入口行：单色小字 + Tune 图标，不抢内容。 */
@Composable
private fun EditSectionsRow(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(top = 20.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "为你推荐",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f),
        )
        Icon(
            Icons.Rounded.Tune,
            contentDescription = "编辑首页板块",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = "编辑板块",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
private fun GreetingHeader(
    onWeatherLoaded: (Int, Int) -> Unit = { _, _ -> },
    weatherEnabled: Boolean = true,
    /** 下拉刷新计数：变化时强制刷新天气（绕过 1 小时缓存） */
    refreshTick: Int = 0,
    scene: Recommendations.ScenePlaylist = Recommendations.ScenePlaylist(),
    onSceneLink: () -> Unit = {},
) {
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
    var showWeatherDetail by remember { mutableStateOf(false) }
    LaunchedEffect(weatherEnabled, refreshTick) {
        if (!weatherEnabled) {
            weather = null
            return@LaunchedEffect
        }
        when {
            WeatherStore.hasPermission(context) ->
                weather = WeatherStore.load(context, force = refreshTick > 0) ?: weather
            refreshTick == 0 && !WeatherStore.permissionAsked() -> {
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { showWeatherDetail = true }
                    .padding(vertical = 2.dp, horizontal = 2.dp),
            ) {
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
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = "查看逐小时天气",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                    modifier = Modifier.size(14.dp),
                )
            }
            if (showWeatherDetail) {
                WeatherDetailSheet(
                    weather = w,
                    scene = scene,
                    onSceneLink = {
                        showWeatherDetail = false
                        onSceneLink()
                    },
                    onDismiss = { showWeatherDetail = false },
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
    menu: SongMenuActions,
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
                        menu = menu,
                    )
                }
            }
        }
    }
}

/**
 * 封面瓷砖：点按播放，长按弹菜单（播放 / 下一首播放 / 收藏，曲库长按同款；
 * 在线曲目另有下载到本地）。菜单动作集由 homeSongActions 纯逻辑决定。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SongTile(
    song: Song,
    width: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    menu: SongMenuActions,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember(song.id) { mutableStateOf(false) }
    val isFavorite = song.id in menu.favorites
    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .then(if (width > 0.dp) Modifier.width(width) else Modifier)
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = { menuOpen = true },
                ),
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
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            homeSongActions(isOnline = OnlineTrack.isOnline(song)).forEach { action ->
                val (label, icon) = when (action) {
                    HomeSongAction.PLAY -> "播放" to Icons.Rounded.PlayArrow
                    HomeSongAction.PLAY_NEXT -> "下一首播放" to Icons.Rounded.SkipNext
                    HomeSongAction.TOGGLE_FAVORITE ->
                        (if (isFavorite) "取消收藏" else "收藏") to
                            if (isFavorite) Icons.Rounded.Favorite
                            else Icons.Rounded.FavoriteBorder
                    HomeSongAction.DOWNLOAD -> "下载到本地" to Icons.Rounded.Download
                }
                DropdownMenuItem(
                    text = { Text(label) },
                    leadingIcon = {
                        Icon(
                            icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    onClick = {
                        menuOpen = false
                        when (action) {
                            HomeSongAction.PLAY -> onClick()
                            HomeSongAction.PLAY_NEXT -> menu.onPlayNext(song)
                            HomeSongAction.TOGGLE_FAVORITE -> menu.onToggleFavorite(song)
                            HomeSongAction.DOWNLOAD -> menu.onDownload(song)
                        }
                    },
                )
            }
        }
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

/**
 * 首页独立可见双入口：导入各平台收藏歌单 / 下载管理。
 * 不藏菜单、不依赖曲库有歌，空库与未授权时也显示。
 */
@Composable
private fun HomeQuickActions(
    onImportFavoritePlaylist: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        HomeQuickActionCard(
            icon = Icons.Rounded.PlaylistAdd,
            title = "导入收藏歌单",
            subtitle = "QQ/网易/酷狗等分享链接",
            onClick = onImportFavoritePlaylist,
            modifier = Modifier.weight(1f),
        )
        HomeQuickActionCard(
            icon = Icons.Rounded.CloudDownload,
            title = "下载管理",
            subtitle = "队列 / 暂停 / 已下载",
            onClick = onOpenDownloads,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun HomeQuickActionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .glassCard(shape = RoundedCornerShape(Dimens.RadiusLarge))
            .clip(RoundedCornerShape(Dimens.RadiusLarge))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Icon(
            icon,
            contentDescription = title,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(26.dp),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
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
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                modifier = Modifier.size(20.dp),
            )
        }
        if (!last) {
            Box(
                Modifier.fillMaxWidth().padding(start = 38.dp).height(0.5.dp)
                    .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.55f))
            )
        }
    }
}

/** 最近播放 3 列封面网格（Apple Music 资料库式），取前 6 首 */
@Composable
private fun RecentGrid(songs: List<Song>, onPlay: (List<Song>, Int) -> Unit, menu: SongMenuActions) {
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
                                menu = menu,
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
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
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

/**
 * 首次加载骨架屏（无歌时）：单色脉冲占位，形状与真实首页一致
 * （Daily Mix 大卡 → 封面横滑 → 列表行），加载完不跳版。
 */
@Composable
private fun SkeletonHome() {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val pulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "skeletonPulse",
    )
    val block = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    Column(modifier = Modifier.alpha(pulse)) {
        Box(
            Modifier.fillMaxWidth().height(184.dp)
                .clip(RoundedCornerShape(Dimens.RadiusLarge)).background(block),
        )
        Spacer(Modifier.height(28.dp))
        Box(
            Modifier.width(120.dp).height(22.dp)
                .clip(RoundedCornerShape(6.dp)).background(block),
        )
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            repeat(3) {
                Column(modifier = Modifier.weight(1f)) {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(1f)
                            .clip(RoundedCornerShape(Dimens.RadiusMedium)).background(block),
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(
                        Modifier.fillMaxWidth(0.8f).height(14.dp)
                            .clip(RoundedCornerShape(4.dp)).background(block),
                    )
                    Spacer(Modifier.height(6.dp))
                    Box(
                        Modifier.fillMaxWidth(0.5f).height(11.dp)
                            .clip(RoundedCornerShape(4.dp)).background(block),
                    )
                }
            }
        }
        Spacer(Modifier.height(28.dp))
        repeat(3) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(48.dp)
                        .clip(RoundedCornerShape(8.dp)).background(block),
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Box(
                        Modifier.fillMaxWidth(0.6f).height(15.dp)
                            .clip(RoundedCornerShape(4.dp)).background(block),
                    )
                    Spacer(Modifier.height(6.dp))
                    Box(
                        Modifier.fillMaxWidth(0.4f).height(11.dp)
                            .clip(RoundedCornerShape(4.dp)).background(block),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }
        Text(
            text = "正在整理你的音乐...",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 本周听歌报告卡：本周实际听歌时长 / 最常听歌手 / 连续听歌天数。
 * 数据来自 ListeningLog（实际出声累计）；本周还没听过显示引导文案，
 * 不拿曲库总时长冒充听歌时长。
 */
@Composable
private fun WeeklyReportCard(report: ListeningLog.Report, accent: Color) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .glassCard()
            .clip(RoundedCornerShape(Dimens.RadiusLarge))
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Rounded.BarChart,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "本周听歌报告",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (report.streakDays > 0) {
                Icon(
                    Icons.Rounded.LocalFireDepartment,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "连续 ${report.streakDays} 天",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        if (!report.hasData) {
            Text(
                text = "本周还没开始听歌。放一首喜欢的，这里会记下你的听歌时长、最常听的歌手和连续听歌天数。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Row {
                StatItem(
                    "本周听歌",
                    ListeningLog.formatDuration(report.weekMs),
                    accent,
                    Modifier.weight(1f),
                )
                StatItem(
                    "连续听歌",
                    "${report.streakDays} 天",
                    accent,
                    Modifier.weight(1f),
                )
                StatItem(
                    "本周活跃",
                    "${report.activeDaysThisWeek} 天",
                    accent,
                    Modifier.weight(1f),
                )
            }
            report.topArtist?.let { artist ->
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "本周最常听",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "$artist · ${ListeningLog.formatDuration(report.topArtistMs)}",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 首页板块编辑：开关显隐 + 上/下移排序，改动立即持久化并反映到首页。
 * 单色行 + 发丝分隔线，与分类行同一语言。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CustomizeSectionsSheet(
    entries: List<HomeSections.Entry>,
    onToggle: (HomeSection) -> Unit,
    onMove: (Int, Int) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "编辑首页板块",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "开关控制显示，箭头调整顺序，立即生效",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "恢复默认",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onReset)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            entries.forEachIndexed { index, entry ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = entry.section.label,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (entry.visible) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        Icons.Rounded.KeyboardArrowUp,
                        contentDescription = "上移${entry.section.label}",
                        tint = if (index == 0) {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .clickable(enabled = index > 0) { onMove(index, index - 1) }
                            .padding(2.dp),
                    )
                    Icon(
                        Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "下移${entry.section.label}",
                        tint = if (index == entries.lastIndex) {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .clickable(enabled = index < entries.lastIndex) {
                                onMove(index, index + 1)
                            }
                            .padding(2.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Switch(
                        checked = entry.visible,
                        onCheckedChange = { onToggle(entry.section) },
                    )
                }
                if (index != entries.lastIndex) {
                    Box(
                        Modifier.fillMaxWidth().height(0.5.dp)
                            .background(
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
                            ),
                    )
                }
            }
        }
    }
}

/**
 * 天气详情：当前天气 + Open-Meteo 逐小时预报（未来 24 小时横滑）
 * + 场景歌单链接（滚到首页场景板块；板块被隐藏时直接播放）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WeatherDetailSheet(
    weather: WeatherStore.Weather,
    scene: Recommendations.ScenePlaylist,
    onSceneLink: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var hourly by remember { mutableStateOf<List<HourForecast>?>(null) }
    LaunchedEffect(Unit) {
        hourly = WeatherStore.loadHourly(context)
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    weatherIcon(weather.code),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(34.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${weather.tempC}°" +
                            WeatherStore.conditionText(weather.code)
                                .takeIf { it.isNotEmpty() }
                                ?.let { " $it" }.orEmpty(),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = weather.city?.let { "$it · 逐小时预报" } ?: "逐小时预报",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            val hours = hourly
            when {
                hours == null -> Text(
                    text = "正在加载逐小时预报...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                hours.isEmpty() -> Text(
                    text = "暂无逐小时数据，检查网络后下拉首页刷新再试。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(hours, key = { "${it.dayOffset}-${it.hourLabel}" }) { hour ->
                        Column(
                            modifier = Modifier
                                .width(58.dp)
                                .clip(RoundedCornerShape(Dimens.RadiusMedium))
                                .background(
                                    if (hour.isNow) {
                                        MaterialTheme.colorScheme.onSurface
                                            .copy(alpha = 0.10f)
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                            .copy(alpha = 0.04f)
                                    },
                                )
                                .padding(vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = when {
                                    hour.isNow -> "现在"
                                    hour.dayOffset > 0 && hour.hourLabel == "00:00" -> "明天"
                                    else -> hour.hourLabel
                                },
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (hour.isNow) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.Normal
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                            Spacer(Modifier.height(6.dp))
                            Icon(
                                weatherIcon(hour.code),
                                contentDescription = WeatherStore
                                    .conditionText(hour.code).ifEmpty { null },
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "${hour.tempC}°",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontFeatureSettings = TABULAR_NUM_FONT_FEATURE,
                                ),
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = hour.precipProb?.let { "$it%" } ?: " ",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFeatureSettings = TABULAR_NUM_FONT_FEATURE,
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            if (scene.songs.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Dimens.RadiusLarge))
                        .background(MaterialTheme.colorScheme.onSurface)
                        .clickable(onClick = onSceneLink)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "场景歌单 · ${scene.title}",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.surface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = scene.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}
