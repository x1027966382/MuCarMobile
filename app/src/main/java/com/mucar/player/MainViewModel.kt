package com.mucar.player

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import com.mucar.player.audio.EffectState
import com.mucar.player.data.CurrentArtwork
import com.mucar.player.data.Lyrics
import com.mucar.player.data.LyricsProvider
import com.mucar.player.data.Playlist
import com.mucar.player.data.PlaylistStore
import com.mucar.player.data.parseLocalPlaylist
import com.mucar.player.data.MusicRepository
import com.mucar.player.data.Prefs
import com.mucar.player.data.Song
import com.mucar.player.data.online.CommentStore
import com.mucar.player.data.online.QqStore
import com.mucar.player.data.toMediaItem
import com.mucar.player.player.PlaybackService
import com.mucar.player.player.PlayerHolder
import com.mucar.player.player.SessionState
import com.mucar.player.widget.FloatingLyrics
import com.mucar.player.widget.MuCarWidgetProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random
class MainViewModel(app: Application) : AndroidViewModel(app) {

    internal val repository = MusicRepository(app)
    internal val player: ExoPlayer = PlayerHolder.init(app)
    internal val effects = PlayerHolder.effects

    // ---------- 媒体库 ----------

    internal val _rawSongs = MutableStateFlow<List<Song>>(emptyList())
    internal val _sortMode = MutableStateFlow(Prefs.sortMode)

    val sortMode: StateFlow<Int> = _sortMode.asStateFlow()

    internal val _playlistSortMode = MutableStateFlow(Prefs.playlistSortMode)
    val playlistSortMode: StateFlow<Int> = _playlistSortMode.asStateFlow()

