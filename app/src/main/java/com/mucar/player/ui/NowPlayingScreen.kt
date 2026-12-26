package com.mucar.player.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.mucar.player.ui.hig.GlassStyle.glassCircle
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mucar.player.CommentsUi
import com.mucar.player.data.Lyrics
import com.mucar.player.data.Song
import com.mucar.player.data.online.CommentStore
import com.mucar.player.data.online.QqStore
import com.mucar.player.ui.theme.LocalAccent
import com.mucar.player.ui.theme.LocalDeviceProfile
import com.mucar.player.ui.theme.TABULAR_NUM_FONT_FEATURE
import com.mucar.player.ui.theme.formatDurationTabular
import com.mucar.player.ui.theme.hyperOsTopSafe

@Composable
fun NowPlayingScreen(
    song: Song?,
    /** 在线补全查到的「年份 · 流派」，没有就不显示 */
    detailLine: String? = null,
    /** 音效全关（且响度均衡关）时无损标注直通 */
    effectsOff: Boolean = false,
    isPlaying: Boolean,
    position: Long,
    durationMs: Long,
    shuffle: Boolean,
    repeatMode: Int,
    queue: List<Song> = emptyList(),
    currentIndex: Int = -1,
    onJumpQueue: (Int) -> Unit = {},
    isFavorite: Boolean,
    lyricsColor: Int,
    lyrics: Lyrics?,
    showLyricTranslation: Boolean = true,
    sleepRemainSec: Int?,
    sleepDefaultMinutes: Int = 0,
    sleepWaitTrackEnd: Boolean = false,
    sleepWaitPending: Boolean = false,
    onSleepWaitTrackEndChange: (Boolean) -> Unit = {},
    onBack: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onOpenEffects: () -> Unit,
    onOpenQueue: () -> Unit,
    onToggleFavorite: () -> Unit,
    /** 当前是在线曲目时显示下载入口（歌名行圆钮 + 更多菜单） */
    canDownload: Boolean = false,
    onDownload: () -> Unit = {},
    onShowDetail: () -> Unit = {},
    onSleepStart: (Int) -> Unit,
    onSleepCancel: () -> Unit,
    lyricOffset: Long = 0L,
    onNudgeOffset: (Long) -> Unit = {},
    onResetOffset: () -> Unit = {},
    onApplyOffsetToAll: () -> Unit = {},
    /** 在线匹配面板：一次查歌词 + 封面 + 歌曲详情 */
    matchUi: com.mucar.player.OnlineMatchUi = com.mucar.player.OnlineMatchUi(),
    /** 发起匹配；两个参数是「本次用于检索的歌名 / 歌手」，可手改 */
    onMatchOnline: (String, String) -> Unit = { _, _ -> },
    onDismissMatch: () -> Unit = {},
    onOpenOnlineSettings: () -> Unit = {},
    /** 3.2.0：播放页第三页「评论」，QQ音乐单源、联网加载 */
    commentsUi: CommentsUi = CommentsUi(),
    onLoadComments: () -> Unit = {},
    onRefreshComments: () -> Unit = {},
    onLoadMoreComments: () -> Unit = {},
    /** 3.2.1：改歌名/歌手重新解析曲目（两个参数是歌名、歌手） */
    onRetryComments: (String, String) -> Unit = { _, _ -> },
    /** 手动关联/编辑歌词保存后刷新当前歌词 */
    onLyricsSaved: () -> Unit = {},
) {
    var drag by remember { mutableStateOf<Float?>(null) }
    var detail by remember(song?.id) { mutableStateOf<com.mucar.player.data.SongDetail?>(null) }
    LaunchedEffect(song?.id) {
        detail = song?.let { com.mucar.player.data.SongDetailStore.load(it) }
    }
    var showSleepDialog by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showTitleMoreMenu by remember { mutableStateOf(false) }
    // 3.4.10：封面页显示黑胶唱片（默认开），点「词/碟」按钮可在黑胶与歌词间一键切换。
    var vinylMode by remember { mutableStateOf(false) } // Apple Music 风：默认方形大封面，黑胶在更多菜单切换
    val pagerState = rememberPagerState(initialPage = 1, pageCount = { 4 })
    val showComments = pagerState.currentPage == 3
    val scope = rememberCoroutineScope()

    // 切歌时播放页可能先收到新 song、后收到 ViewModel 清理后的评论状态。
    // 必须同时监听评论状态，并要求 songId 对齐；否则第一次看到旧歌 loaded=true 会跳过，
    // 清理状态后 effect 不再执行，只有左右滑动/手动刷新才能加载。
    // 失败后 note 非空，不自动反复重试；移动网络同样正常加载。
    LaunchedEffect(song?.id, showComments, commentsUi.songId, commentsUi.loading, commentsUi.loaded, commentsUi.note) {
        if (showComments && song != null && commentsUi.songId == song.id &&
            !commentsUi.loaded && !commentsUi.loading && commentsUi.note.isBlank()
        ) {
            onLoadComments()
        }
    }
    var showOffsetDialog by remember { mutableStateOf(false) }
    var showMatch by remember { mutableStateOf(false) }
    var showManualLyrics by remember { mutableStateOf(false) }
    var showEditLyrics by remember { mutableStateOf(false) }
    var editQuery by remember { mutableStateOf(false) }
    var matchTitle by remember { mutableStateOf("") }
    var matchArtist by remember { mutableStateOf("") }
    // 面板打开时把输入框预填成当前歌曲；用户改过之后不再被覆盖
    LaunchedEffect(showMatch, song?.id) {
        if (showMatch) {
            matchTitle = song?.title.orEmpty()
            matchArtist = song?.artist.orEmpty()
            editQuery = false
        }
    }

    val total = if (durationMs > 0L) durationMs else (song?.durationMs ?: 0L)
    val liveProgress = if (total > 0L) (position.toFloat() / total).coerceIn(0f, 1f) else 0f
    val shown = drag ?: liveProgress

    // 播放/暂停按钮切换的弹跳
    val playScale by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0.92f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "playScale",
    )

    // 3.0 流光沉浸：前景用浅色，强调色跟随封面动态取色
    val accentSwatch = LocalAccent.current
    val npAccent = accentSwatch.accent
    val npFg = Color(0xFFF5F5F7)
    val npDim = Color(0xFFC2C2C8)
    val profile = LocalDeviceProfile.current
    Box(modifier = Modifier.fillMaxSize()) {
        // 背景交给全局 AmbientBackdrop（封面流光），此处不再叠加私有模糊层

        // ---- 可复用片段：顶栏 ----
        @Composable
        fun TopBar() {
            // Apple Music 风 v2：顶部只留抓手横条，下滑/点按收起；其余入口移到底部图标行与「…」菜单
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 2.dp)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.35f)),
                )
            }
        }

        // ---- 可复用片段：封面（切歌过渡） ----
        @Composable
        fun CoverArt(modifier: Modifier = Modifier) {
            // 3.4.10：黑胶模式 —— 唱片纹路 + 中心封面 + 播放旋转，借鉴 LMplayer 视觉自行实现。
            // 关掉时退回原来的方形圆角封面。
            if (vinylMode) {
                AnimatedContent(
                    targetState = song,
                    transitionSpec = {
                        fadeIn(animationSpec = tween(420)).togetherWith(fadeOut(animationSpec = tween(180)))
                    },
                    contentAlignment = Alignment.Center,
                    label = "vinylSwap",
                    modifier = modifier,
                ) { target ->
                    VinylArt(
                        song = target,
                        isPlaying = isPlaying,
                        accent = npAccent,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            } else {
                AnimatedContent(
                    targetState = song,
                    transitionSpec = {
                        (
                            fadeIn(animationSpec = tween(460, delayMillis = 60)) + scaleIn(
                                initialScale = 1.06f,
                                animationSpec = tween(560, easing = FastOutSlowInEasing),
                            )
                            ).togetherWith(
                            fadeOut(animationSpec = tween(200)) +
                                scaleOut(targetScale = 0.94f, animationSpec = tween(220))
                        )
                    },
                    contentAlignment = Alignment.Center,
                    label = "coverSwap",
                    modifier = modifier,
                ) { target ->
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        val coverScale by animateFloatAsState(
                            targetValue = if (isPlaying) 1f else 0.88f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMediumLow,
                            ),
                            label = "coverPlayScale",
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize(0.94f)
                                .graphicsLayer { scaleX = coverScale; scaleY = coverScale }
                                .shadow(
                                    20.dp,
                                    RoundedCornerShape(12.dp),
                                    ambientColor = Color.Black.copy(alpha = 0.45f),
                                    spotColor = Color.Black.copy(alpha = 0.35f),
                                ),
                        ) {
                            AlbumArt(
                                song = target,
                                modifier = Modifier.fillMaxSize(),
                                corner = 12.dp,
                            )
                        }
                    }
                }
            }
        }

        // ---- 可复用片段：歌词面板（含右上角对轴胶囊） ----
        @Composable
        fun LyricsPanel(modifier: Modifier = Modifier) {
            Box(
                modifier = modifier.background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(
                            accentSwatch.glow.copy(alpha = 0.32f),
                            accentSwatch.glow.copy(alpha = 0.12f),
                            Color.Transparent,
                        ),
                    ),
                ),
                contentAlignment = Alignment.Center,
            ) {
                LyricsView(
                    lyrics = lyrics,
                    showTranslation = showLyricTranslation,
                    positionMs = position,
                    isPlaying = isPlaying,
                    colorIndex = lyricsColor,
                    offsetMs = lyricOffset,
                    onSeek = onSeek,
                    modifier = Modifier.fillMaxSize(),
                )
                if (lyrics != null) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 2.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OffsetBadge(
                            offsetMs = lyricOffset,
                            onClick = { showOffsetDialog = true },
                        )
                    }
                }
            }
        }

        // ---- 可复用片段：歌曲评论（播放页第三页，联网加载） ----
        @Composable
        fun CommentsPanel(modifier: Modifier = Modifier) {
            // 3.2.1：「改歌名·歌手」折叠编辑区。切歌时收起；展开时回填本次实际检索词
            var editOpen by remember(commentsUi.songId) { mutableStateOf(false) }
            var editTitle by remember(commentsUi.songId) { mutableStateOf(commentsUi.queryTitle) }
            var editArtist by remember(commentsUi.songId) { mutableStateOf(commentsUi.queryArtist) }
            LaunchedEffect(commentsUi.queryTitle, commentsUi.queryArtist) {
                if (!editOpen) {
                    editTitle = commentsUi.queryTitle
                    editArtist = commentsUi.queryArtist
                }
            }

            Column(
                modifier = modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(npFg.copy(alpha = 0.06f))
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "歌曲评论",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = npFg,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = when {
                                commentsUi.hitTitle.isNotBlank() ->
                                    "已匹配：${commentsUi.hitTitle}" +
                                        (if (commentsUi.hitArtist.isNotBlank()) " · ${commentsUi.hitArtist}" else "")
                                commentsUi.total > 0 ->
                                    "共 ${commentsUi.total} 条 · 来自 " +
                                        commentsUi.sources.ifBlank { "QQ音乐 + 网易云 + 酷狗音乐" }
                                else -> "来自 QQ音乐 + 网易云 + 酷狗音乐 · 联网加载，不缓存"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (commentsUi.hitTitle.isNotBlank()) npAccent else npDim,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onRefreshComments) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = "刷新评论",
                            tint = npAccent,
                        )
                    }
                }
                // 匹配不到 / 想换一版时，给用户手动改检索词的入口（拾音 / XM Music 的做法）
                TextButton(
                    onClick = {
                        if (editOpen) {
                            onRetryComments(editTitle, editArtist)
                            editOpen = false
                        } else {
                            editTitle = commentsUi.queryTitle
                            editArtist = commentsUi.queryArtist
                            editOpen = true
                        }
                    },
                    enabled = !commentsUi.loading,
                ) {
                    Text(if (editOpen) "用这两个词重新匹配" else "改歌名 · 歌手")
                }
                if (editOpen) {
                    OutlinedTextField(
                        value = editTitle,
                        onValueChange = { editTitle = it },
                        label = { Text("歌名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = editArtist,
                        onValueChange = { editArtist = it },
                        label = { Text("歌手(可留空)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "本地文件名常带序号、音质标记或未知歌手，改成正确的歌名/歌手能大幅提高命中率。",
                        style = MaterialTheme.typography.labelSmall,
                        color = npDim,
                    )
                }
                Spacer(Modifier.height(10.dp))

                val empty = commentsUi.hot.isEmpty() && commentsUi.latest.isEmpty()
                when {
                    commentsUi.loading && empty -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = npAccent,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "正在匹配曲目并加载评论...",
                            style = MaterialTheme.typography.bodySmall,
                            color = npDim,
                        )
                    }
                    commentsUi.note.isNotBlank() && empty -> {
                        Text(
                            text = commentsUi.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = npDim,
                        )
                        if (commentsUi.resolveNote.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "原因：${commentsUi.resolveNote}",
                                style = MaterialTheme.typography.labelSmall,
                                color = npDim.copy(alpha = 0.9f),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row {
                            TextButton(onClick = onRefreshComments) { Text("重新加载") }
                            TextButton(onClick = { editOpen = true }) { Text("改词重试") }
                        }
                    }
                    else -> {
                        if (commentsUi.hot.isNotEmpty()) {
                            CommentSectionLabel("精彩评论", npAccent)
                            commentsUi.hot.forEach { item ->
                                CommentCard(item, true, npFg, npDim, npAccent)
                            }
                            Spacer(Modifier.height(14.dp))
                        }
                        if (commentsUi.latest.isNotEmpty()) {
                            CommentSectionLabel(
                                if (commentsUi.hot.isEmpty()) "全部评论" else "最新评论",
                                npAccent,
                            )
                            commentsUi.latest.forEach { item ->
                                CommentCard(item, false, npFg, npDim, npAccent)
                            }
                        }
                        if (commentsUi.note.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = commentsUi.note,
                                style = MaterialTheme.typography.labelSmall,
                                color = npDim,
                            )
                        }
                        if (commentsUi.hasMore) {
                            Spacer(Modifier.height(6.dp))
                            TextButton(
                                onClick = onLoadMoreComments,
                                enabled = !commentsUi.loading,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(if (commentsUi.loading) "加载中..." else "加载更多评论")
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "评论内容来自 QQ音乐 / 网易云，仅在线展示；不落盘、不上传本机文件。",
                            style = MaterialTheme.typography.labelSmall,
                            color = npDim.copy(alpha = 0.88f),
                        )
                    }
                }
            }
        }

        // ---- 可复用片段：更多菜单（歌名行圆钮与底部图标行共用） ----
        @Composable
        fun MoreMenu(expanded: Boolean, onDismiss: () -> Unit) {
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = onDismiss,
                ) {
                    @Composable fun item(label: String, onClick: () -> Unit) {
                        DropdownMenuItem(
                            text = { Text(label, style = MaterialTheme.typography.bodyMedium) },
                            onClick = { onDismiss(); onClick() },
                        )
                    }
                    item(if (isFavorite) "取消收藏" else "收藏") { onToggleFavorite() }
                    if (canDownload) item("下载到本地") { onDownload() }
                    item("歌曲评论") {
                        scope.launch { pagerState.animateScrollToPage(3) }
                        onLoadComments()
                    }
                    item(if (vinylMode) "切换为方形封面" else "切换为黑胶封面") {
                        vinylMode = !vinylMode
                    }
                    HorizontalDivider()
                    item("音效") { onOpenEffects() }
                    item(if (matchUi.running) "在线匹配中…" else "在线匹配") {
                        showMatch = true
                        matchTitle = song?.title.orEmpty()
                        matchArtist = song?.artist.orEmpty()
                        editQuery = false
                        onMatchOnline(matchTitle, matchArtist)
                    }
                    item("手动搜索歌词") { showManualLyrics = true }
                    item("编辑歌词") { showEditLyrics = true }
                    item("歌曲详情") { onShowDetail() }
                    item(
                        when {
                            sleepWaitPending -> "睡眠定时 · 等当前曲放完"
                            sleepRemainSec != null -> "睡眠定时 · 剩余 " +
                                formatDuration(sleepRemainSec * 1000L)
                            else -> "睡眠定时"
                        }
                    ) { showSleepDialog = true }
                    HorizontalDivider()
                    item("在线设置 / 插件") { onOpenOnlineSettings() }
                }

        }

        // ---- 可复用片段：曲目信息 ----
        @Composable
        fun TrackInfo() {
            AnimatedContent(
                targetState = song,
                transitionSpec = {
                    (
                        fadeIn(animationSpec = tween(320, delayMillis = 70)) +
                            slideInVertically(animationSpec = tween(360, delayMillis = 70)) { it / 5 }
                        ).togetherWith(
                        fadeOut(animationSpec = tween(130)) +
                            slideOutVertically(animationSpec = tween(160)) { -it / 6 }
                    )
                },
                contentAlignment = Alignment.CenterStart,
                label = "trackInfo",
                modifier = Modifier.fillMaxWidth(),
            ) { target ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                Column(
                    horizontalAlignment = Alignment.Start,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = target?.title ?: "还没有播放",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Start,
                        color = npFg,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = target?.let { "${it.artist} · ${it.album}" } ?: "从音乐库里挑一首",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Normal,
                        color = npDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (detail != null || detailLine != null) {
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // 音质胶囊：格式 · 采样率 · 位深，无损且音效全关标注直通
                            val currentDetail = detail
                            if (currentDetail != null) {
                                QualityBadge(
                                    label = com.mucar.player.audio.AudioQualityLabel.label(
                                        format = currentDetail.format,
                                        sampleRateHz = currentDetail.sampleRateHz,
                                        bitsPerSample = currentDetail.bitsPerSample,
                                        bitrateKbps = currentDetail.bitrateKbps,
                                        isLossless = currentDetail.isLossless,
                                        effectsOff = effectsOff,
                                    ),
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            if (detail?.isHiRes == true) HiResBadge()
                            if (detail?.isHiRes == true && detailLine != null) Spacer(Modifier.width(8.dp))
                            if (detailLine != null && target != null) {
                                Text(
                                    text = detailLine,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = npAccent.copy(alpha = 0.9f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                // Apple Music 风 v3：歌名行右侧星标 + 更多小圆钮
                Spacer(Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .glassCircle(fallback = npFg.copy(alpha = 0.20f))
                        .clip(CircleShape)
                        .clickable(onClick = onToggleFavorite),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                        contentDescription = if (isFavorite) "取消收藏" else "收藏",
                        tint = if (isFavorite) MaterialTheme.colorScheme.primary else npFg,
                        modifier = Modifier.size(19.dp),
                    )
                }
                if (canDownload) {
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .glassCircle(fallback = npFg.copy(alpha = 0.20f))
                            .clip(CircleShape)
                            .clickable(onClick = onDownload),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = "下载到本地",
                            tint = npFg,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Box {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .glassCircle(fallback = npFg.copy(alpha = 0.20f))
                            .clip(CircleShape)
                            .clickable { showTitleMoreMenu = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreHoriz,
                            contentDescription = "更多",
                            tint = npFg,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    MoreMenu(
                        expanded = showTitleMoreMenu,
                        onDismiss = { showTitleMoreMenu = false },
                    )
                }
                }
            }
        }

        // ---- 可复用片段：进度条 + 等宽时间 ----
        @Composable
        fun ProgressSection() {
            Slider(
                value = shown,
                onValueChange = { drag = it },
                onValueChangeFinished = {
                    val target = drag
                    drag = null
                    if (target != null && total > 0L) onSeek((target * total).toLong())
                },
                enabled = total > 0L,
                colors = SliderDefaults.colors(
                    thumbColor = npFg,
                    activeTrackColor = npFg.copy(alpha = 0.85f),
                    inactiveTrackColor = npFg.copy(alpha = 0.38f),
                ),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = formatDurationTabular(drag?.let { (it * total).toLong() } ?: position),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFeatureSettings = TABULAR_NUM_FONT_FEATURE,
                    ),
                    color = npDim,
                )
                Text(
                    text = formatDurationTabular(total),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFeatureSettings = TABULAR_NUM_FONT_FEATURE,
                    ),
                    color = npDim,
                )
            }
        }

        // ---- 可复用片段：播放控制 ----
        @Composable
        fun Controls() {
            // Apple Music 风 v3：主行只有上一首/播放/下一首三个大图标；
            // 随机/循环移入队列页顶部（QueueList header）
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onPrevious, modifier = Modifier.size(72.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "上一首",
                        tint = npFg,
                        modifier = Modifier.size(52.dp),
                    )
                }
                Spacer(Modifier.width(28.dp))
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(84.dp)
                        .graphicsLayer {
                            scaleX = playScale
                            scaleY = playScale
                        }
                        .clickable(onClick = onTogglePlay),
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "暂停" else "播放",
                        tint = npFg,
                        modifier = Modifier.size(64.dp),
                    )
                }
                Spacer(Modifier.width(28.dp))
                IconButton(onClick = onNext, modifier = Modifier.size(72.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "下一首",
                        tint = npFg,
                        modifier = Modifier.size(52.dp),
                    )
                }
            }
        }

        // ---- 可复用片段：音量滑杆（Apple Music 标志性布局，控制媒体音量） ----
        @Composable
        fun VolumeSection() {
            val context = LocalContext.current
            val audio = remember(context) {
                context.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
            }
            val maxVol = remember(audio) {
                audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            }
            var volume by remember(audio) {
                mutableFloatStateOf(
                    audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat() / maxVol
                )
            }
            // 音量键实时同步：监听系统音量变化；拖动中不回写，避免回环抖动
            var dragging by remember { mutableStateOf(false) }
            DisposableEffect(context, audio) {
                val observer = object : android.database.ContentObserver(
                    android.os.Handler(android.os.Looper.getMainLooper())
                ) {
                    override fun onChange(selfChange: Boolean) {
                        if (dragging) return
                        val cur = audio.getStreamVolume(
                            android.media.AudioManager.STREAM_MUSIC
                        ).toFloat() / maxVol
                        if (kotlin.math.abs(cur - volume) > 0.001f) volume = cur
                    }
                }
                val resolver = context.contentResolver
                resolver.registerContentObserver(
                    android.provider.Settings.System.CONTENT_URI, true, observer
                )
                onDispose { resolver.unregisterContentObserver(observer) }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.VolumeDown,
                    contentDescription = "音量小",
                    tint = npDim,
                    modifier = Modifier.size(18.dp),
                )
                Slider(
                    value = volume,
                    onValueChange = { v ->
                        dragging = true
                        volume = v
                        audio.setStreamVolume(
                            android.media.AudioManager.STREAM_MUSIC,
                            (v * maxVol).toInt().coerceIn(0, maxVol),
                            0,
                        )
                    },
                    onValueChangeFinished = { dragging = false },
                    colors = SliderDefaults.colors(
                        thumbColor = npFg,
                        activeTrackColor = npFg.copy(alpha = 0.85f),
                        inactiveTrackColor = npFg.copy(alpha = 0.38f),
                    ),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                )
                Icon(
                    Icons.Rounded.VolumeUp,
                    contentDescription = "音量大",
                    tint = npDim,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        // ---- 可复用片段：底部图标行（歌词 / 队列 / 更多），无文字标签 ----
        @Composable
        fun BottomIconRow() {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = {
                        scope.launch {
                            pagerState.animateScrollToPage(if (pagerState.currentPage == 2) 1 else 2)
                        }
                    },
                    modifier = Modifier.size(48.dp)
                        .glassCircle(fallback = npFg.copy(alpha = 0.20f))
                        .clip(CircleShape),
                ) {
                    Icon(
                        Icons.Rounded.Lyrics,
                        contentDescription = "歌词",
                        tint = if (pagerState.currentPage == 2) npFg else npDim,
                        modifier = Modifier.size(24.dp),
                    )
                }
                IconButton(
                    onClick = {
                        scope.launch {
                            pagerState.animateScrollToPage(if (pagerState.currentPage == 0) 1 else 0)
                        }
                    },
                    modifier = Modifier.size(48.dp)
                        .glassCircle(fallback = npFg.copy(alpha = 0.20f))
                        .clip(CircleShape),
                ) {
                    Icon(
                        Icons.Rounded.QueueMusic,
                        contentDescription = "队列",
                        tint = if (pagerState.currentPage == 0) npFg else npDim,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Box {
                    IconButton(
                        onClick = { showMoreMenu = true },
                        modifier = Modifier.size(48.dp)
                            .glassCircle(fallback = npFg.copy(alpha = 0.20f))
                            .clip(CircleShape),
                    ) {
                        Icon(
                            Icons.Rounded.MoreHoriz,
                            contentDescription = "更多",
                            tint = npDim,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    MoreMenu(
                        expanded = showMoreMenu,
                        onDismiss = { showMoreMenu = false },
                    )
                }
            }
        }

        if (profile.isLandscape) {
            // ===== 横屏「专辑流」：左封面+信息，右歌词+进度+控制+动作条 =====
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .hyperOsTopSafe()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp),
            ) {
                TopBar()
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    // 左：封面（专辑流主体）+ 曲目信息
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        CoverArt(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false),
                        )
                        Spacer(Modifier.height(12.dp))
                        TrackInfo()
                    }
                    // 右：歌词 / 进度 / 控制 / 动作条
                    Column(
                        modifier = Modifier
                            .weight(1.15f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        when (pagerState.currentPage) {
                            0 -> QueueList(
                                queue = queue,
                                currentIndex = currentIndex,
                                onJump = onJumpQueue,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                showCount = true,
                                shuffle = shuffle,
                                repeatMode = repeatMode,
                                onToggleShuffle = onToggleShuffle,
                                onCycleRepeat = onCycleRepeat,
                            )
                            2 -> LyricsPanel(modifier = Modifier.fillMaxWidth().weight(1f))
                            3 -> CommentsPanel(modifier = Modifier.fillMaxWidth().weight(1f))
                            else -> Spacer(Modifier.weight(1f))
                        }
                        ProgressSection()
                        Controls()
                        VolumeSection()
                        BottomIconRow()
                    }
                }
            }
        } else {
            // ===== 竖屏：封面与歌词左右滑动，进度/控制/动作条固定底部 =====
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .hyperOsTopSafe()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp),
            ) {
                TopBar()
                Spacer(Modifier.height(8.dp))

                Column(modifier = Modifier.weight(1f)) {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize(),
                    ) { page ->
                        when (page) {
                            0 -> QueueList(
                                queue = queue,
                                currentIndex = currentIndex,
                                onJump = onJumpQueue,
                                modifier = Modifier.fillMaxSize(),
                                showCount = true,
                                shuffle = shuffle,
                                repeatMode = repeatMode,
                                onToggleShuffle = onToggleShuffle,
                                onCycleRepeat = onCycleRepeat,
                            )
                            1 -> CoverArt(Modifier.fillMaxSize())
                            2 -> Column(Modifier.fillMaxSize()) {
                                // Apple Music 风 v3：歌词页顶部小封面 + 歌名/歌手，歌词从上三分之一开始
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    AlbumArt(song = song, modifier = Modifier.size(52.dp), corner = 8.dp)
                                    Spacer(Modifier.width(14.dp))
                                    Column {
                                        Text(
                                            text = song?.title ?: "还没有播放",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = npFg,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = song?.artist ?: "",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = npDim,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                LyricsPanel(Modifier.fillMaxWidth().weight(1f))
                            }
                            3 -> CommentsPanel(Modifier.fillMaxSize())
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                TrackInfo()
                Spacer(Modifier.height(20.dp))
                ProgressSection()
                Spacer(Modifier.height(8.dp))
                Controls()
                VolumeSection()
                BottomIconRow()
            }
        }
    }

    if (showSleepDialog) {
        AlertDialog(
            onDismissRequest = { showSleepDialog = false },
            title = { Text("睡眠定时") },
            text = {
                Column {
                    if (sleepWaitPending) {
                        Text(
                            text = "定时已到点，等当前曲放完再暂停（下一首不会开始）。",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = {
                            onSleepCancel()
                            showSleepDialog = false
                        }) {
                            Text("取消等待，继续播放")
                        }
                    } else if (sleepRemainSec != null) {
                        Text(
                            text = "剩余 ${formatDuration(sleepRemainSec * 1000L)}，" +
                                if (sleepWaitTrackEnd) {
                                    "到点等当前曲放完再暂停。"
                                } else {
                                    "到点自动暂停播放。"
                                },
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = {
                            onSleepCancel()
                            showSleepDialog = false
                        }) {
                            Text("取消定时")
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(15, 30, 45, 60, 90).forEach { min ->
                            TextButton(onClick = {
                                onSleepStart(min)
                                showSleepDialog = false
                            }) {
                                Text(
                                    if (min == sleepDefaultMinutes) "$min·默认" else "$min",
                                    fontWeight = if (min == sleepDefaultMinutes) {
                                        FontWeight.Bold
                                    } else {
                                        FontWeight.Normal
                                    },
                                )
                            }
                        }
                    }
                    Text(
                        text = "选择分钟后，到点自动暂停播放",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                            .clickable {
                                onSleepWaitTrackEndChange(!sleepWaitTrackEnd)
                            },
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "等当前曲放完再停",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                "到点不立刻暂停，当前这首播完再停",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        BrandSwitch(
                            checked = sleepWaitTrackEnd,
                            onCheckedChange = onSleepWaitTrackEndChange,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSleepDialog = false }) { Text("关闭") }
            },
        )
    }

    if (showOffsetDialog) {
        LyricOffsetDialog(
            offsetMs = lyricOffset,
            onNudge = onNudgeOffset,
            onReset = onResetOffset,
            onApplyAll = onApplyOffsetToAll,
            onDismiss = { showOffsetDialog = false },
        )
    }

    if (showManualLyrics && song != null) {
        ManualLyricsDialog(
            song = song,
            onDismiss = { showManualLyrics = false },
            onSaved = onLyricsSaved,
        )
    }
    if (showEditLyrics && song != null) {
        EditLyricsDialog(
            song = song,
            currentLyrics = lyrics,
            onDismiss = { showEditLyrics = false },
            onSaved = onLyricsSaved,
        )
    }
    if (showMatch) {
        OnlineMatchDialog(
            ui = matchUi,
            song = song,
            queryTitle = matchTitle,
            queryArtist = matchArtist,
            editQuery = editQuery,
            onQueryTitle = { matchTitle = it },
            onQueryArtist = { matchArtist = it },
            onToggleEdit = { editQuery = !editQuery },
            onRetry = { onMatchOnline(matchTitle, matchArtist) },
            onOpenSettings = {
                showMatch = false
                onDismissMatch()
                onOpenOnlineSettings()
            },
            onDismiss = {
                showMatch = false
                onDismissMatch()
            },
        )
    }
}

/**
 * 3.4.10：无损音质胶囊（借鉴 LMplayer 的「FLAC 无损」标签，MuCar 自有实现）。
 * 只在SongDetail 判定为无损（FLAC/WAV/ALAC/APE）时显示，格式名取文件扩展名。
 */
@Composable
private fun QualityBadge(label: String) {
    val accent = LocalAccent.current.accent
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(accent.copy(alpha = 0.16f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = accent,
        )
    }
}

/**
 * 歌词对轴入口：右上角小胶囊，只显示当前偏移，点开才出现调整面板。
 * 原来的整条按钮栏太占地方，把歌词挤掉一行。
 */
@Composable
private fun OffsetBadge(
    offsetMs: Long,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val accent = LocalAccent.current.accent
    val fg = Color(0xFFF5F5F7)
    val dim = Color(0xFFC2C2C8)
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(fg.copy(alpha = 0.09f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (offsetMs == 0L) "对轴" else "%+.1fs".format(offsetMs / 1000f),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = if (offsetMs == 0L) dim else accent,
        )
    }
}

/**
 * 歌词时间轴微调。
 * 「＋」把歌词整体提前（歌还没唱到、词先到），「−」延后；按歌曲单独记住。
 */
@Composable
private fun LyricOffsetDialog(
    offsetMs: Long,
    onNudge: (Long) -> Unit,
    onReset: () -> Unit,
    onApplyAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("歌词对轴") },
        text = {
            Column {
                Text(
                    text = "当前偏移 %+.1fs".format(offsetMs / 1000f),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (offsetMs == 0L) MaterialTheme.colorScheme.onSurfaceVariant else LocalAccent.current.accent,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "歌词比歌声早 -> 点'−'；歌词比歌声晚 -> 点'＋'。按歌曲单独记住。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DialogOffsetChip("−0.5") { onNudge(-500L) }
                    DialogOffsetChip("−0.1") { onNudge(-100L) }
                    DialogOffsetChip("+0.1") { onNudge(100L) }
                    DialogOffsetChip("+0.5") { onNudge(500L) }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DialogOffsetChip("归零") { onReset() }
                    DialogOffsetChip("应用到全部") { onApplyAll() }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成") }
        },
    )
}

@Composable
private fun DialogOffsetChip(text: String, onClick: () -> Unit) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.clickable(onClick = onClick),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

/**
 * 播放页「在线匹配」结果面板。
 * 借鉴 SongSync / Halcyon 的单曲手动搜索：三项结果分开显示 + 允许改检索词重查，
 * 而不是只给一句「完成/失败」。
 */
@Composable
private fun OnlineMatchDialog(
    ui: com.mucar.player.OnlineMatchUi,
    song: Song?,
    queryTitle: String,
    queryArtist: String,
    editQuery: Boolean,
    onQueryTitle: (String) -> Unit,
    onQueryArtist: (String) -> Unit,
    onToggleEdit: () -> Unit,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("在线匹配") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    text = song?.title ?: "当前没有播放的歌曲",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "一次补齐：同步歌词 · 封面 · 年份与流派",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))

                when {
                    ui.running -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "正在查 QQ音乐 与网易云...",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    ui.disabled -> {
                        Text(text = ui.note, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onOpenSettings) { Text("去设置开启") }
                    }
                    ui.aborted -> Text(text = ui.note, style = MaterialTheme.typography.bodySmall)
                    ui.finished -> {
                        MatchResultRow("歌词", ui.lyricLine, ui.lyricLine != "未找到")
                        MatchResultRow(
                            label = "封面",
                            value = ui.coverLine +
                                if (ui.storefront != null) "(" + (when (ui.storefront) {
                                    "163" -> "网易云"
                                    "QQ" -> "QQ音乐"
                                    else -> ui.storefront
                                }) + ")" else "",
                            ok = ui.coverLine == "已找到",
                        )
                        MatchResultRow("详情", ui.detailLine, ui.detailLine != "未找到")
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = ui.note,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (ui.finished && !ui.disabled && !ui.aborted) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "检索词：$queryTitle / $queryArtist",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(onClick = onToggleEdit) {
                        Text(if (editQuery) "收起关键词" else "换个关键词")
                    }
                    if (editQuery) {
                        OutlinedTextField(
                            value = queryTitle,
                            onValueChange = onQueryTitle,
                            label = { Text("歌名") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = queryArtist,
                            onValueChange = onQueryArtist,
                            label = { Text("歌手") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "文件名带括号、译名或'- 歌手'时手填更准；只影响这次检索，不改曲库里的标签。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = onRetry) { Text("按这个重查") }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    text = "来源 QQ音乐 / 网易云(歌词、封面、详情)，免费无账号。结果缓存在手机里，断网仍可用；内嵌歌词与同名 .lrc 始终优先于在线补全。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onRetry,
                enabled = !ui.running && !ui.disabled,
            ) { Text("重新匹配") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

@Composable
private fun MatchResultRow(label: String, value: String, ok: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (ok) "·" else "—",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = if (ok) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(22.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.width(40.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = if (ok) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------- 播放页评论组件（3.2.0） ----------

@Composable
private fun CommentSectionLabel(text: String, accent: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(width = 3.dp, height = 14.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(accent),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = Color(0xFFF5F5F7),
        )
    }
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun CommentCard(
    item: QqStore.CommentItem,
    isHot: Boolean,
    fg: Color,
    dim: Color,
    accent: Color,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 9.dp),
    ) {
        CommentAvatar(url = item.avatarUrl, nick = item.nick, accent = accent)
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.nick,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = fg.copy(alpha = 0.92f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (isHot) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "热评",
                        style = MaterialTheme.typography.labelSmall,
                        color = accent,
                    )
                }
            }
            if (item.timeSec > 0L || item.platform.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (item.timeSec > 0L) {
                        "${formatCommentTime(item.timeSec)} · ${item.platform}"
                    } else {
                        item.platform
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = dim,
                )
            }
            if (item.replyTo != null) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "回复 @${item.replyTo}",
                    style = MaterialTheme.typography.labelSmall,
                    color = accent.copy(alpha = 0.85f),
                )
            }
            Spacer(Modifier.height(5.dp))
            Text(
                text = item.content,
                style = MaterialTheme.typography.bodySmall,
                color = fg.copy(alpha = 0.88f),
            )
            if (item.likeCount > 0) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Rounded.Favorite,
                        contentDescription = null,
                        tint = accent.copy(alpha = 0.85f),
                        modifier = Modifier.size(13.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = item.likeCount.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = dim,
                    )
                }
            }
        }
    }
}

/** 头像走短时内存缓存；下载失败时退回昵称首字，不留空白 */
@Composable
private fun CommentAvatar(url: String?, nick: String, accent: Color) {
    var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        bitmap = null
        val bytes = CommentStore.avatarBytes(url)
        bitmap = bytes?.let {
            runCatching {
                com.mucar.player.data.BitmapDecode.decodeSampled(it, 128)
            }.getOrNull()?.asImageBitmap()
        }
    }
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = nick.trim().take(1).ifBlank { "匿" },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = accent,
            )
        }
    }
}

private fun formatCommentTime(sec: Long): String {
    if (sec <= 0L) return ""
    val ms = sec * 1000L
    val now = System.currentTimeMillis()
    val dayFmt = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.CHINA)
    val d = java.util.Date(ms)
    val hm = java.text.SimpleDateFormat("HH:mm", java.util.Locale.CHINA).format(d)
    return when (dayFmt.format(d)) {
        dayFmt.format(java.util.Date(now)) -> "今天 $hm"
        dayFmt.format(java.util.Date(now - 86_400_000L)) -> "昨天 $hm"
        else -> java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA).format(d)
    }
}
