package com.mucar.player.ui

import com.mucar.player.addOnlineResultsToPlaylist
import com.mucar.player.addSubsonicServer
import com.mucar.player.addToPlaylist
import com.mucar.player.browseSubsonic
import com.mucar.player.cancelSleepTimer
import com.mucar.player.scanLibraryHealth
import com.mucar.player.batchFillMissing
import com.mucar.player.cancelLibraryHealthScan
import com.mucar.player.cancelBatchFill
import com.mucar.player.createPlaylist
import com.mucar.player.cycleRepeat
import com.mucar.player.deletePlaylist
import com.mucar.player.dismissOnlineMatch
import com.mucar.player.importPlaylist
import com.mucar.player.jumpTo
import com.mucar.player.loadComments
import com.mucar.player.loadLyrics
import com.mucar.player.reloadLyricsForCurrent
import com.mucar.player.loadMoreComments
import com.mucar.player.loadSongs
import com.mucar.player.lyricsStatus
import com.mucar.player.matchOnline
import com.mucar.player.next
import com.mucar.player.nudgeLyricOffset
import com.mucar.player.play
import com.mucar.player.playExternal
import com.mucar.player.playAllShuffled
import com.mucar.player.resumeLastSession
import com.mucar.player.playNext
import com.mucar.player.playOnlineResults
import com.mucar.player.playSubsonicSong
import com.mucar.player.searchSubsonic
import com.mucar.player.searchNavidromeAll
import com.mucar.player.previous
import com.mucar.player.refreshComments
import com.mucar.player.refreshLibrary
import com.mucar.player.recordSearch
import com.mucar.player.removePlayHistory
import com.mucar.player.clearPlayHistory
import com.mucar.player.removeSearchHistory
import com.mucar.player.clearSearchHistory
import com.mucar.player.refreshSongMetadata
import com.mucar.player.rematchOnline
import com.mucar.player.removeSubsonicServer
import com.mucar.player.resetLyricOffset
import com.mucar.player.retryCommentsWithQuery
import com.mucar.player.seekTo
import com.mucar.player.selectPreset
import com.mucar.player.deleteCustomEffect
import com.mucar.player.exportEffectJson
import com.mucar.player.importEffectProfiles
import com.mucar.player.saveCustomEffect
import com.mucar.player.setEffectCustom
import com.mucar.player.setEqBand
import com.mucar.player.setNormalizationEnabled
import com.mucar.player.setDynamicColor
import com.mucar.player.setEffectsEnabled
import com.mucar.player.setBassMaxEnabled
import com.mucar.player.setFavOnly
import com.mucar.player.setFloatingLyrics
import com.mucar.player.setLyricsColor
import com.mucar.player.setRestoreLastSession
import com.mucar.player.setSortMode
import com.mucar.player.setPlaylistSortMode
import com.mucar.player.setSubsonicPageSize
import com.mucar.player.startSleepTimer
import com.mucar.player.setSleepWaitTrackEnd
import com.mucar.player.setAllowSimultaneousPlay
import com.mucar.player.setCellularPlayAllowed
import com.mucar.player.setCellularDownloadAllowed
import com.mucar.player.testSubsonicServer
import com.mucar.player.toggleFavorite
import com.mucar.player.togglePlay
import com.mucar.player.toggleShuffle
import com.mucar.player.toggleSubsonicServer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mucar.player.MainViewModel
import com.mucar.player.data.Song
import com.mucar.player.ui.glass.AmbientBackdrop
import com.mucar.player.ui.glass.ProgressiveBottomScrim
import com.mucar.player.ui.glass.ProvideLiquidGlass
import com.mucar.player.ui.hig.GlassStyle.glassBar
import com.mucar.player.ui.hig.GlassStyle.glassCircle
import com.mucar.player.ui.theme.Dimens
import com.mucar.player.ui.theme.LocalAccent
import com.mucar.player.ui.theme.LocalIsDarkTheme
import com.mucar.player.ui.theme.MToken
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.mucar.player.ui.theme.LocalDeviceProfile
import com.mucar.player.ui.theme.rememberDeviceProfile

private enum class Route { Home, Search, Library, Player, Effects, Settings, SubsonicBrowse, Discover }

private fun audioPermission(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

private fun hasAudioPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, audioPermission()) == PackageManager.PERMISSION_GRANTED