    val songs: StateFlow<List<Song>> = combine(_rawSongs, _sortMode) { list, mode ->
        sortList(list, mode)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    internal val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    // ---------- 收藏 ----------

    internal val _favorites = MutableStateFlow(Prefs.favoriteIds())
    val favorites: StateFlow<Set<Long>> = _favorites.asStateFlow()

    internal val _favOnly = MutableStateFlow(false)
    val favOnly: StateFlow<Boolean> = _favOnly.asStateFlow()

    // ---------- 播放状态 ----------

    internal val _queue = MutableStateFlow<List<Song>>(emptyList())
    val queue: StateFlow<List<Song>> = _queue.asStateFlow()

    internal val _index = MutableStateFlow(-1)
    val currentIndex: StateFlow<Int> = _index.asStateFlow()

    val currentSong: StateFlow<Song?> = combine(_queue, _index) { q, i ->
        q.getOrNull(i)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    internal val _isPlaying = MutableStateFlow(false)
    /** 会话恢复/接管单例播放器只做一次（须在 init 同步状态前声明，见 syncPlaybackStateFromPlayer） */
    internal var restoredOnce = false
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    /** 3.4.17：当前是否在线播放（http 直链）；在线时通知栏等走本地元数据 + http uri */
    internal val _isOnlinePlay = MutableStateFlow(false)
    val isOnlinePlay: StateFlow<Boolean> = _isOnlinePlay.asStateFlow()

    internal val _onlineStatus = MutableStateFlow("")
    val onlineStatus: StateFlow<String> = _onlineStatus.asStateFlow()

    /** 在线曲目目录（收藏/最近播放的负 id 还原源），与本地曲库混排展示。 */
    internal val _onlineSongs = MutableStateFlow(
        com.mucar.player.data.online.OnlineTrackStore.load()
    )
    val onlineSongs: StateFlow<List<Song>> = _onlineSongs.asStateFlow()

    internal val onlineRetryCounts = java.util.concurrent.ConcurrentHashMap<Long, Int>()
    internal var onlineConsecutiveFailures = 0

    // 在线解析协程跟踪（1.4.14）：切歌/点新歌取消上一首未完成的竞速，
    // 多首歌竞速不再并发抢资源。当前曲目与预热下一首分开记，
    // 预热不取消当前，当前的新解析取消旧预热。
    internal var onlineResolveJob: Job? = null
    internal var onlineResolveUri: String? = null
    internal var onlinePrewarmJob: Job? = null
    internal var onlinePrewarmUri: String? = null
    internal var onlinePrewarmWaitJob: Job? = null

    internal val _position = MutableStateFlow(0L)
    val position: StateFlow<Long> = _position.asStateFlow()

    internal val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration.asStateFlow()

    internal val _shuffle = MutableStateFlow(false)
    val shuffle: StateFlow<Boolean> = _shuffle.asStateFlow()

    /** 上次随机播放的起始歌曲 id，连点随机时避开同一首。 */
    internal var lastShuffleStartId: Long = -1L

    internal val _repeat = MutableStateFlow(Player.REPEAT_MODE_OFF)
    val repeatMode: StateFlow<Int> = _repeat.asStateFlow()

    /** 正在后台拉取 Navidrome 全库播放队列 */
    internal val _subsonicPlayLoading = MutableStateFlow(false)
    val subsonicPlayLoading: StateFlow<Boolean> = _subsonicPlayLoading.asStateFlow()

    /**
     * 播放会话号：每次 play() 递增。Navidrome 后台补全队列时带上发起时的 session，
     * 若期间用户又点了别的歌/退出导致 session 变化，旧补全过程自动放弃，避免污染新队列。
     */
    internal var playSession = 0
    internal var subsonicFillJob: kotlinx.coroutines.Job? = null

    // ---------- 歌词 ----------

    internal val _lyrics = MutableStateFlow<Lyrics?>(null)
    val lyrics: StateFlow<Lyrics?> = _lyrics.asStateFlow()

    /** 上一次「真正切歌」的 mediaId，用来区分歌词刷新元数据带来的伪切歌回调 */
    internal var lastTransitionMediaId: String = ""
    internal var artworkJob: Job? = null
    internal var artworkKey: String? = null
    // Navidrome scrobble 状态：当前曲目 (serverId, songId, 开始时刻)，每首只上报一次
    internal var scrobbleTarget: Triple<Long, String, Long>? = null
    internal var scrobbleSubmitted: Boolean = false
    internal var scrobbleLastPosMs: Long = 0L
    internal var scrobbleLastDurMs: Long = 0L
    internal var lyricsForId: Long = -1
    /** 当前在线详情属于哪首歌，防止切歌后旧结果覆盖新歌（-1 = 无） */
    internal var onlineDetailSongId: Long = -1L

    /** 当前歌曲的歌词时间轴偏移（ms，正=提前） */
    internal val _lyricOffset = MutableStateFlow(0L)
    val lyricOffset: StateFlow<Long> = _lyricOffset.asStateFlow()

    // ---------- 睡眠定时 ----------

    internal val _sleepRemainSec = MutableStateFlow<Int?>(null)
    val sleepRemainSec: StateFlow<Int?> = _sleepRemainSec.asStateFlow()
    internal var sleepJob: Job? = null

    /** 睡眠定时到点等当前曲放完再停（偏好，设置页/播放页对话框共用） */
    internal val _sleepWaitTrackEnd = MutableStateFlow(Prefs.sleepWaitTrackEnd)
    val sleepWaitTrackEnd: StateFlow<Boolean> = _sleepWaitTrackEnd.asStateFlow()

    /** 定时已到点、正等当前曲放完（UI 显示「等当前曲放完」） */
    internal val _sleepWaitPending = MutableStateFlow(false)
    val sleepWaitPending: StateFlow<Boolean> = _sleepWaitPending.asStateFlow()

    /** 移动网络播放/下载开关（默认开，见 CellularPolicy） */
    internal val _cellularPlayAllowed = MutableStateFlow(Prefs.cellularPlayAllowed)
    val cellularPlayAllowed: StateFlow<Boolean> = _cellularPlayAllowed.asStateFlow()
    internal val _cellularDownloadAllowed =
        MutableStateFlow(Prefs.cellularDownloadAllowed)
    val cellularDownloadAllowed: StateFlow<Boolean> =
        _cellularDownloadAllowed.asStateFlow()

    /** 同时播放：不抢占音频焦点（见 Prefs.allowSimultaneousPlay） */
    internal val _allowSimultaneousPlay = MutableStateFlow(Prefs.allowSimultaneousPlay)
    val allowSimultaneousPlay: StateFlow<Boolean> =
        _allowSimultaneousPlay.asStateFlow()

    // ---------- 音效 ----------

    val effectState: StateFlow<EffectState> = effects.state
    val customEffectProfiles = effects.customProfiles

    // ---------- 主题 ----------

    internal val _dynamicColor = MutableStateFlow(Prefs.dynamicColor)
    val dynamicColor: StateFlow<Boolean> = _dynamicColor.asStateFlow()

    internal val _lyricsColor = MutableStateFlow(Prefs.lyricsColor)
    val lyricsColor: StateFlow<Int> = _lyricsColor.asStateFlow()

    internal val _floatingLyrics = MutableStateFlow(Prefs.floatingLyrics)
    val floatingLyrics: StateFlow<Boolean> = _floatingLyrics.asStateFlow()

    internal val _focusNotification = MutableStateFlow(Prefs.focusNotification)
    val focusNotification: StateFlow<Boolean> = _focusNotification.asStateFlow()

    internal val _restoreLastSession = MutableStateFlow(Prefs.restoreLastSession)
    val restoreLastSession: StateFlow<Boolean> = _restoreLastSession.asStateFlow()

    /** 歌曲之间衔接的秒数，0 = 关闭 */
    internal val _crossfadeSeconds = MutableStateFlow(Prefs.crossfadeSeconds)
    val crossfadeSeconds: StateFlow<Int> = _crossfadeSeconds.asStateFlow()

    /** 衔接方式：直接切换 / 淡出淡入 / 混音 */
    internal val _transitionMode = MutableStateFlow(Prefs.transitionMode)
    val transitionMode: StateFlow<Int> = _transitionMode.asStateFlow()

    fun setCrossfadeSeconds(seconds: Int) {
        val v = seconds.coerceIn(0, 12)
        Prefs.crossfadeSeconds = v
        _crossfadeSeconds.value = v
        // 改时长/关掉时如果正在过渡，立刻收手，别让两首歌继续叠着
        com.mucar.player.player.CrossfadeEngine.cancel()
    }

    fun setTransitionMode(mode: Int) {
        val v = mode.coerceIn(0, 2)
        // 先撤掉正在进行的过渡，再改方式：否则会留下一个还在出声的次级播放器
        com.mucar.player.player.CrossfadeEngine.cancel()
        Prefs.transitionMode = v
        _transitionMode.value = v
        // 老版本可能把时长调成过 0，切到会出声的模式时给个默认值，否则看上去"没反应"
        if (v != Prefs.TRANSITION_CUT && Prefs.crossfadeSeconds <= 0) {
            Prefs.crossfadeSeconds = 3
            _crossfadeSeconds.value = 3
        }
    }

    fun transitionModeName(): String = Prefs.transitionModeName(_transitionMode.value)

    /** 智能混音：对拍切入 + EQ 交接，分析不稳自动回退普通交叉 */
    internal val _autoMix = MutableStateFlow(Prefs.autoMix)
    val autoMix: StateFlow<Boolean> = _autoMix.asStateFlow()

    fun setAutoMix(enabled: Boolean) {
        Prefs.autoMix = enabled
        _autoMix.value = enabled
        com.mucar.player.player.CrossfadeEngine.cancel()
    }

    /** 智能混音强度档：选档同步交叉时长到该档默认值，曲线/节拍门槛随档生效。 */
    internal val _autoMixStrength = MutableStateFlow(Prefs.autoMixStrength)
    val autoMixStrength: StateFlow<Int> = _autoMixStrength.asStateFlow()

    /** 场景推荐天气（code to tempC）；声明靠前保证 init/homeRecommendations 初始化顺序安全。 */
    internal val _sceneWeather = MutableStateFlow<Pair<Int, Int>?>(
        if (Prefs.weatherEnabled) {
            com.mucar.player.data.WeatherStore.cached()?.let { it.code to it.tempC }
        } else {
            null
        },
    )
    val sceneWeather: StateFlow<Pair<Int, Int>?> = _sceneWeather.asStateFlow()

    /**
     * 本周听歌报告（1.4.6）：实际出声时长按天×歌手聚合（ListeningStore），
     * ticker 累加、30 秒/暂停/换歌手时落盘并刷新这里，首页卡片只消费。
     */
    internal val _weeklyReport = MutableStateFlow(
        com.mucar.player.data.ListeningStore.report(),
    )
    val weeklyReport: StateFlow<com.mucar.player.data.ListeningLog.Report> =
        _weeklyReport.asStateFlow()

    /** 待落盘的实际听歌时长（ms）与其歌手；只在主线程 ticker/回调里改。 */
    internal var pendingListenMs = 0L
    internal var pendingListenArtist = ""

    /** 把累计的实际听歌时长写入日志并刷新周报；无累计时只刷新周报（跨周/切档案）。 */
    internal fun flushListening() {
        val ms = pendingListenMs
        val artist = pendingListenArtist
        pendingListenMs = 0L
        _weeklyReport.value =
            com.mucar.player.data.ListeningStore.record(artist, ms)
    }

    /** 首页天气开关 / 睡眠定时默认 / 倍速默认（设置页） */
    internal val _weatherEnabled = MutableStateFlow(Prefs.weatherEnabled)
    val weatherEnabled: StateFlow<Boolean> = _weatherEnabled.asStateFlow()

    fun setWeatherEnabled(enabled: Boolean) {
        Prefs.weatherEnabled = enabled
        _weatherEnabled.value = enabled
        if (enabled) {
            _sceneWeather.value =
                com.mucar.player.data.WeatherStore.cached()?.let { it.code to it.tempC }
            refreshSceneWeather()
        } else {
            // 关掉立刻让场景歌单退回纯时段，不留旧天气标题
            _sceneWeather.value = null
        }
    }

    internal val _sleepTimerDefault = MutableStateFlow(Prefs.sleepTimerDefaultMinutes)
    val sleepTimerDefault: StateFlow<Int> = _sleepTimerDefault.asStateFlow()
    internal var sleepDefaultApplied = false

    fun setSleepTimerDefault(minutes: Int) {
        val v = com.mucar.player.data.PlaybackDefaults.normalizeSleepMinutes(minutes)
        Prefs.sleepTimerDefaultMinutes = v
        _sleepTimerDefault.value = v
    }

    internal val _playbackSpeedDefault = MutableStateFlow(Prefs.playbackSpeedDefault)
    val playbackSpeedDefault: StateFlow<Float> = _playbackSpeedDefault.asStateFlow()

    fun setPlaybackSpeedDefault(speed: Float) {
        val v = com.mucar.player.data.PlaybackDefaults.normalizeSpeed(speed)
        Prefs.playbackSpeedDefault = v
        _playbackSpeedDefault.value = v
        runCatching { player.setPlaybackSpeed(v) }
    }

    // 曲库健康 / 批量补全状态（逻辑在 MainViewModelHealth.kt）
    internal val _libraryHealth = MutableStateFlow(com.mucar.player.data.LibraryHealthUi())
    val libraryHealth: StateFlow<com.mucar.player.data.LibraryHealthUi> = _libraryHealth.asStateFlow()
    internal var healthScanJob: Job? = null
    internal val _batchFill = MutableStateFlow(com.mucar.player.data.BatchFillUi())
    val batchFill: StateFlow<com.mucar.player.data.BatchFillUi> = _batchFill.asStateFlow()
    internal var batchFillJob: Job? = null

    fun setAutoMixStrength(level: Int) {
        val params = com.mucar.player.audio.AutoMixStrength.params(level)
        Prefs.autoMixStrength = params.level
        _autoMixStrength.value = params.level
        Prefs.crossfadeSeconds = params.crossfadeSeconds
        _crossfadeSeconds.value = params.crossfadeSeconds
        com.mucar.player.player.CrossfadeEngine.cancel()
    }

    /** 整张专辑内不做交叉（Apple Music 行为） */
    internal val _albumGapless = MutableStateFlow(Prefs.albumGapless)
    val albumGapless: StateFlow<Boolean> = _albumGapless.asStateFlow()

    fun setAlbumGapless(enabled: Boolean) {
        Prefs.albumGapless = enabled
        _albumGapless.value = enabled
        com.mucar.player.player.CrossfadeEngine.cancel()
    }

    // ---------- 耳机 / 蓝牙 ----------

    internal val _headsetButtons = MutableStateFlow(Prefs.headsetButtons)
    val headsetButtons: StateFlow<Boolean> = _headsetButtons.asStateFlow()

    internal val _pauseOnBtDisconnect = MutableStateFlow(Prefs.pauseOnBtDisconnect)
    val pauseOnBtDisconnect: StateFlow<Boolean> = _pauseOnBtDisconnect.asStateFlow()

    /** 在线补全查到的详情（专辑 / 年份 / 流派），播放页和设置页用 */
    internal val _onlineDetail = MutableStateFlow<com.mucar.player.data.online.OnlineStore.Result?>(null)
    val onlineDetail: StateFlow<com.mucar.player.data.online.OnlineStore.Result?> =
        _onlineDetail.asStateFlow()

    internal val _resumeOnBtReconnect = MutableStateFlow(Prefs.resumeOnBtReconnect)
    val resumeOnBtReconnect: StateFlow<Boolean> = _resumeOnBtReconnect.asStateFlow()

    // ---------- 在线补全 ----------

    internal val _onlineMatch = MutableStateFlow(OnlineMatchUi())
    val onlineMatch: StateFlow<OnlineMatchUi> = _onlineMatch.asStateFlow()
    internal var onlineMatchJob: Job? = null

    // 3.2.0：播放页评论（QQ音乐单源，只在联网时加载）
    internal val _comments = MutableStateFlow(CommentsUi())
    val comments: StateFlow<CommentsUi> = _comments.asStateFlow()
    internal var commentsJob: Job? = null

    /** 刮削状态，设置页「在线补全」区块展示；移动网络下同样生效，不做 Wi-Fi 限制 */
    internal val _scrapeStatus = MutableStateFlow("")
    val scrapeStatus: StateFlow<String> = _scrapeStatus.asStateFlow()
    internal var scrapeJob: Job? = null
    /** 下一首补全预热任务：切歌时一并取消，不再裸 launch 堆积 */
    internal var prewarmJob: Job? = null

    internal val _onlineEnabled = MutableStateFlow(Prefs.onlineEnabled)
    val onlineEnabled: StateFlow<Boolean> = _onlineEnabled.asStateFlow()

    internal val _onlineAutoLyrics = MutableStateFlow(Prefs.onlineAutoLyrics)
    val onlineAutoLyrics: StateFlow<Boolean> = _onlineAutoLyrics.asStateFlow()

    internal val _onlineAutoCover = MutableStateFlow(Prefs.onlineAutoCover)
    val onlineAutoCover: StateFlow<Boolean> = _onlineAutoCover.asStateFlow()

    fun setOnlineEnabled(enabled: Boolean) {
        Prefs.onlineEnabled = enabled
        _onlineEnabled.value = enabled
    }

    fun setOnlineAutoLyrics(enabled: Boolean) {
        Prefs.onlineAutoLyrics = enabled
        _onlineAutoLyrics.value = enabled
        if (enabled) {
            _queue.value.getOrNull(_index.value)?.let { song ->
                if (_lyrics.value == null) {
                    lyricsForId = -1L
                    loadLyrics(song)
                }
            }
        }
    }

    fun setOnlineAutoCover(enabled: Boolean) {
        Prefs.onlineAutoCover = enabled
        _onlineAutoCover.value = enabled
        if (enabled) _queue.value.getOrNull(_index.value)?.let { ensureOnlineMeta(it) }
    }

    fun setHeadsetButtons(enabled: Boolean) {
        Prefs.headsetButtons = enabled
        _headsetButtons.value = enabled
        // 关掉的瞬间把还挂着的单击作废，别一秒后自己暂停一下
        com.mucar.player.player.MediaButtons.cancelPending()
    }

    fun setPauseOnBtDisconnect(enabled: Boolean) {
        Prefs.pauseOnBtDisconnect = enabled
        _pauseOnBtDisconnect.value = enabled
    }

    fun setResumeOnBtReconnect(enabled: Boolean) {
        Prefs.resumeOnBtReconnect = enabled
        _resumeOnBtReconnect.value = enabled
    }

    // ---------- 系统播放界面歌词 ----------

    internal val _lyricInNotification = MutableStateFlow(Prefs.lyricInNotification)
    val lyricInNotification: StateFlow<Boolean> = _lyricInNotification.asStateFlow()

    internal val _lyricReplaceArtist = MutableStateFlow(Prefs.lyricReplaceArtist)
    val lyricReplaceArtist: StateFlow<Boolean> = _lyricReplaceArtist.asStateFlow()

    internal val _lyricToBluetooth = MutableStateFlow(Prefs.lyricToBluetooth)
    val lyricToBluetooth: StateFlow<Boolean> = _lyricToBluetooth.asStateFlow()

    internal val _lyricLockscreenPriorityOnBluetooth = MutableStateFlow(Prefs.lyricLockscreenPriorityOnBluetooth)
    val lyricLockscreenPriorityOnBluetooth: StateFlow<Boolean> = _lyricLockscreenPriorityOnBluetooth.asStateFlow()

    fun setLyricLockscreenPriorityOnBluetooth(enabled: Boolean) {
        Prefs.lyricLockscreenPriorityOnBluetooth = enabled
        _lyricLockscreenPriorityOnBluetooth.value = enabled
        com.mucar.player.player.SystemLyrics.reapply(getApplication())
    }

    fun setLyricInNotification(enabled: Boolean) {
        Prefs.lyricInNotification = enabled
        _lyricInNotification.value = enabled
        com.mucar.player.player.SystemLyrics.reapply(getApplication())
    }

    fun setLyricReplaceArtist(enabled: Boolean) {
        Prefs.lyricReplaceArtist = enabled
        _lyricReplaceArtist.value = enabled
        com.mucar.player.player.SystemLyrics.reapply(getApplication())
    }

    fun setLyricToBluetooth(enabled: Boolean) {
        Prefs.lyricToBluetooth = enabled
        _lyricToBluetooth.value = enabled
        com.mucar.player.player.SystemLyrics.reapply(getApplication())
    }

    internal fun systemLyricsEnabled(): Boolean =
        _lyricInNotification.value || _lyricReplaceArtist.value || _lyricToBluetooth.value

    fun setFocusNotification(enabled: Boolean) {
        Prefs.focusNotification = enabled
        _focusNotification.value = enabled
    }

    fun notificationStatus(): String = com.mucar.player.player.NotificationDiag.status(getApplication())

    fun postTestNotification() = com.mucar.player.player.NotificationDiag.postTest(getApplication())

    /** 导出一份「运行时诊断快照 + 全应用日志」，供用户发我排查 */
    fun exportDebugLog(): String {
        val app = getApplication<Application>()
        val head = com.mucar.player.data.AppLog.exportText(app)
        val snapshot = diagnostics()
        return head + "\n\n=== 运行时诊断快照 ===\n" + snapshot
    }

    /** 把当前这首歌的偏移套用为所有歌曲的默认值 */
    fun applyOffsetToAll() {
        Prefs.lyricOffsetDefault = _lyricOffset.value
    }

    /** 播放失败时的错误描述，非 null 时 UI 弹窗提示 */
    internal val _playError = MutableStateFlow<String?>(null)
    val playError: StateFlow<String?> = _playError.asStateFlow()

    fun clearPlayError() {
        _playError.value = null
    }

    // ---------- 播放诊断 ----------

    internal val diagLog = java.util.Collections.synchronizedList(mutableListOf<String>())

    internal fun record(line: String) {
        val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
            .format(java.util.Date())
        diagLog.add("$t  $line")
        while (diagLog.size > 40) diagLog.removeAt(0)
        // 同步进全应用日志采集器，便于导出
        com.mucar.player.data.AppLog.i("VM", line)
    }

    /** 卡在缓冲时自动跑的音频自检结果 */
    @Volatile
    internal var audioProbeText: String? = null
    internal var probeRequestedFor: String? = null
    internal var stallSince = 0L

    internal fun on(b: Boolean): String = if (b) "开" else "关"

    /** 把播放器当前状态 + 音轨格式 + 最近事件拼成一段可复制的诊断文本 */
    fun diagnostics(): String = buildString {
        val song = _queue.value.getOrNull(_index.value)
        appendLine("=== 播放诊断 ===")
        appendLine("机型: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} / Android ${android.os.Build.VERSION.RELEASE}")
        appendLine("歌曲: ${song?.title ?: "无"}")
        appendLine("路径: ${song?.path ?: "无"}")
        appendLine("播放状态: ${playbackStateName(player.playbackState)}")
        appendLine("playWhenReady: ${player.playWhenReady} / isPlaying: ${player.isPlaying}")
        appendLine("进度: ${player.currentPosition} / 时长: ${player.duration}")
        appendLine("缓冲: ${player.bufferedPosition}")
        appendLine("audioSessionId: ${runCatching { player.audioSessionId }.getOrDefault(-1)}")
        appendLine("播放速度: ${runCatching { player.playbackParameters.speed }.getOrDefault(1f)}")

        runCatching {
            val groups = player.currentTracks.groups
            var printed = false
            for (g in groups) {
                if (g.type != androidx.media3.common.C.TRACK_TYPE_AUDIO) continue
                for (i in 0 until g.length) {
                    val f = g.getTrackFormat(i)
                    appendLine(
                        "音轨: codec=${f.sampleMimeType} 采样率=${f.sampleRate}Hz 声道=${f.channelCount} " +
                            "pcm编码=${f.pcmEncoding} 平均码率=${f.averageBitrate}"
                    )
                    printed = true
                }
            }
            if (!printed) appendLine("音轨: 尚未输出(未解码/未就绪)")
        }.onFailure { appendLine("音轨读取失败: ${it.message}") }

        runCatching {
            val am = getApplication<Application>().getSystemService(android.content.Context.AUDIO_SERVICE)
                as android.media.AudioManager
            appendLine("设备输出采样率: ${am.getProperty(android.media.AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)}Hz")
            appendLine("设备输出帧长: ${am.getProperty(android.media.AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)}")
            appendLine("音乐音量: ${am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)}/${am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)}")
        }

        // 降采样处理器实时状态
        runCatching {
            val p = com.mucar.player.player.PlayerHolder.downsampleProcessor
            if (p == null) {
                appendLine("降采样器: 未创建")
            } else {
                val lastAt = p.lastQueueAtMs
                val idleSec = if (lastAt > 0) {
                    ((android.os.SystemClock.elapsedRealtime() - lastAt) / 1000).toString() + "s"
                } else "从未"
                appendLine("降采样器: ${p.lastConfigInfo}")
                appendLine(
                    "  configure次数=${p.statConfigured.get()} queueInput次数=${p.statCalls.get()} " +
                        "入=${p.statBytesIn.get()}B 出=${p.statBytesOut.get()}B 残留=${p.statDroppedBytes.get()}B " +
                        "最后一次输入距今=$idleSec"
                )
                // 44.1/48kHz 不会超过 96kHz 上限，处理器保持「直通」是正常的，别让 0 次配置看着像故障
                if (p.statConfigured.get() == 0L) {
                    appendLine("  说明: 当前音轨未超过 96kHz，处理器未参与，属正常")
                }
            }
        }.onFailure { appendLine("降采样器读取失败: ${it.message}") }

        audioProbeText?.let {
            appendLine()
            appendLine(it)
        }

        appendLine("当前错误: ${_playError.value?.replace("\n", " | ") ?: "无"}")
        appendLine()
        appendLine("--- 最近事件 ---")
        synchronized(diagLog) { diagLog.forEach { appendLine(it) } }
    }

    internal fun playbackStateName(state: Int): String = when (state) {
        Player.STATE_IDLE -> "IDLE(未准备)"
        Player.STATE_BUFFERING -> "BUFFERING(缓冲中)"
        Player.STATE_READY -> "READY(就绪)"
        Player.STATE_ENDED -> "ENDED(播完)"
        else -> "未知($state)"
    }

    // ---------- 歌单 / 播放统计 ----------

    internal val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    internal val _playCounts = MutableStateFlow<Map<Long, Int>>(emptyMap())
    val playCounts: StateFlow<Map<Long, Int>> = _playCounts.asStateFlow()

    internal val _recentIds = MutableStateFlow<List<Long>>(emptyList())
    val recentIds: StateFlow<List<Long>> = _recentIds.asStateFlow()

    /** 播放历史（带时刻，历史页用；与 recentIds 同步单删/清空） */
    internal val _playHistory = MutableStateFlow<List<com.mucar.player.data.PlayHistoryEntry>>(emptyList())
    val playHistory: StateFlow<List<com.mucar.player.data.PlayHistoryEntry>> =
        _playHistory.asStateFlow()

    /** 搜索历史（新词在前，按档案隔离；记录时机见 SearchScreen） */
    internal val _searchHistory = MutableStateFlow(Prefs.searchHistory())
    val searchHistory: StateFlow<List<String>> = _searchHistory.asStateFlow()

    init {
        viewModelScope.launch {
            _playlists.value = PlaylistStore.loadPlaylists()
            _playCounts.value = PlaylistStore.loadCounts()
            _recentIds.value = PlaylistStore.loadRecent()
            _playHistory.value = PlaylistStore.loadHistory()
        }
        refreshSceneWeather()
    }

    init {
        // 把歌词源镜像到进程级 LyricHolder：PlaybackService 据此在后台/锁屏持续喂歌词给系统，
        // 不再依赖本 ViewModel 存活（手机端退后台 ViewModel 会销毁，歌词驱动会停）。
        viewModelScope.launch {
            _lyrics.collect { com.mucar.player.player.LyricHolder.lyrics = it }
        }
        viewModelScope.launch {
            _lyricOffset.collect { com.mucar.player.player.LyricHolder.offsetMs = it }
        }
        // 倍速默认值（设置 · 播放）：启动即应用，默认 1.0x 与旧行为一致。
        runCatching { player.setPlaybackSpeed(Prefs.playbackSpeedDefault) }
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                // UI 判定含「已按播放正缓冲」，否则缓冲期首页误报暂停（见 SessionResume）
                _isPlaying.value = com.mucar.player.data.SessionResume.isEffectivelyPlaying(
                    isPlaying = isPlaying,
                    playWhenReady = player.playWhenReady,
                    endedOrIdle = player.playbackState == Player.STATE_ENDED ||
                        player.playbackState == Player.STATE_IDLE,
                )
                // pauseAtEndOfMediaItems 在曲终暂停（不切歌）：待停时就此收尾
                if (!isPlaying) handleSleepWaitPausedAtEnd()
                // 睡眠定时默认：本次打开 App 首次出声时自动开启一次，
                // 之后手动取消/重设都以手动为准，不反复自动开。
                if (isPlaying && !sleepDefaultApplied) {
                    sleepDefaultApplied = true
                    val def = Prefs.sleepTimerDefaultMinutes
                    if (def > 0 && _sleepRemainSec.value == null) startSleepTimer(def)
                }
                _duration.value = player.duration.coerceAtLeast(0L)
                // 播放/暂停瞬间立刻对齐进度，避免歌词慢 100~500ms
                _position.value = player.currentPosition.coerceAtLeast(0L)
                // 3.4.9：暂停是「马上退出 / 被系统回收」的高发点，立刻落盘保住当前这一首和进度。
                if (!isPlaying) {
                    // 暂停即落盘听歌时长：划掉 App 也不丢这一段，周报立刻更新
                    flushListening()
                    if (player.mediaItemCount > 0) {
                        SessionState.save(player, force = true)
                        refreshContinueSession()
                    }
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // 睡眠定时等曲终：自动切歌/单曲重播/混音交接到下一首时真正暂停；
                // 手动切歌只取消待停。必须在同 id 早退前处理（单曲循环同 id）。
                handleSleepWaitTransition(reason)
                val idx = player.currentMediaItemIndex
                if (idx >= 0) _index.value = idx
                // 歌词同步会用 replaceMediaItem 刷新元数据，也会触发本回调。
                // mediaId 没变就说明还是同一首歌，不能当作切歌：否则进度会被打回 0、播放次数每句歌词涨一次。
                val id = mediaItem?.mediaId.orEmpty()
                if (id.isNotEmpty() && id == lastTransitionMediaId) return
                lastTransitionMediaId = id
                artworkKey = null
                // 交叉淡化交接是 seek 到下一首的中间位置，这里不能用 0，
                // 否则进度条会闪一下再跳回去
                _position.value = player.currentPosition.coerceAtLeast(0L)
                _duration.value = player.duration.coerceAtLeast(0L)
                // 1.4.5 切歌不顿：封面加载（文件 stat+解码+replaceMediaItem 元数据风暴）、
                // 播放计数/小部件、会话落盘（遍历整个队列拼 id 串写 SharedPreferences）
                // 以前全挤在交接 seek 的同一帧主线程上。自动衔接时统一延后 900ms，
                // 等音频换手完成再做；手动切歌不延后，界面即时响应。
                val song = _queue.value.firstOrNull { it.id.toString() == id }
                    ?: _queue.value.getOrNull(idx)
                // 移动网络播放关：自动切到网络曲目时暂停拦截（本地歌照常）
                if (song != null && player.playWhenReady &&
                    !com.mucar.player.data.CellularNetwork
                        .canPlaySong(getApplication(), song)
                ) {
                    player.pause()
                    _onlineStatus.value =
                        com.mucar.player.data.CellularPolicy.PLAY_BLOCKED_MESSAGE
                    android.widget.Toast.makeText(
                        getApplication(),
                        com.mucar.player.data.CellularPolicy.PLAY_BLOCKED_MESSAGE,
                        android.widget.Toast.LENGTH_LONG,
                    ).show()
                    record("移动网络播放已关，拦截网络曲目: ${song.title}")
                }
                onScrobbleTransition(song)
                _isOnlinePlay.value = song?.let {
                    com.mucar.player.data.online.OnlineTrack.isOnline(it)
                } == true
                // 响度均衡基础增益（后台分析，不阻塞交接帧）
                song?.let { applyNormalizationFor(it) }
                if (song != null && com.mucar.player.data.online.OnlineTrack.isOnline(song)) {
                    ensureOnlineResolved(idx, autoPlayAfter = player.playWhenReady)
                }
                preResolveOnlineAround(idx)
                val deferMs = if (com.mucar.player.player.CrossfadeEngine.isTransitioning()) 900L else 0L
                com.mucar.player.data.AppLog.i(
                    "XFadeTiming",
                    "切歌回调 id=$id reason=$reason defer=${deferMs}ms",
                )
                viewModelScope.launch {
                    if (deferMs > 0) delay(deferMs)
                    if (lastTransitionMediaId != id) return@launch // 期间又切走了，作废
                    song?.let { loadCurrentArtwork(it) }
                    song?.let {
                        _playCounts.value = PlaylistStore.bumpCount(it.id)
                        _recentIds.value = PlaylistStore.pushRecent(it.id)
                        _playHistory.value = PlaylistStore.pushHistory(
                            it.id, System.currentTimeMillis(),
                        )
                        MuCarWidgetProvider.push(getApplication())
                    }
                    SessionState.save(player, force = true)
                    refreshContinueSession()
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // 通知栏/耳机在后台按播放、或缓冲开始时，UI 状态也要跟上
                _isPlaying.value = com.mucar.player.data.SessionResume.isEffectivelyPlaying(
                    isPlaying = player.isPlaying,
                    playWhenReady = playWhenReady,
                    endedOrIdle = player.playbackState == Player.STATE_ENDED ||
                        player.playbackState == Player.STATE_IDLE,
                )
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _isPlaying.value = com.mucar.player.data.SessionResume.isEffectivelyPlaying(
                    isPlaying = player.isPlaying,
                    playWhenReady = player.playWhenReady,
                    endedOrIdle = playbackState == Player.STATE_ENDED ||
                        playbackState == Player.STATE_IDLE,
                )
                _duration.value = player.duration.coerceAtLeast(0L)
                if (playbackState == Player.STATE_ENDED) {
                    onScrobbleEnded()
                    clearSleepWaitPending()
                }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                _shuffle.value = shuffleModeEnabled
                // 3.4.13：开关随机后立刻落盘。以前只靠切歌/暂停/5 秒定时保存，
                // 开完随机马上退出就存不进去，重开又变回顺序播放。
                if (player.mediaItemCount > 0) SessionState.save(player, force = true)
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                _repeat.value = repeatMode
                if (player.mediaItemCount > 0) SessionState.save(player, force = true)
            }

            override fun onPlayerError(error: PlaybackException) {
                if (retryOnlineAfterError(error)) return
                val song = _queue.value.getOrNull(_index.value)
                val text = buildString {
                    appendLine("无法播放：${song?.title ?: "未知"}")
                    appendLine("路径：${song?.path ?: ""}")
                    appendLine("错误码：${errorCodeName(error.errorCode)}(${error.errorCode})")
                    appendLine("原因：${error.message}")
                    error.cause?.let { appendLine("底层：${it.javaClass.simpleName}: ${it.message}") }
                }
                _playError.value = text
                record("播放错误: ${errorCodeName(error.errorCode)} / ${error.message}")
                runCatching {
                    java.io.File(getApplication<Application>().filesDir, "play_error.txt")
                        .writeText(text)
                }
            }
        })

        // VM 可能是退桌面被回收后新建的，而单例播放器还在放：立刻接管真实状态，
        // 不能等监听器的下一次变化事件（见 syncPlaybackStateFromPlayer）。
        syncPlaybackStateFromPlayer()

        // 诊断用：捕获音频管线内部事件（部分输出错误不会走 onPlayerError）
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onAudioInputFormatChanged(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                format: androidx.media3.common.Format,
                decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
            ) {
                record("音频输入格式: ${format.sampleMimeType} ${format.sampleRate}Hz ${format.channelCount}ch pcm=${format.pcmEncoding}")
            }

            override fun onAudioDecoderInitialized(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                record("解码器已初始化: $decoderName (${initializationDurationMs}ms)")
            }

            override fun onAudioSinkError(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                audioSinkError: Exception,
            ) {
                record("AudioSink 错误: ${audioSinkError.javaClass.simpleName}: ${audioSinkError.message}")
                runCatching {
                    val song = _queue.value.getOrNull(_index.value)
                    _playError.value = buildString {
                        appendLine("音频输出失败：${song?.title ?: "未知"}")
                        appendLine("路径：${song?.path ?: ""}")
                        appendLine("错误：${audioSinkError.javaClass.simpleName}")
                        appendLine("信息：${audioSinkError.message}")
                    }
                }
            }

            override fun onAudioUnderrun(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                bufferSize: Int,
                bufferSizeMs: Long,
                elapsedSinceLastFeedMs: Long,
            ) {
                record("音频欠载 bufferSize=$bufferSize")
            }
        })