@Composable
fun AppRoot(vm: MainViewModel = viewModel()) {
    val context = LocalContext.current
    // 下载统一走队列（并发/暂停/重试/持久化，管理页在设置 → 网络与存储 → 下载管理）
    val downloadTasks by com.mucar.player.data.online.DownloadQueueManager.tasks
        .collectAsStateWithLifecycle()
    val downloadingIds = remember(downloadTasks) {
        mutableStateOf(
            downloadTasks.filter { it.isActive }.map { it.key }.toSet(),
        )
    }
    LaunchedEffect(Unit) {
        com.mucar.player.data.online.DownloadQueueManager.restore(context)
        com.mucar.player.data.online.DownloadQueueManager.onTaskFinished =
            { task, ok, note ->
                android.widget.Toast.makeText(
                    context, note + "：" + task.title,
                    if (ok) android.widget.Toast.LENGTH_SHORT
                    else android.widget.Toast.LENGTH_LONG,
                ).show()
                if (ok) vm.refreshLibrary()
            }
    }
    fun startDownloadOnline(
        r: com.mucar.player.data.online.OnlineSearch.Result,
        quality: String,
    ) {
        val added = com.mucar.player.data.online.DownloadQueueManager.enqueue(
            context,
            com.mucar.player.data.online.OnlineDownloader.DownloadJob(
                title = r.title, artist = r.artist, album = r.album,
                durationMs = r.durationMs, sourceLabel = r.sourceLabel,
                coverUrl = r.coverUrl, source = r, quality = quality,
            ),
        )
        val waitingCellular = added &&
            com.mucar.player.data.CellularNetwork.isDownloadBlocked(context)
        android.widget.Toast.makeText(
            context,
            when {
                waitingCellular -> "已加入下载队列：" + r.title + "（" +
                    com.mucar.player.data.CellularPolicy
                        .DOWNLOAD_WAITING_MESSAGE + "）"
                added -> "已加入下载队列：" + r.title +
                    "（设置 → 网络与存储 → 下载管理看进度）"
                else -> "正在下载/排队中：" + r.title
            },
            if (waitingCellular) android.widget.Toast.LENGTH_LONG
            else android.widget.Toast.LENGTH_SHORT,
        ).show()
    }

    // 下载前选音质：默认档来自设置，弹窗里可临时改这一首
    var pendingDownload by remember {
        mutableStateOf<com.mucar.player.data.online.OnlineSearch.Result?>(null)
    }
    fun downloadOnline(r: com.mucar.player.data.online.OnlineSearch.Result) {
        pendingDownload = r
    }
    pendingDownload?.let { r ->
        val declared = remember(r) {
            com.mucar.player.data.online.PluginStore.all()
                .filter { it.enabled }
                .flatMap { it.qualitys.values }
        }
        val tiers = com.mucar.player.data.online.DownloadQuality.available(declared)
        var selected by remember(r) {
            mutableStateOf(
                com.mucar.player.data.online.DownloadQuality.normalize(
                    com.mucar.player.data.Prefs.downloadQuality,
                ),
            )
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingDownload = null },
            title = { Text("下载音质") },
            text = {
                androidx.compose.foundation.layout.Column {
                    Text(
                        r.title + " · 解析失败自动降档",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    tiers.forEach { tier ->
                        androidx.compose.foundation.layout.Row(
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            modifier = androidx.compose.ui.Modifier
                                .fillMaxWidth()
                                .clickable { selected = tier }
                                .padding(vertical = 6.dp),
                        ) {
                            androidx.compose.material3.RadioButton(
                                selected = selected == tier,
                                onClick = { selected = tier },
                            )
                            Text(
                                com.mucar.player.data.online.DownloadQuality.label(tier) +
                                    if (tier == com.mucar.player.data.online.DownloadQuality
                                            .normalize(com.mucar.player.data.Prefs.downloadQuality)
                                    ) "（默认）" else "",
                            )
                        }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    pendingDownload = null
                    startDownloadOnline(r, selected)
                }) { Text("下载") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { pendingDownload = null }) {
                    Text("取消")
                }
            },
        )
    }

    var hasPermission by remember { mutableStateOf(hasAudioPermission(context)) }
    var query by remember { mutableStateOf("") }
    var route by remember { mutableStateOf(Route.Home) }
    // 刷新率投票（小米 15 120Hz LTPO）：列表/滚动页投最高，播放页等静态页投 60 省电
    LaunchedEffect(route) {
        val highRefresh = route == Route.Home || route == Route.Library ||
            route == Route.Search || route == Route.Discover || route == Route.SubsonicBrowse
        context.applyRefreshRateVote(highRefresh)
    }
    var discoverInitialEntry by remember {
        mutableStateOf<com.mucar.player.data.online.PluginCatalog.Entry?>(null)
    }
    var discoverInitialTab by remember { mutableIntStateOf(0) }
    var discoverInitialTabTick by remember { mutableIntStateOf(0) }
    var settingsInitialPage by remember { mutableStateOf<SettingsPage?>(null) }
    var settingsInitialPageTick by remember { mutableIntStateOf(0) }
    // iOS 26+：滚动时标签栏收起，迷你条与搜索合并成一行；回滚/到顶展开
    var dockCollapsed by remember { mutableStateOf(false) }
    val dockScrollConnection = remember {
        object : NestedScrollConnection {
            private var accumulated = 0f
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) {
                    accumulated += available.y
                    when {
                        accumulated < -140f -> { dockCollapsed = true; accumulated = 0f }
                        accumulated > 90f -> { dockCollapsed = false; accumulated = 0f }
                    }
                }
                return Offset.Zero
            }
        }
    }
    /** 从播放页/覆盖页返回时应回到的主 tab（首页或曲库） */
    var mainTab by remember { mutableStateOf(Route.Home) }
    var overlayReturn by remember { mutableStateOf(Route.Home) }
    // 音效页可从曲库/播放页/设置进入，返回目标单独记，避免覆盖设置页自己的返回目标
    var effectsReturn by remember { mutableStateOf(Route.Home) }
    // 播放页可从首页/曲库/搜索展开，返回目标单独记；mainTab 只记首页/曲库，
    // 否则搜索页把 mainTab 覆盖成 Search 后，系统返回会回到搜索页自己、退不出去
    var playerReturn by remember { mutableStateOf(Route.Home) }
    // 搜索/发现可从多个 tab 进入，返回目标单独记（从哪进回哪）
    var searchReturn by remember { mutableStateOf(Route.Home) }
    var discoverReturn by remember { mutableStateOf(Route.Home) }
    // 设置普通入口（底栏/曲库/播放页）每次重置到设置根页；直达入口走 initialPage
    var settingsResetTick by remember { mutableIntStateOf(0) }
    var showQueue by remember { mutableStateOf(false) }
    var detailSong by remember { mutableStateOf<com.mucar.player.data.Song?>(null) }
    // Navidrome 浏览器：服务器 id + 层级 path + 当前条目 + 加载态
    var sbBrowseServerId by remember { mutableStateOf(0L) }
    var sbBrowsePath by remember { mutableStateOf("") }
    var sbBrowseEntries by remember { mutableStateOf<List<com.mucar.player.data.subsonic.SubsonicEntry>>(emptyList()) }
    var sbBrowseLoading by remember { mutableStateOf(false) }
    var sbBrowseError by remember { mutableStateOf("") }
    var sbBrowseOffset by remember { mutableStateOf(0) }
    var sbBrowsePageSize by remember { mutableStateOf(100) }
    var sbBrowseHasMore by remember { mutableStateOf(false) }
    var sbBrowseReqId by remember { mutableIntStateOf(0) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        if (granted) vm.loadSongs()
    }

    val playlistLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            }.getOrNull() ?: "导入歌单.m3u"
            if (name.endsWith(".m3u", ignoreCase = true) || name.endsWith(".m3u8", ignoreCase = true)) {
                vm.importPlaylist(uri, name)
            } else {
                android.widget.Toast.makeText(context, "请选择 .m3u 或 .m3u8 文件", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(hasPermission) {
        if (hasPermission) vm.loadSongs()
    }
    // 外部打开音频（VIEW intent，含 m4b）：收到就播
    val externalPending by com.mucar.player.data.ExternalOpenBus.pending
        .collectAsStateWithLifecycle()
    LaunchedEffect(externalPending) {
        val req = externalPending ?: return@LaunchedEffect
        com.mucar.player.data.ExternalOpenBus.consume()
        requestNotificationPermission(context) { perm ->
            notificationLauncher.launch(perm)
        }
        vm.playExternal(req.uri, req.mimeType)
    }

    val songs by vm.songs.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val current by vm.currentSong.collectAsStateWithLifecycle()
    val isPlaying by vm.isPlaying.collectAsStateWithLifecycle()
    val position by vm.position.collectAsStateWithLifecycle()
    val duration by vm.duration.collectAsStateWithLifecycle()
    val shuffle by vm.shuffle.collectAsStateWithLifecycle()
    val repeatMode by vm.repeatMode.collectAsStateWithLifecycle()
    val effectState by vm.effectState.collectAsStateWithLifecycle()
    val customEffectProfiles by vm.customEffectProfiles.collectAsStateWithLifecycle()
    val favorites by vm.favorites.collectAsStateWithLifecycle()
    val onlineSongs by vm.onlineSongs.collectAsStateWithLifecycle()
    val favOnly by vm.favOnly.collectAsStateWithLifecycle()
    val sortMode by vm.sortMode.collectAsStateWithLifecycle()
    val playlistSortMode by vm.playlistSortMode.collectAsStateWithLifecycle()
    val queue by vm.queue.collectAsStateWithLifecycle()
    val currentIndex by vm.currentIndex.collectAsStateWithLifecycle()
    val lyrics by vm.lyrics.collectAsStateWithLifecycle()
    val lyricOffset by vm.lyricOffset.collectAsStateWithLifecycle()
    val sleepRemainSec by vm.sleepRemainSec.collectAsStateWithLifecycle()
    val dynamicColor by vm.dynamicColor.collectAsStateWithLifecycle()
    val lyricsColor by vm.lyricsColor.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val playlistImportStatus by vm.playlistImportStatus.collectAsStateWithLifecycle()
    val playCounts by vm.playCounts.collectAsStateWithLifecycle()
    val recentIds by vm.recentIds.collectAsStateWithLifecycle()
    val searchHistory by vm.searchHistory.collectAsStateWithLifecycle()
    val playHistory by vm.playHistory.collectAsStateWithLifecycle()
    val floatingLyrics by vm.floatingLyrics.collectAsStateWithLifecycle()
    val focusNotification by vm.focusNotification.collectAsStateWithLifecycle()
    val showLyricTranslation by vm.showLyricTranslation.collectAsStateWithLifecycle()
    val lyricInNotification by vm.lyricInNotification.collectAsStateWithLifecycle()
    val lyricReplaceArtist by vm.lyricReplaceArtist.collectAsStateWithLifecycle()
    val lyricToBluetooth by vm.lyricToBluetooth.collectAsStateWithLifecycle()
    val lyricLockscreenPriorityOnBluetooth by vm.lyricLockscreenPriorityOnBluetooth.collectAsStateWithLifecycle()
    val restoreLastSession by vm.restoreLastSession.collectAsStateWithLifecycle()
    val crossfadeSeconds by vm.crossfadeSeconds.collectAsStateWithLifecycle()
    val transitionMode by vm.transitionMode.collectAsStateWithLifecycle()
    val albumGapless by vm.albumGapless.collectAsStateWithLifecycle()
    val autoMix by vm.autoMix.collectAsStateWithLifecycle()
    val autoMixStrength by vm.autoMixStrength.collectAsStateWithLifecycle()
    val weatherEnabled by vm.weatherEnabled.collectAsStateWithLifecycle()
    val sleepTimerDefault by vm.sleepTimerDefault.collectAsStateWithLifecycle()
    val sleepWaitTrackEnd by vm.sleepWaitTrackEnd.collectAsStateWithLifecycle()
    val sleepWaitPending by vm.sleepWaitPending.collectAsStateWithLifecycle()
    val allowSimultaneousPlay by vm.allowSimultaneousPlay.collectAsStateWithLifecycle()
    val cellularPlayAllowed by vm.cellularPlayAllowed.collectAsStateWithLifecycle()
    val cellularDownloadAllowed by vm.cellularDownloadAllowed.collectAsStateWithLifecycle()
    val playbackSpeedDefault by vm.playbackSpeedDefault.collectAsStateWithLifecycle()
    val libraryHealth by vm.libraryHealth.collectAsStateWithLifecycle()
    val batchFill by vm.batchFill.collectAsStateWithLifecycle()
    val headsetButtons by vm.headsetButtons.collectAsStateWithLifecycle()
    val onlineEnabled by vm.onlineEnabled.collectAsStateWithLifecycle()
    val onlineAutoLyrics by vm.onlineAutoLyrics.collectAsStateWithLifecycle()
    val onlineAutoCover by vm.onlineAutoCover.collectAsStateWithLifecycle()
    val onlineDetail by vm.onlineDetail.collectAsStateWithLifecycle()
    val onlineMatchUi by vm.onlineMatch.collectAsStateWithLifecycle()
    val pauseOnBtDisconnect by vm.pauseOnBtDisconnect.collectAsStateWithLifecycle()
    val resumeOnBtReconnect by vm.resumeOnBtReconnect.collectAsStateWithLifecycle()
    val playError by vm.playError.collectAsStateWithLifecycle()
    val commentsUi by vm.comments.collectAsStateWithLifecycle()
    val scrapeStatus by vm.scrapeStatus.collectAsStateWithLifecycle()
    val subsonicServers by vm.subsonicServers.collectAsStateWithLifecycle()
    val subsonicPlayLoading by vm.subsonicPlayLoading.collectAsStateWithLifecycle()
    val subsonicPageSizeState by vm.subsonicPageSize.collectAsStateWithLifecycle()
    val homeRecommendations by vm.homeRecommendations.collectAsStateWithLifecycle()
    val continueSession by vm.continueSession.collectAsStateWithLifecycle()
    val weeklyReport by vm.weeklyReport.collectAsStateWithLifecycle()
    // 首页分类跳曲库指定页（歌单 tab / 歌曲 tab）的请求计数，曲库据此切换
    var libraryTabRequest by remember { mutableStateOf(0 to 0) }
    var libraryAlbumRequest by remember { mutableStateOf(0L to 0) }
    var libraryArtistRequest by remember { mutableStateOf("" to 0) }

    // 切歌时加载歌词
    val currentId = current?.id
    LaunchedEffect(currentId) {
        // 1.4.5：自动衔接交接瞬间不加载歌词/在线补全（缓存文件读+联网+元数据写），
        // 延后到换手完成，避免和音频交接抢主线程造成顿一下。手动切歌不受影响。
        if (com.mucar.player.player.CrossfadeEngine.isTransitioning()) {
            kotlinx.coroutines.delay(900L)
        }
        vm.loadLyrics(current)
    }

    BackHandler(enabled = !(route == Route.Home || route == Route.Library) || showQueue) {
        if (showQueue) showQueue = false
        else when (route) {
            Route.Settings -> route = overlayReturn
            Route.Effects -> route = effectsReturn
            Route.Search -> {
                dockCollapsed = false
                route = searchReturn
            }
            Route.Player -> route = playerReturn
            Route.Discover -> route = discoverReturn
            Route.SubsonicBrowse -> {
                val parent = subParentPathOf(sbBrowsePath)
                sbBrowseReqId += 1 // 让正在飞行的 browse 回调失效
                if (parent == null) {
                    sbBrowseServerId = 0L
                    sbBrowseLoading = false
                    sbBrowseEntries = emptyList()
                    sbBrowseError = ""
                    sbBrowseOffset = 0
                    sbBrowseHasMore = false
                    route = if (overlayReturn == Route.Library) Route.Library else Route.Home
                } else {
                    sbBrowsePath = parent
                    sbBrowseOffset = 0
                    sbBrowseHasMore = false
                    sbBrowseEntries = emptyList()
                    sbBrowseError = ""
                    sbBrowseLoading = true
                }
            }
            else -> Unit // 主 tab 交给系统默认返回（退出）
        }
    }

    // 液态玻璃根：ProvideLiquidGlass 提供共享 state；
    // AmbientBackdrop 是唯一 liquefiable 采样源（最底层），所有页面内容与其兄弟。
    val deviceProfile = rememberDeviceProfile()
    ProvideLiquidGlass {
        CompositionLocalProvider(LocalDeviceProfile provides deviceProfile) {
        Box(modifier = Modifier.fillMaxSize()) {
        AmbientBackdrop(song = current)

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.Transparent,
        ) {
        val inMainTabs = route == Route.Home || route == Route.Search || route == Route.Library || route == Route.Settings || route == Route.SubsonicBrowse || route == Route.Discover
        Crossfade(targetState = inMainTabs, label = "root") { main ->
        if (main) {
            // 只有内容区占剩余高度；播放器和 Dock 必须在屏幕底部保留独立空间。
            Column(modifier = Modifier.fillMaxSize()) {
                Crossfade(
                    targetState = route,
                    modifier = Modifier.weight(1f).nestedScroll(dockScrollConnection),
                    label = "tab",
                ) { tab ->
                    when (tab) {
                        Route.Home -> HomeScreen(
                            recommendations = homeRecommendations,
                            favoriteCount = favorites.size,
                            continueSession = continueSession,
                            isPlaying = isPlaying,
                            hasSongs = songs.isNotEmpty(),
                            hasPermission = hasPermission,
                            loading = loading,
                            onPlay = { list, index ->
                                requestNotificationPermission(context) { perm ->
                                    notificationLauncher.launch(perm)
                                }
                                vm.play(list, index)
                            },
                            onShuffleAll = { vm.playAllShuffled(songs) },
                            onOpenFavorites = {
                                mainTab = Route.Library
                                route = Route.Library
                                vm.setFavOnly(true)
                            },
                            onOpenRecentlyAdded = {
                                mainTab = Route.Library
                                route = Route.Library
                                vm.setFavOnly(false)
                                vm.setSortMode(com.mucar.player.data.Prefs.SORT_RECENT)
                                libraryTabRequest = 0 to (libraryTabRequest.second + 1)
                            },
                            onOpenPlaylists = {
                                mainTab = Route.Library
                                route = Route.Library
                                vm.setFavOnly(false)
                                libraryTabRequest = 4 to (libraryTabRequest.second + 1)
                            },
                            onResume = {
                                requestNotificationPermission(context) { perm ->
                                    notificationLauncher.launch(perm)
                                }
                                vm.resumeLastSession()
                            },
                            onRefreshDailyMix = { vm.refreshDailyMix() },
                            onRefreshSurprise = { vm.refreshSurprise() },
                            onOpenAlbum = { albumId ->
                                mainTab = Route.Library
                                route = Route.Library
                                vm.setFavOnly(false)
                                query = ""
                                libraryAlbumRequest = albumId to (libraryAlbumRequest.second + 1)
                            },
                            onOpenArtist = { artist ->
                                mainTab = Route.Library
                                route = Route.Library
                                vm.setFavOnly(false)
                                query = ""
                                libraryArtistRequest = artist to (libraryArtistRequest.second + 1)
                            },
                            onWeatherLoaded = { code, temp -> vm.updateSceneWeather(code, temp) },
                            weatherEnabled = weatherEnabled,
                            subsonicServers = subsonicServers,
                            onOpenSubsonic = { serverId ->
                                sbBrowseServerId = serverId
                                sbBrowsePath = ""
                                sbBrowseEntries = emptyList()
                                sbBrowseError = ""
                                sbBrowseOffset = 0
                                sbBrowsePageSize = 100
                                sbBrowseHasMore = false
                                sbBrowseLoading = true
                                overlayReturn = route
                                route = Route.SubsonicBrowse
                            },
                            onOpenDiscover = { entry ->
                                discoverInitialEntry = entry
                                discoverReturn = Route.Home
                                route = Route.Discover
                            },
                            onImportFavoritePlaylist = {
                                discoverInitialEntry = null
                                discoverInitialTab = 2
                                discoverInitialTabTick++
                                discoverReturn = Route.Home
                                route = Route.Discover
                            },
                            onOpenDownloads = {
                                overlayReturn = Route.Home
                                settingsInitialPage = SettingsPage.Downloads
                                settingsInitialPageTick++
                                route = Route.Settings
                            },
                            favorites = favorites,
                            onPlayNext = { song -> vm.playNext(song) },
                            onToggleFavorite = { song -> vm.toggleFavorite(song) },
                            onDownload = { song ->
                                // 只有在线曲目会走到这里（长按菜单按 homeSongActions 门控）
                                com.mucar.player.data.online.OnlineTrack.refOf(song)
                                    ?.let { downloadOnline(it.toResult()) }
                            },
                            onPullRefresh = { vm.refreshHome() },
                            weeklyReport = weeklyReport,
                            onRequestPermission = { permissionLauncher.launch(audioPermission()) },
                            modifier = Modifier.fillMaxSize(),
                        )
                        Route.Search -> SearchScreen(
                            onBack = {
                                dockCollapsed = false
                                route = searchReturn
                            },
                            query = query,
                            onQueryChange = { query = it },
                            localSongs = songs,
                            onPlayLocal = { list, index ->
                                requestNotificationPermission(context) { perm -> notificationLauncher.launch(perm) }
                                vm.play(list, index)
                            },
                            onPlayOnlineResults = { results, index ->
                                requestNotificationPermission(context) { perm -> notificationLauncher.launch(perm) }
                                vm.playOnlineResults(results, index)
                            },
                            onDownload = { r -> downloadOnline(r) },
                            downloadingKeys = downloadingIds.value,
                            favorites = favorites,
                            onToggleFavorite = { vm.toggleFavorite(it) },
                            onSearchNavidrome = { q, done -> vm.searchNavidromeAll(q, done) },
                            onOpenCatalogEntry = { entry ->
                                discoverInitialEntry = entry
                                discoverReturn = Route.Search
                                route = Route.Discover
                            },
                            searchHistory = searchHistory,
                            onRecordSearch = { vm.recordSearch(it) },
                            onRemoveSearchHistory = { vm.removeSearchHistory(it) },
                            onClearSearchHistory = { vm.clearSearchHistory() },
                            modifier = Modifier.fillMaxSize(),
                        )
                        Route.Library -> Column(modifier = Modifier.fillMaxSize()) {
                            NotificationPermissionBanner()
                            LibraryScreen(
                                songs = songs,
                                favorites = favorites,
                                favOnly = favOnly,
                                sortMode = sortMode,
                                loading = loading,
                                hasPermission = hasPermission,
                                query = query,
                                onQueryChange = { query = it },
                                onRequestPermission = { permissionLauncher.launch(audioPermission()) },
                                currentSongId = current?.id,
                                playlists = playlists,
                                playlistImportStatus = playlistImportStatus,
                                onImportPlaylist = { playlistLauncher.launch(arrayOf("audio/x-mpegurl", "application/vnd.apple.mpegurl", "application/x-mpegurl", "text/plain", "*/*")) },
                                playCounts = playCounts,
                                recentIds = recentIds,
                                playHistory = playHistory,
                                onRemovePlayHistory = { vm.removePlayHistory(it) },
                                onClearPlayHistory = { vm.clearPlayHistory() },
                                isPlaying = isPlaying,
                                onPlay = { list, index ->
                                    requestNotificationPermission(context) { perm ->
                                        notificationLauncher.launch(perm)
                                    }
                                    vm.play(list, index)
                                },
                                onOpenEffects = {
                                    effectsReturn = route
                                    route = Route.Effects
                                },
                                onOpenSettings = {
                                    overlayReturn = route
                                    settingsResetTick++
                                    route = Route.Settings
                                },
                                onToggleFavOnly = { vm.setFavOnly(!favOnly) },
                                onToggleFavorite = { vm.toggleFavorite(it) },
                                onSortChange = { vm.setSortMode(it) },
                                playlistSortMode = playlistSortMode,
                                onPlaylistSortChange = { vm.setPlaylistSortMode(it) },
                                onSongDetail = { detailSong = it },
                                onShuffleAll = { vm.playAllShuffled(songs) },
                                onCreatePlaylist = { vm.createPlaylist(it) },
                                onDeletePlaylist = { vm.deletePlaylist(it) },
                                onPlayOnlineResults = { results, index ->
                                    requestNotificationPermission(context) { perm -> notificationLauncher.launch(perm) }
                                    vm.playOnlineResults(results, index)
                                },
                                onDownloadOnline = { r -> downloadOnline(r) },
                                onlineSongs = onlineSongs,
                                tabRequest = libraryTabRequest,
                                albumRequest = libraryAlbumRequest,
                                artistRequest = libraryArtistRequest,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Route.Settings -> SettingsScreen(
                            state = SettingsState(
                                dynamicColor = dynamicColor,
                                lyricsColor = lyricsColor,
                                floatingLyrics = floatingLyrics,
                                showLyricTranslation = showLyricTranslation,
                                lyricInNotification = lyricInNotification,
                                lyricReplaceArtist = lyricReplaceArtist,
                                lyricToBluetooth = lyricToBluetooth,
                                lyricLockscreenPriorityOnBluetooth = lyricLockscreenPriorityOnBluetooth,
                                restoreLastSession = restoreLastSession,
                                onlineEnabled = onlineEnabled,
                                onlineAutoLyrics = onlineAutoLyrics,
                                onlineAutoCover = onlineAutoCover,
                                onlineNote = if (onlineMatchUi.running) "正在联网匹配歌词 / 封面 / 详情..."
                                else onlineMatchUi.note.ifBlank { onlineDetail?.note.orEmpty() },
                                scrapeStatus = scrapeStatus,
                                headsetButtons = headsetButtons,
                                pauseOnBtDisconnect = pauseOnBtDisconnect,
                                resumeOnBtReconnect = resumeOnBtReconnect,
                                crossfadeSeconds = crossfadeSeconds,
                                transitionMode = transitionMode,
                                albumGapless = albumGapless,
                                autoMix = autoMix,
                                autoMixStrength = autoMixStrength,
                                focusNotification = focusNotification,
                                subsonicServers = subsonicServers,
                                weatherEnabled = weatherEnabled,
                                sleepTimerDefault = sleepTimerDefault,
                                sleepWaitTrackEnd = sleepWaitTrackEnd,
                                allowSimultaneousPlay = allowSimultaneousPlay,
                                cellularPlayAllowed = cellularPlayAllowed,
                                cellularDownloadAllowed = cellularDownloadAllowed,
                                playbackSpeedDefault = playbackSpeedDefault,
                                libraryHealth = libraryHealth,
                                batchFill = batchFill,
                                effectPresetName = effectState.profile.name,
                                effectEnabled = effectState.enabled,
                                subsonicPageSize = subsonicPageSizeState,
                            ),
                            events = SettingsEvents(
                                onDynamicColor = { vm.setDynamicColor(it) },
                                onLyricsColor = { vm.setLyricsColor(it) },
                                onFloatingLyrics = { vm.setFloatingLyrics(it) },
                                onShowLyricTranslation = { vm.setShowLyricTranslation(it) },
                                onLyricInNotification = { vm.setLyricInNotification(it) },
                                onLyricReplaceArtist = { vm.setLyricReplaceArtist(it) },
                                onLyricToBluetooth = { vm.setLyricToBluetooth(it) },
                                onLyricLockscreenPriorityOnBluetooth = { vm.setLyricLockscreenPriorityOnBluetooth(it) },
                                onRestoreLastSession = { vm.setRestoreLastSession(it) },
                                onOnlineEnabled = { vm.setOnlineEnabled(it) },
                                onOnlineAutoLyrics = { vm.setOnlineAutoLyrics(it) },
                                onOnlineAutoCover = { vm.setOnlineAutoCover(it) },
                                onRematchOnline = { vm.rematchOnline() },
                                onHeadsetButtons = { vm.setHeadsetButtons(it) },
                                onPauseOnBtDisconnect = { vm.setPauseOnBtDisconnect(it) },
                                onResumeOnBtReconnect = { vm.setResumeOnBtReconnect(it) },
                                onCrossfadeSeconds = { vm.setCrossfadeSeconds(it) },
                                onTransitionMode = { vm.setTransitionMode(it) },
                                onAlbumGapless = { vm.setAlbumGapless(it) },
                                onAutoMix = { vm.setAutoMix(it) },
                                onAutoMixStrength = { vm.setAutoMixStrength(it) },
                                onDiagnostics = { vm.diagnostics() },
                                onExportLog = { vm.exportDebugLog() },
                                onBackupRestored = { vm.refreshLibrary() },
                                onLyricsStatus = { vm.lyricsStatus() },
                                onFocusNotification = { vm.setFocusNotification(it) },
                                onNotificationStatus = { vm.notificationStatus() },
                                onTestNotification = { vm.postTestNotification() },
                                onRefreshLibrary = { vm.refreshLibrary() },
                                onAddSubsonicServer = { name, url, user, pass, onDone -> vm.addSubsonicServer(name, url, user, pass, onDone) },
                                onRemoveSubsonicServer = { vm.removeSubsonicServer(it) },
                                onToggleSubsonicServer = { id, en -> vm.toggleSubsonicServer(id, en) },
                                onTestSubsonicServer = { id, onDone -> vm.testSubsonicServer(id, onDone) },
                                onWeatherEnabled = { vm.setWeatherEnabled(it) },
                                onWeatherReauthorized = { vm.refreshSceneWeather() },
                                onSleepTimerDefault = { vm.setSleepTimerDefault(it) },
                                onSleepWaitTrackEnd = { vm.setSleepWaitTrackEnd(it) },
                                onAllowSimultaneousPlay = {
                                    vm.setAllowSimultaneousPlay(it)
                                },
                                onCellularPlayAllowed = {
                                    vm.setCellularPlayAllowed(it)
                                },
                                onCellularDownloadAllowed = {
                                    vm.setCellularDownloadAllowed(it)
                                },
                                onPlaybackSpeedDefault = { vm.setPlaybackSpeedDefault(it) },
                                onScanLibraryHealth = { vm.scanLibraryHealth() },
                                onCancelLibraryHealthScan = { vm.cancelLibraryHealthScan() },
                                onBatchFillMissing = { vm.batchFillMissing() },
                                onCancelBatchFill = { vm.cancelBatchFill() },
                                onSubsonicPageSize = { vm.setSubsonicPageSize(it) },
                            ),
                            onOpenEffects = {
                                effectsReturn = Route.Settings
                                route = Route.Effects
                            },
                            onBack = {
                                route = overlayReturn
                                if (overlayReturn == Route.Home || overlayReturn == Route.Library) {
                                    mainTab = overlayReturn
                                }
                            },
                            initialPage = settingsInitialPage,
                            initialPageTick = settingsInitialPageTick,
                            resetTick = settingsResetTick,
                        )
                        Route.Discover -> DiscoverScreen(
                            onBack = { route = discoverReturn },
                            initialTab = discoverInitialTab,
                            initialTabTick = discoverInitialTabTick,
                            initialEntry = discoverInitialEntry,
                            onConsumeInitial = { discoverInitialEntry = null },
                            favorites = favorites,
                            onToggleFavorite = { vm.toggleFavorite(it) },
                            onPlayOnlineResults = { results, index ->
                                requestNotificationPermission(context) { perm ->
                                    notificationLauncher.launch(perm)
                                }
                                vm.playOnlineResults(results, index)
                            },
                            onSavePlaylist = { name, results ->
                                vm.addOnlineResultsToPlaylist(name, results)
                            },
                            modifier = Modifier.fillMaxSize(),
                        )
                        Route.SubsonicBrowse -> {
                            val sbServer = subsonicServers.firstOrNull { it.id == sbBrowseServerId }
                            if (sbServer == null) {
                                sbBrowseServerId = 0L
                                route = if (overlayReturn == Route.Library) Route.Library else Route.Home
                            } else {
                                SubsonicBrowserScreen(
                                    server = sbServer,
                                    path = sbBrowsePath,
                                    entries = sbBrowseEntries,
                                    error = sbBrowseError,
                                    loading = sbBrowseLoading,
                                    playLoading = subsonicPlayLoading,
                                    offset = sbBrowseOffset,
                                    pageSize = sbBrowsePageSize,
                                    manualPageSize = subsonicPageSizeState,
                                    hasMore = sbBrowseHasMore,
                                    onOffsetChange = { target ->
                                        sbBrowseOffset = target.coerceAtLeast(0)
                                        sbBrowseEntries = emptyList()
                                        sbBrowseError = ""
                                        sbBrowseHasMore = false
                                        sbBrowseReqId += 1
                                        sbBrowseLoading = true
                                    },
                                    onManualPageSizeChange = { newSize ->
                                        vm.setSubsonicPageSize(newSize)
                                        // 立即重载当前页，让新的每页条数生效
                                        sbBrowseEntries = emptyList()
                                        sbBrowseError = ""
                                        sbBrowseHasMore = false
                                        sbBrowseReqId += 1
                                        sbBrowseLoading = true
                                    },
                                    onEnter = { e ->
                                        sbBrowsePath = when (e.kind) {
                                            "allartists" -> "artists"
                                            "artist" -> "artist/${e.id}/${e.name}"
                                            "album" -> "album/${e.id}/${e.name}"
                                            "albums" -> "albums"
                                            "playlists" -> "playlists"
                                            "playlist" -> "playlist/${e.id}/${e.name}"
                                            "starred" -> "starred"
                                            "random" -> "random"
                                            else -> sbBrowsePath
                                        }
                                        sbBrowseOffset = 0
                                        sbBrowsePageSize = 100
                                        sbBrowseHasMore = false
                                        sbBrowseEntries = emptyList()
                                        sbBrowseError = ""
                                        sbBrowseReqId += 1
                                        sbBrowseLoading = true
                                    },
                                    onJumpPath = { p ->
                                        sbBrowsePath = p
                                        sbBrowseOffset = 0
                                        sbBrowsePageSize = 100
                                        sbBrowseHasMore = false
                                        sbBrowseEntries = emptyList()
                                        sbBrowseError = ""
                                        sbBrowseReqId += 1
                                        sbBrowseLoading = true
                                    },
                                    onPlaySong = { songId, pageEntries, pathOverride ->
                                        vm.playSubsonicSong(sbServer.id, pathOverride ?: sbBrowsePath, songId, pageEntries)
                                    },
                                    onSearch = { q, done -> vm.searchSubsonic(sbServer.id, q, done) },
                                    onBack = {
                                        val parent = subParentPathOf(sbBrowsePath)
                                        if (parent == null) {
                                            sbBrowseServerId = 0L
                                            route = if (overlayReturn == Route.Library) Route.Library else Route.Home
                                        } else {
                                            sbBrowsePath = parent
                                            sbBrowseOffset = 0
                                            sbBrowsePageSize = 100
                                            sbBrowseHasMore = false
                                            sbBrowseLoading = true
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize(),
                                )
                                LaunchedEffect(sbServer.id, sbBrowsePath, sbBrowseOffset, sbBrowseLoading) {
                                    if (sbBrowseLoading) {
                                        val reqId = sbBrowseReqId
                                        vm.browseSubsonic(sbServer.id, sbBrowsePath, sbBrowseOffset) { entries, err, more, offset, pageSize ->
                                            if (reqId == sbBrowseReqId && route == Route.SubsonicBrowse) {
                                                sbBrowseEntries = entries
                                                sbBrowseError = err
                                                sbBrowseHasMore = more
                                                sbBrowseOffset = offset
                                                sbBrowsePageSize = pageSize
                                                sbBrowseLoading = false
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        else -> Unit
                    }
                }
                ProgressiveBottomScrim(height = 20.dp, tint = MaterialTheme.colorScheme.background)
                if (dockCollapsed && current != null && route != Route.Search) {
                    // 收起态：迷你条 + 搜索圆钮合并一行（iOS 26+ 同款）
                    Row(
                        modifier = Modifier.fillMaxWidth().navigationBarsPadding()
                            .padding(end = 20.dp, bottom = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            MiniPlayer(
                                song = current,
                                isPlaying = isPlaying,
                                progress = if (duration > 0L) position.toFloat() / duration else 0f,
                                onTogglePlay = { vm.togglePlay() },
                                onNext = { vm.next() },
                                onPrevious = { vm.previous() },
                                onExpand = {
                                    playerReturn = route
                                    route = Route.Player
                                },
                            )
                        }
                        SearchGlassButton(
                            selected = route == Route.Search,
                            onSearch = {
                                if (route != Route.Search) searchReturn = route
                                route = Route.Search
                            },
                        )
                    }
                } else {
                    MiniPlayer(
                        song = current,
                        isPlaying = isPlaying,
                        progress = if (duration > 0L) position.toFloat() / duration else 0f,
                        onTogglePlay = { vm.togglePlay() },
                        onNext = { vm.next() },
                        onPrevious = { vm.previous() },
                        onExpand = {
                            playerReturn = route
                            route = Route.Player
                        },
                    )
                    AnimatedVisibility(
                        visible = !dockCollapsed || route == Route.Search,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        AppBottomBar(
                            current = route,
                            onHome = { mainTab = Route.Home; route = Route.Home },
                            onSearch = {
                                if (route != Route.Search) searchReturn = route
                                route = Route.Search
                            },
                            onLibrary = { mainTab = Route.Library; route = Route.Library },
                            onDiscover = {
                                mainTab = Route.Discover
                                discoverReturn = Route.Home
                                route = Route.Discover
                            },
                            onSettings = {
                                // 已在设置页再点设置：不覆盖返回目标、不重置栈
                                if (route != Route.Settings) {
                                    overlayReturn = when (route) {
                                        Route.Home, Route.Library, Route.Search,
                                        Route.Discover, Route.SubsonicBrowse -> route
                                        else -> mainTab
                                    }
                                    settingsResetTick++
                                    route = Route.Settings
                                }
                            },
                        )
                    }
                }
            }
        } else {
        when (route) {
            Route.Player -> NowPlayingScreen(
                song = current,
                effectsOff = !effectState.enabled &&
                    !effectState.normalizationEnabled,
                detailLine = onlineDetail?.let { d ->
                    if (d.year == null && d.genre == null) null
                    else listOfNotNull(d.year, d.genre).joinToString(" · ")
                },
                isPlaying = isPlaying,
                position = position,
                durationMs = duration,
                shuffle = shuffle,
                repeatMode = repeatMode,
                queue = queue,
                currentIndex = currentIndex,
                onJumpQueue = { index -> vm.jumpTo(index) },
                isFavorite = currentId != null && currentId in favorites,
                lyricsColor = lyricsColor,
                lyrics = lyrics,
                showLyricTranslation = showLyricTranslation,
                sleepRemainSec = sleepRemainSec,
                sleepDefaultMinutes = sleepTimerDefault,
                sleepWaitTrackEnd = sleepWaitTrackEnd,
                sleepWaitPending = sleepWaitPending,
                onSleepWaitTrackEndChange = { vm.setSleepWaitTrackEnd(it) },
                onBack = { route = playerReturn },
                onTogglePlay = { vm.togglePlay() },
                onPrevious = { vm.previous() },
                onNext = { vm.next() },
                onSeek = { vm.seekTo(it) },
                onToggleShuffle = { vm.toggleShuffle() },
                onCycleRepeat = { vm.cycleRepeat() },
                onOpenEffects = {
                    effectsReturn = Route.Player
                    route = Route.Effects
                },
                onOpenQueue = { showQueue = true },
                onToggleFavorite = { current?.let { vm.toggleFavorite(it) } },
                canDownload = current?.let {
                    com.mucar.player.data.online.OnlineTrack.refOf(it) != null
                } ?: false,
                onDownload = {
                    current?.let { song ->
                        com.mucar.player.data.online.OnlineTrack.refOf(song)
                            ?.let { downloadOnline(it.toResult()) }
                    }
                },
                onShowDetail = { current?.let { detailSong = it } },
                onSleepStart = { vm.startSleepTimer(it) },
                onSleepCancel = { vm.cancelSleepTimer() },
                lyricOffset = lyricOffset,
                onNudgeOffset = { vm.nudgeLyricOffset(it) },
                onResetOffset = { vm.resetLyricOffset() },
                onApplyOffsetToAll = { vm.applyOffsetToAll() },
                matchUi = onlineMatchUi,
                onMatchOnline = { title, artist -> vm.matchOnline(title, artist) },
                onDismissMatch = { vm.dismissOnlineMatch() },
                onOpenOnlineSettings = {
                    overlayReturn = Route.Player
                    settingsResetTick++
                    route = Route.Settings
                },
                commentsUi = commentsUi,
                onLoadComments = { current?.let { vm.loadComments(it) } },
                onRefreshComments = { vm.refreshComments() },
                onLoadMoreComments = { vm.loadMoreComments() },
                onRetryComments = { t, a -> vm.retryCommentsWithQuery(t, a) },
                onLyricsSaved = { vm.reloadLyricsForCurrent() },
            )

            Route.Effects -> EffectsScreen(
                state = effectState,
                customProfiles = customEffectProfiles,
                onSelectPreset = { vm.selectPreset(it) },
                onEqBand = { index, db -> vm.setEqBand(index, db) },
                onCustom = { bass, surround, reverb, loud ->
                    vm.setEffectCustom(bass, surround, reverb, loud)
                },
                onToggleEnabled = { vm.setEffectsEnabled(it) },
                onToggleNormalization = { vm.setNormalizationEnabled(it) },
                onToggleBassMax = { vm.setBassMaxEnabled(it) },
                onSaveCustom = { vm.saveCustomEffect(it) },
                onDeleteCustom = { vm.deleteCustomEffect(it) },
                onImportJson = { vm.importEffectProfiles(it) },
                onExportJson = { vm.exportEffectJson() },
                onBack = { route = effectsReturn },
            )

            Route.Settings -> Unit // 设置已是主 tab，此分支不可达
            else -> Unit
            }
        }
        }

        detailSong?.let { song ->
            SongDetailSheet(
                song = song,
                playlistNames = playlists.map { it.name },
                onDismiss = { detailSong = null },
                onAddToPlaylist = { name, s -> vm.addToPlaylist(name, s) },
                onPlayNext = { s -> vm.playNext(s) },
                onTagsChanged = { vm.refreshSongMetadata() },
            )
        }

        if (showQueue) {
            QueueSheet(
                queue = queue,
                currentIndex = currentIndex,
                onDismiss = { showQueue = false },
                onJump = { index ->
                    vm.jumpTo(index)
                    showQueue = false
                },
            )
        }

        playError?.let { text ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { vm.clearPlayError() },
                title = { androidx.compose.material3.Text("这首播不了") },
                text = {
                    androidx.compose.foundation.layout.Column {
                        androidx.compose.material3.Text(
                            text = text,
                            style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        )
                        androidx.compose.material3.Text(
                            text = "\n若是高码率(24bit / 96kHz 以上)文件，可能是当前设备不支持该采样率/位深，可换一首或转码后再试。",
                            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                        )
                    }
                },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE)
                            as android.content.ClipboardManager
                        cm.setPrimaryClip(
                            android.content.ClipData.newPlainText("play error", text)
                        )
                        android.widget.Toast
                            .makeText(context, "已复制", android.widget.Toast.LENGTH_SHORT)
                            .show()
                    }) { androidx.compose.material3.Text("复制详情") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { vm.clearPlayError() }) {
                        androidx.compose.material3.Text("关闭")
                    }
                },
            )
        }
        }
        }
        }
    }
}

/** iOS 26 标签栏：悬浮液态玻璃胶囊（首页/曲库/发现/设置）+ 独立搜索玻璃圆钮，脱离屏幕边缘。 */
@Composable
private fun AppBottomBar(
    current: Route,
    onHome: () -> Unit,
    onSearch: () -> Unit,
    onLibrary: () -> Unit,
    onDiscover: () -> Unit,
    onSettings: () -> Unit,
) {
    // iOS 27.2：选中标签蓝色（品牌其余单色）
    val isDarkDock = LocalIsDarkTheme.current
    val accent = if (isDarkDock) MToken.TabBlueDark else MToken.TabBlue
    // 搜索是独立圆钮，不占胶囊格位；-1 表示胶囊内无选中
    val selectedIndex = when (current) {
        Route.Library -> 1
        Route.Discover -> 2
        Route.Settings -> 3
        Route.Search -> -1
        else -> 0
    }
    var trackWidth by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val sliderWidth = with(density) { 64.dp.roundToPx() }
    val cellWidth = trackWidth / 4f
    val targetOffset = IntOffset(x = (cellWidth * (selectedIndex + 0.5f) - sliderWidth / 2f).roundToInt(), y = 0)
    var dragX by remember { mutableStateOf<Float?>(null) }
    var dragOriginX by remember { mutableStateOf(0f) }
    val displayedOffset = dragX?.let { x ->
        IntOffset((x - sliderWidth / 2f).roundToInt().coerceIn(0, (trackWidth - sliderWidth).coerceAtLeast(0)), 0)
    } ?: null
    val sliderOffset by animateIntOffsetAsState(
        targetValue = targetOffset,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 430f),
        label = "dockSlider",
    )
    val pill = RoundedCornerShape(Dimens.RadiusPill)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
    Box(
        modifier = Modifier
            .weight(1f)
            .shadow(12.dp, pill)
            .glassBar(shape = pill, fallback = MaterialTheme.colorScheme.surface)
            .clip(pill)
            .padding(5.dp)
            .onSizeChanged { trackWidth = it.width }
            .pointerInput(trackWidth, selectedIndex) {
                if (trackWidth <= 0) return@pointerInput
                val segment = trackWidth / 4f
                detectHorizontalDragGestures(
                    onDragStart = {
                        dragOriginX = it.x
                        dragX = (selectedIndex.coerceAtLeast(0) + 0.5f) * segment
                    },
                    onDragEnd = {
                        val destination = ((dragX ?: (selectedIndex.coerceAtLeast(0) + 0.5f) * segment) / segment)
                        .toInt().coerceIn(0, 3)
                        dragX = null
                        when (destination) {
                            0 -> onHome()
                            1 -> onLibrary()
                            2 -> onDiscover()
                            else -> onSettings()
                        }
                    },
                    onDragCancel = { dragX = null },
                    onHorizontalDrag = { change, _ ->
                        dragX = ((selectedIndex.coerceAtLeast(0) + 0.5f) * segment + change.position.x - dragOriginX)
                            .coerceIn(0f, trackWidth.toFloat())
                        change.consume()
                    },
                )
            },
    ) {
        if (trackWidth > 0 && selectedIndex >= 0) {
            Box(
                modifier = Modifier
                    .offset { displayedOffset ?: sliderOffset }
                    .padding(top = 6.dp)
                    .size(width = 64.dp, height = 46.dp)
                    .clip(pill)
                    // iOS 27.2 选中态：中性玻璃胶囊，无描边，图标文字转蓝色
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)),
            )
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            BottomTab(Icons.Outlined.Home, "首页", selectedIndex == 0, accent, Modifier.weight(1f), onHome)
            BottomTab(Icons.Outlined.LibraryMusic, "曲库", selectedIndex == 1, accent, Modifier.weight(1f), onLibrary)
            BottomTab(Icons.Outlined.Explore, "发现", selectedIndex == 2, accent, Modifier.weight(1f), onDiscover)
            BottomTab(Icons.Outlined.Settings, "设置", selectedIndex == 3, accent, Modifier.weight(1f), onSettings)
        }
    }
    Spacer(Modifier.width(10.dp))
    SearchGlassButton(selected = current == Route.Search, onSearch = onSearch)
    }
}

/** 独立搜索玻璃圆钮（iOS 26+ Apple Music 同款；收起态与迷你条合并一行时复用） */
@Composable
private fun SearchGlassButton(selected: Boolean, onSearch: () -> Unit) {
    val accent = if (LocalIsDarkTheme.current) MToken.TabBlueDark else MToken.TabBlue
    Box(
        modifier = Modifier
            .size(62.dp)
            .shadow(12.dp, androidx.compose.foundation.shape.CircleShape)
            .glassCircle(fallback = MaterialTheme.colorScheme.surface)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .clickable(onClick = onSearch),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Outlined.Search,
            contentDescription = "搜索",
            tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
private fun BottomTab(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(Dimens.RadiusPill))
            .clickable(onClick = onClick)
            .height(58.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(21.dp))
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = tint,
        )
    }
}

private fun requestNotificationPermission(context: Context, launch: (String) -> Unit) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val granted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS,
    ) == PackageManager.PERMISSION_GRANTED
    if (granted) return

    // 已经彻底拒绝（系统不再弹窗）时，launch 只会静默失败，直接把人送到设置页
    val activity = context as? android.app.Activity
    val canAsk = activity?.shouldShowRequestPermissionRationale(
        Manifest.permission.POST_NOTIFICATIONS
    ) ?: false
    if (canAsk || !com.mucar.player.data.Prefs.notifAsked) {
        com.mucar.player.data.Prefs.notifAsked = true
        launch(Manifest.permission.POST_NOTIFICATIONS)
    } else {
        openNotificationSettings(context)
    }
}

/** 取 Subsonic 浏览层级的上级；根("")返回 null。
 *  artists -> ""; artist/{id}/{name} -> "artists"; album/{id}/{name} -> ""。 */
private fun subParentPathOf(path: String): String? = when {
    path.isBlank() || path == "/" -> null
    path == "artists" -> ""
    path.startsWith("artist/") -> "artists"
    path.startsWith("album/") -> "albums"
    path.startsWith("playlist/") -> "playlists"
    path in setOf("albums", "playlists", "starred", "random") -> ""
    else -> null
}