        viewModelScope.launch {
            var tick = 0
            // 本轮间隔（毫秒）：前台播放 100ms 保进度/歌词跟手；后台或暂停
            // 降频省电（1.4.30）。tick 仍按 100ms 为单位累计，下面的
            // tick%N 家务节奏不变。
            var loopIntervalMs = 100L
            while (isActive) {
                // 进度 100ms 刷一次：歌词滚动和进度条才跟得上（以前 500ms 会慢半拍）
                if (player.isPlaying) {
                    _position.value = player.currentPosition
                    val d = player.duration
                    if (d > 0L) _duration.value = d
                    onScrobbleTick(player.currentPosition, d)
                    // 本周听歌报告：实际出声时长累计（按倍速折算），
                    // 换歌手先落盘上一段；每 30 秒落盘一次，不逐帧写盘。
                    val artist = _queue.value.getOrNull(_index.value)?.artist.orEmpty()
                    if (artist.isNotEmpty()) {
                        if (pendingListenArtist.isNotEmpty() &&
                            artist != pendingListenArtist && pendingListenMs > 0L
                        ) {
                            flushListening()
                        }
                        pendingListenArtist = artist
                        pendingListenMs +=
                            (loopIntervalMs * player.playbackParameters.speed).toLong()
                        if (tick % 300 == 0 && pendingListenMs > 0L) flushListening()
                    }
                }
                val heavy = tick % 5 == 0

                // 卡在「缓冲中、进度 0」超 4 秒 → 自动跑一次系统解码自检，结果进诊断文本
                if (heavy) runCatching {
                    val item = player.currentMediaItem
                    val stalled = player.playbackState == Player.STATE_BUFFERING &&
                        player.currentPosition == 0L && item != null
                    if (stalled) {
                        val now = android.os.SystemClock.elapsedRealtime()
                        if (stallSince == 0L) stallSince = now
                        val key = item.mediaId.ifEmpty { item.localConfiguration?.uri?.toString() ?: "" }
                        if (now - stallSince > 4000 && probeRequestedFor != key) {
                            probeRequestedFor = key
                            audioProbeText = "--- 音频自检(进行中...)---"
                            record("检测到卡在缓冲，启动音频自检")
                            val p = _queue.value.getOrNull(_index.value)?.path
                            if (p != null) {
                                viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                    val t = runCatching { com.mucar.player.audio.AudioProbe.probe(p) }
                                        .getOrElse { "音频自检失败: ${it.javaClass.simpleName}: ${it.message}" }
                                    audioProbeText = t
                                    record("音频自检完成")
                                }
                            }
                        }
                    } else {
                        stallSince = 0L
                    }
                }
                val wantFloating = _floatingLyrics.value
                val wantSystem = systemLyricsEnabled()
                if (tick % 2 == 0 && (wantSystem || wantFloating)) {
                    val lyrics = _lyrics.value
                    val pos = player.currentPosition + _lyricOffset.value
                    val line = if (lyrics?.synced == true && lyrics.lines.isNotEmpty()) {
                        lyrics.lines
                            .indexOfLast { it.timeMs <= pos }
                            .takeIf { it >= 0 }
                            ?.let { lyrics.lines[it].text }
                    } else {
                        null
                    }
                    // 通知栏 / 锁屏 / 蓝牙歌词由 PlaybackService 单驱动（250ms+节流），
                    // VM 这里不再重复喂，避免双写刷通知；wantSystem 仅保留开关判断。
                    if (wantFloating) {
                        val song = _queue.value.getOrNull(_index.value)
                        FloatingLyrics.update(song?.title, line)
                    }
                }
                // 每 5 秒做两件家务：
                // 1. 把「播到哪儿」落盘（进程被系统回收后能恢复）；
                // 2. 播放服务被回收（会话没了）就重新拉起来，否则通知栏 / 锁屏会一直空着。
                if (tick % 50 == 0 && player.mediaItemCount > 0) {
                    SessionState.save(player)
                    if (player.isPlaying) {
                        runCatching { PlaybackService.ensureRunning(getApplication()) }
                    }
                }
                loopIntervalMs = when {
                    MusicApp.foreground && player.isPlaying -> 100L
                    MusicApp.foreground -> 250L
                    _floatingLyrics.value -> 200L
                    player.isPlaying -> 500L
                    else -> 1_000L
                }
                tick = (tick + (loopIntervalMs / 100L).toInt().coerceAtLeast(1)) % 100_000
                delay(loopIntervalMs)
            }
        }
    }

    // ---------- 曲库 ----------


    // ---------- 拆分后保留在主类的状态字段（扩展函数不能有 backing field） ----------
    internal val _recogStatus = MutableStateFlow("")
    val recogStatus: StateFlow<String> = _recogStatus.asStateFlow()
    internal val _playlistImportStatus = MutableStateFlow<String?>(null)
    val playlistImportStatus: StateFlow<String?> = _playlistImportStatus.asStateFlow()
    internal val _subsonicServers = MutableStateFlow(com.mucar.player.data.subsonic.SubsonicStore.load())
    val subsonicServers: StateFlow<List<com.mucar.player.data.subsonic.SubsonicServer>> = _subsonicServers.asStateFlow()
    internal val _subsonicPageSize = MutableStateFlow(com.mucar.player.data.Prefs.subsonicPageSize)
    val subsonicPageSize: StateFlow<Int> = _subsonicPageSize.asStateFlow()
    internal var onlineJob: kotlinx.coroutines.Job? = null
    internal val _activeAccountId = MutableStateFlow(com.mucar.player.data.AccountStore.activeId)
    val activeAccountId: StateFlow<String> = _activeAccountId.asStateFlow()

    // ---------- 首页推荐（后台计算，首页只消费） ----------

    /** 今日推荐 / 随便听听各自的刷新盐，互不影响（first=daily，second=surprise） */
    internal val _homeSalts = MutableStateFlow(0L to 0L)

    /**
     * 首页下拉刷新：重扫曲库（loading 驱动下拉指示器）+ 强制刷新天气场景
     * + 周报重算。Daily Mix / 随便听听保持稳定（各自有「换一批」），
     * 下拉不应该把用户正看的推荐洗掉。
     */
    fun refreshHome() {
        flushListening()
        loadSongs(force = true)
        if (Prefs.weatherEnabled) {
            viewModelScope.launch {
                val app = getApplication<Application>()
                if (com.mucar.player.data.WeatherStore.hasPermission(app)) {
                    com.mucar.player.data.WeatherStore.load(app, force = true)?.let {
                        _sceneWeather.value = it.code to it.tempC
                    }
                }
            }
        }
    }

    fun refreshDailyMix() {
        _homeSalts.value = (_homeSalts.value.first + 1) to _homeSalts.value.second
    }

    fun refreshSurprise() {
        _homeSalts.value = _homeSalts.value.first to (_homeSalts.value.second + 1)
    }

    /**
     * 首页推荐在 Default 线程防抖计算后缓存成 StateFlow：
     * 切歌时 playCounts/recentIds 本就延后 900ms 才更新，这里再防抖 300ms 并离主线程算，
     * 保证自动衔接的交接帧不被推荐计算抢占（切歌不顿优先于推荐即时刷新）。
     */
    @OptIn(FlowPreview::class)
    val homeRecommendations: StateFlow<com.mucar.player.data.Recommendations.HomeRecommendations> =
        combine(
            combine(
                combine(_rawSongs, _onlineSongs) { local, online -> local to online },
                _favorites, _playCounts, _recentIds, _homeSalts,
            ) { pair, favs, counts, recent, salts ->
                HomeInputs(pair.first, favs, counts, recent, salts.first, salts.second, null, pair.second)
            },
            _sceneWeather,
        ) { input, weather -> input.copy(weather = weather) }
            .debounce(300L)
            .map { input ->
                com.mucar.player.data.Recommendations.computeHome(
                    songs = input.songs,
                    extraSongs = input.extraSongs,
                    playCounts = input.playCounts,
                    recentIds = input.recentIds,
                    favorites = input.favorites,
                    dailySalt = input.dailySalt,
                    surpriseSalt = input.surpriseSalt,
                    weatherCode = input.weather?.first,
                    weatherTempC = input.weather?.second,
                )
            }
            .flowOn(Dispatchers.Default)
            .stateIn(
                viewModelScope, SharingStarted.Eagerly,
                com.mucar.player.data.Recommendations.HomeRecommendations(),
            )

    /**
     * 场景推荐用的天气（code to tempC）：先用缓存让首屏就有场景单，
     * 有定位权限时后台刷新一次（WeatherStore 自带 1h 缓存，不重复请求）。
     * 首页问候区新授权后经 updateSceneWeather 回填。
     */
    fun updateSceneWeather(code: Int, tempC: Int) {
        if (!Prefs.weatherEnabled) return
        _sceneWeather.value = code to tempC
    }

    internal fun refreshSceneWeather() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            if (Prefs.weatherEnabled &&
                com.mucar.player.data.WeatherStore.hasPermission(app)
            ) {
                com.mucar.player.data.WeatherStore.load(app)?.let {
                    _sceneWeather.value = it.code to it.tempC
                }
            }
        }
    }

    /** 首页「继续播放」卡数据：上次会话快照换算结果，暂停/切歌后刷新 */
    internal val _continueSession = MutableStateFlow<com.mucar.player.data.ContinueSession?>(null)
    val continueSession: StateFlow<com.mucar.player.data.ContinueSession?> = _continueSession.asStateFlow()
}

private data class HomeInputs(
    val songs: List<Song>,
    val favorites: Set<Long>,
    val playCounts: Map<Long, Int>,
    val recentIds: List<Long>,
    val dailySalt: Long,
    val surpriseSalt: Long,
    val weather: Pair<Int, Int>?,
    val extraSongs: List<Song> = emptyList(),
)
