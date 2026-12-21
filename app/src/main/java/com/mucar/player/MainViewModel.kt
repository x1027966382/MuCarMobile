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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * 播放页「在线匹配」面板的状态。播放页按钮和设置页「重新匹配当前歌曲」共用同一套逻辑。
 * 单独抽出来而不是直接读 onlineDetail，是因为查询是异步的：必须能表达「正在查」、
 * 「开关没开」和「查询期间切歌、结果作废」这三种中间态。
 */
data class OnlineMatchUi(
    val running: Boolean = false,
    val songId: Long = -1L,
    val songTitle: String = "",
    val queryTitle: String = "",
    val queryArtist: String = "",
    val finished: Boolean = false,
    /** 在线补全总开关没开 */
    val disabled: Boolean = false,
    /** 查询期间切歌，结果作废 */
    val aborted: Boolean = false,
    val lyricLine: String = "",
    val coverLine: String = "",
    val detailLine: String = "",
    /** 翻译歌词命中情况：播放页「匹配」面板第 4 行 */
    val translationLine: String = "",
    val note: String = "",
    val storefront: String? = null,
    val hasAny: Boolean = false,
)

/**
 * 播放页第三页「评论」的状态。评论只在联网时加载、不落盘，所以这里同时要表达
 * 「正在拉」「拉过了」「拉失败（带原因）」「还有下一页」四种情况。
 *
 * 3.2.1 增加命中曲目名与检索词，方便用户看到「匹配到了哪首」并在匹配不到时改词重试。
 */
data class CommentsUi(
    val songId: Long = -1L,
    val loading: Boolean = false,
    val hot: List<QqStore.CommentItem> = emptyList(),
    val latest: List<QqStore.CommentItem> = emptyList(),
    val total: Int = 0,
    val page: Int = 0,
    val hasMore: Boolean = false,
    val loaded: Boolean = false,
    val note: String = "",
    /** 命中的 QQ音乐曲目名/歌手，空串表示本次还没解析出曲目 */
    val hitTitle: String = "",
    val hitArtist: String = "",
    /** 曲目 id 来源：cache / search / query，用于诊断文案 */
    val resolvedBy: String = "",
    /** 本次实际用的检索词，给「改歌名·歌手」输入框回显 */
    val queryTitle: String = "",
    val queryArtist: String = "",
    /** 用户是否手动改过检索词；只有它为 true 时刷新才把检索词传给解析层 */
    val userEdited: Boolean = false,
    /** 没能解析出曲目时的具体原因 */
    val resolveNote: String = "",
    /** 3.4.7 本次成功返回评论的平台，如「QQ音乐 + 网易云 + 酷狗音乐」 */
    val sources: String = "",
)

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = MusicRepository(app)
    private val player: ExoPlayer = PlayerHolder.init(app)
    private val effects = PlayerHolder.effects

    // ---------- 媒体库 ----------

    private val _rawSongs = MutableStateFlow<List<Song>>(emptyList())
    private val _sortMode = MutableStateFlow(Prefs.sortMode)

    val sortMode: StateFlow<Int> = _sortMode.asStateFlow()

    val songs: StateFlow<List<Song>> = combine(_rawSongs, _sortMode) { list, mode ->
        sortList(list, mode)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    // ---------- 收藏 ----------

    private val _favorites = MutableStateFlow(Prefs.favoriteIds())
    val favorites: StateFlow<Set<Long>> = _favorites.asStateFlow()

    private val _favOnly = MutableStateFlow(false)
    val favOnly: StateFlow<Boolean> = _favOnly.asStateFlow()

    // ---------- 播放状态 ----------

    private val _queue = MutableStateFlow<List<Song>>(emptyList())
    val queue: StateFlow<List<Song>> = _queue.asStateFlow()

    private val _index = MutableStateFlow(-1)
    val currentIndex: StateFlow<Int> = _index.asStateFlow()

    val currentSong: StateFlow<Song?> = combine(_queue, _index) { q, i ->
        q.getOrNull(i)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    /** 3.4.17：当前是否在线播放（http 直链）；在线时通知栏等走本地元数据 + http uri */
    private val _isOnlinePlay = MutableStateFlow(false)
    val isOnlinePlay: StateFlow<Boolean> = _isOnlinePlay.asStateFlow()

    private val _onlineStatus = MutableStateFlow("")
    val onlineStatus: StateFlow<String> = _onlineStatus.asStateFlow()

    private val _position = MutableStateFlow(0L)
    val position: StateFlow<Long> = _position.asStateFlow()

    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration.asStateFlow()

    private val _shuffle = MutableStateFlow(false)
    val shuffle: StateFlow<Boolean> = _shuffle.asStateFlow()

    private val _repeat = MutableStateFlow(Player.REPEAT_MODE_OFF)
    val repeatMode: StateFlow<Int> = _repeat.asStateFlow()

    /** 正在后台拉取 Navidrome 全库播放队列 */
    private val _subsonicPlayLoading = MutableStateFlow(false)
    val subsonicPlayLoading: StateFlow<Boolean> = _subsonicPlayLoading.asStateFlow()

    /**
     * 播放会话号：每次 play() 递增。Navidrome 后台补全队列时带上发起时的 session，
     * 若期间用户又点了别的歌/退出导致 session 变化，旧补全过程自动放弃，避免污染新队列。
     */
    private var playSession = 0
    private var subsonicFillJob: kotlinx.coroutines.Job? = null

    // ---------- 歌词 ----------

    private val _lyrics = MutableStateFlow<Lyrics?>(null)
    val lyrics: StateFlow<Lyrics?> = _lyrics.asStateFlow()

    /** 上一次「真正切歌」的 mediaId，用来区分歌词刷新元数据带来的伪切歌回调 */
    private var lastTransitionMediaId: String = ""
    private var artworkJob: Job? = null
    private var artworkKey: String? = null
    private var lyricsForId: Long = -1
    /** 当前在线详情属于哪首歌，防止切歌后旧结果覆盖新歌（-1 = 无） */
    private var onlineDetailSongId: Long = -1L

    /** 当前歌曲的歌词时间轴偏移（ms，正=提前） */
    private val _lyricOffset = MutableStateFlow(0L)
    val lyricOffset: StateFlow<Long> = _lyricOffset.asStateFlow()

    // ---------- 睡眠定时 ----------

    private val _sleepRemainSec = MutableStateFlow<Int?>(null)
    val sleepRemainSec: StateFlow<Int?> = _sleepRemainSec.asStateFlow()
    private var sleepJob: Job? = null

    // ---------- 音效 ----------

    val effectState: StateFlow<EffectState> = effects.state

    // ---------- 主题 ----------

    private val _themeMode = MutableStateFlow(Prefs.themeMode)
    val themeMode: StateFlow<Int> = _themeMode.asStateFlow()

    private val _dynamicColor = MutableStateFlow(Prefs.dynamicColor)
    val dynamicColor: StateFlow<Boolean> = _dynamicColor.asStateFlow()

    private val _lyricsColor = MutableStateFlow(Prefs.lyricsColor)
    val lyricsColor: StateFlow<Int> = _lyricsColor.asStateFlow()

    private val _floatingLyrics = MutableStateFlow(Prefs.floatingLyrics)
    val floatingLyrics: StateFlow<Boolean> = _floatingLyrics.asStateFlow()

    private val _hiResFloatOutput = MutableStateFlow(Prefs.hiResFloatOutput)
    val hiResFloatOutput: StateFlow<Boolean> = _hiResFloatOutput.asStateFlow()

    private val _focusNotification = MutableStateFlow(Prefs.focusNotification)
    val focusNotification: StateFlow<Boolean> = _focusNotification.asStateFlow()

    private val _restoreLastSession = MutableStateFlow(Prefs.restoreLastSession)
    val restoreLastSession: StateFlow<Boolean> = _restoreLastSession.asStateFlow()

    /** 歌曲之间衔接的秒数，0 = 关闭 */
    private val _crossfadeSeconds = MutableStateFlow(Prefs.crossfadeSeconds)
    val crossfadeSeconds: StateFlow<Int> = _crossfadeSeconds.asStateFlow()

    /** 衔接方式：直接切换 / 淡出淡入 / 混音 */
    private val _transitionMode = MutableStateFlow(Prefs.transitionMode)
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

    /** 整张专辑内不做交叉（Apple Music 行为） */
    private val _albumGapless = MutableStateFlow(Prefs.albumGapless)
    val albumGapless: StateFlow<Boolean> = _albumGapless.asStateFlow()

    fun setAlbumGapless(enabled: Boolean) {
        Prefs.albumGapless = enabled
        _albumGapless.value = enabled
        com.mucar.player.player.CrossfadeEngine.cancel()
    }

    // ---------- 耳机 / 蓝牙 ----------

    private val _headsetButtons = MutableStateFlow(Prefs.headsetButtons)
    val headsetButtons: StateFlow<Boolean> = _headsetButtons.asStateFlow()

    private val _pauseOnBtDisconnect = MutableStateFlow(Prefs.pauseOnBtDisconnect)
    val pauseOnBtDisconnect: StateFlow<Boolean> = _pauseOnBtDisconnect.asStateFlow()

    /** 在线补全查到的详情（专辑 / 年份 / 流派），播放页和设置页用 */
    private val _onlineDetail = MutableStateFlow<com.mucar.player.data.online.OnlineStore.Result?>(null)
    val onlineDetail: StateFlow<com.mucar.player.data.online.OnlineStore.Result?> =
        _onlineDetail.asStateFlow()

    private val _resumeOnBtReconnect = MutableStateFlow(Prefs.resumeOnBtReconnect)
    val resumeOnBtReconnect: StateFlow<Boolean> = _resumeOnBtReconnect.asStateFlow()

    // ---------- 在线补全 ----------

    private val _onlineMatch = MutableStateFlow(OnlineMatchUi())
    val onlineMatch: StateFlow<OnlineMatchUi> = _onlineMatch.asStateFlow()
    private var onlineMatchJob: Job? = null

    // 3.2.0：播放页评论（QQ音乐单源，只在联网时加载）
    private val _comments = MutableStateFlow(CommentsUi())
    val comments: StateFlow<CommentsUi> = _comments.asStateFlow()
    private var commentsJob: Job? = null

    /** 刮削状态，设置页「在线补全」区块展示；移动网络下同样生效，不做 Wi-Fi 限制 */
    private val _scrapeStatus = MutableStateFlow("")
    val scrapeStatus: StateFlow<String> = _scrapeStatus.asStateFlow()
    private var scrapeJob: Job? = null

    private val _onlineEnabled = MutableStateFlow(Prefs.onlineEnabled)
    val onlineEnabled: StateFlow<Boolean> = _onlineEnabled.asStateFlow()

    private val _onlineAutoLyrics = MutableStateFlow(Prefs.onlineAutoLyrics)
    val onlineAutoLyrics: StateFlow<Boolean> = _onlineAutoLyrics.asStateFlow()

    private val _onlineAutoCover = MutableStateFlow(Prefs.onlineAutoCover)
    val onlineAutoCover: StateFlow<Boolean> = _onlineAutoCover.asStateFlow()

    // ---------- 翻译歌词 ----------

    private val _showTranslation = MutableStateFlow(Prefs.showTranslation)
    val showTranslation: StateFlow<Boolean> = _showTranslation.asStateFlow()

    private val _onlineTranslation = MutableStateFlow(Prefs.onlineTranslation)
    val onlineTranslation: StateFlow<Boolean> = _onlineTranslation.asStateFlow()

    fun setShowTranslation(enabled: Boolean) {
        Prefs.showTranslation = enabled
        _showTranslation.value = enabled
    }

    fun setOnlineTranslation(enabled: Boolean) {
        Prefs.onlineTranslation = enabled
        _onlineTranslation.value = enabled
        // 刚打开时给当前歌补一次；命中缓存就不发请求
        if (enabled) {
            val song = _queue.value.getOrNull(_index.value)
            val l = _lyrics.value
            if (song != null && l != null) attachTranslation(song, l)
        }
    }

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

    private val _lyricInNotification = MutableStateFlow(Prefs.lyricInNotification)
    val lyricInNotification: StateFlow<Boolean> = _lyricInNotification.asStateFlow()

    private val _lyricReplaceArtist = MutableStateFlow(Prefs.lyricReplaceArtist)
    val lyricReplaceArtist: StateFlow<Boolean> = _lyricReplaceArtist.asStateFlow()

    private val _lyricToBluetooth = MutableStateFlow(Prefs.lyricToBluetooth)
    val lyricToBluetooth: StateFlow<Boolean> = _lyricToBluetooth.asStateFlow()

    private val _lyricLockscreenPriorityOnBluetooth = MutableStateFlow(Prefs.lyricLockscreenPriorityOnBluetooth)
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

    private fun systemLyricsEnabled(): Boolean =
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
    private val _playError = MutableStateFlow<String?>(null)
    val playError: StateFlow<String?> = _playError.asStateFlow()

    fun clearPlayError() {
        _playError.value = null
    }

    // ---------- 播放诊断 ----------

    private val diagLog = java.util.Collections.synchronizedList(mutableListOf<String>())

    private fun record(line: String) {
        val t = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
            .format(java.util.Date())
        diagLog.add("$t  $line")
        while (diagLog.size > 40) diagLog.removeAt(0)
        // 同步进全应用日志采集器，便于导出
        com.mucar.player.data.AppLog.i("VM", line)
    }

    /** 卡在缓冲时自动跑的音频自检结果 */
    @Volatile
    private var audioProbeText: String? = null
    private var probeRequestedFor: String? = null
    private var stallSince = 0L

    private fun on(b: Boolean): String = if (b) "开" else "关"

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

    private fun playbackStateName(state: Int): String = when (state) {
        Player.STATE_IDLE -> "IDLE(未准备)"
        Player.STATE_BUFFERING -> "BUFFERING(缓冲中)"
        Player.STATE_READY -> "READY(就绪)"
        Player.STATE_ENDED -> "ENDED(播完)"
        else -> "未知($state)"
    }

    // ---------- 歌单 / 播放统计 ----------

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    private val _playCounts = MutableStateFlow<Map<Long, Int>>(emptyMap())
    val playCounts: StateFlow<Map<Long, Int>> = _playCounts.asStateFlow()

    private val _recentIds = MutableStateFlow<List<Long>>(emptyList())
    val recentIds: StateFlow<List<Long>> = _recentIds.asStateFlow()

    init {
        viewModelScope.launch {
            _playlists.value = PlaylistStore.loadPlaylists()
            _playCounts.value = PlaylistStore.loadCounts()
            _recentIds.value = PlaylistStore.loadRecent()
        }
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
        // 3.4.11：倍速功能已移除，旧版本保存的非 1x 设置一律恢复为常速。
        runCatching { player.setPlaybackSpeed(1f) }
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _isPlaying.value = isPlaying
                _duration.value = player.duration.coerceAtLeast(0L)
                // 播放/暂停瞬间立刻对齐进度，避免歌词慢 100~500ms
                _position.value = player.currentPosition.coerceAtLeast(0L)
                // 3.4.9：暂停是「马上退出 / 被系统回收」的高发点，立刻落盘保住当前这一首和进度。
                if (!isPlaying && player.mediaItemCount > 0) {
                    SessionState.save(player, force = true)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val idx = player.currentMediaItemIndex
                if (idx >= 0) _index.value = idx
                // 歌词同步会用 replaceMediaItem 刷新元数据，也会触发本回调。
                // mediaId 没变就说明还是同一首歌，不能当作切歌：否则进度会被打回 0、播放次数每句歌词涨一次。
                val id = mediaItem?.mediaId.orEmpty()
                if (id.isNotEmpty() && id == lastTransitionMediaId) return
                lastTransitionMediaId = id
                artworkKey = null
                _queue.value.getOrNull(idx)?.takeIf { it.id.toString() == id }?.let { loadCurrentArtwork(it) }
                // 交叉淡化交接是 seek 到下一首的中间位置，这里不能用 0，
                // 否则进度条会闪一下再跳回去
                _position.value = player.currentPosition.coerceAtLeast(0L)
                _duration.value = player.duration.coerceAtLeast(0L)
                // 记录播放次数与最近播放
                _queue.value.getOrNull(idx)?.let { song ->
                    viewModelScope.launch {
                        _playCounts.value = PlaylistStore.bumpCount(song.id)
                        _recentIds.value = PlaylistStore.pushRecent(song.id)
                    }
                    MuCarWidgetProvider.push(getApplication())
                }
                // 3.4.9：切歌瞬间强制落盘。以前只靠每 5 秒一次的定时保存，
                // 切歌后很快退出，快照里还是上一首，重开就播错歌。
                SessionState.save(player, force = true)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _duration.value = player.duration.coerceAtLeast(0L)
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
            while (isActive) {
                // 进度 100ms 刷一次：歌词滚动和进度条才跟得上（以前 500ms 会慢半拍）
                if (player.isPlaying) {
                    _position.value = player.currentPosition
                    val d = player.duration
                    if (d > 0L) _duration.value = d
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
                    // 通知栏 / 锁屏 / 蓝牙：同一份歌词喂给系统媒体元数据
                    if (wantSystem) {
                        com.mucar.player.player.SystemLyrics.update(getApplication(), line)
                    }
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
                tick = (tick + 1) % 100_000
                delay(100)
            }
        }
    }

    // ---------- 曲库 ----------

    fun refreshSongMetadata() {
        loadSongs(force = true)
        _queue.value.getOrNull(_index.value)?.let { song ->
            artworkKey = null
            loadCurrentArtwork(song, refresh = true)
        }
    }

    fun loadSongs(force: Boolean = false) {
        if (_loading.value && !force) return
        viewModelScope.launch {
            _loading.value = true
            val app = getApplication<Application>()
            _rawSongs.value = runCatching {
                repository.loadSongs().map { com.mucar.player.data.SongTagOverrides.apply(app, it) }
            }.getOrDefault(emptyList())
            _loading.value = false
            // 曲库到位了才能把「上次播到哪儿」换成真正的歌曲
            restoreLastSessionIfPossible()
            // Navidrome 网络曲库不再在启动/连接时全量并入，避免首屏被公网分页拖慢；
            // 只有从浏览器点击播放时才拉取全库队列。
        }
    }

    // ---------- Navidrome / Subsonic 服务器管理 ----------
    private val _subsonicServers = MutableStateFlow(com.mucar.player.data.subsonic.SubsonicStore.load())
    val subsonicServers: StateFlow<List<com.mucar.player.data.subsonic.SubsonicServer>> = _subsonicServers.asStateFlow()

    fun subsonicServerList(): List<com.mucar.player.data.subsonic.SubsonicServer> =
        com.mucar.player.data.subsonic.SubsonicStore.load()

    /** 手动每页条数（0=自动自适应）。改完由 AppRoot 触发当前页重载。 */
    private val _subsonicPageSize = MutableStateFlow(com.mucar.player.data.Prefs.subsonicPageSize)
    val subsonicPageSize: StateFlow<Int> = _subsonicPageSize.asStateFlow()

    fun setSubsonicPageSize(size: Int) {
        val v = size.coerceIn(0, 200)
        com.mucar.player.data.Prefs.subsonicPageSize = v
        _subsonicPageSize.value = v
    }

    /** 添加服务器：先 ping 测连接，成功才入库。回调回主线程（空串=成功） */
    fun addSubsonicServer(name: String, baseUrl: String, user: String, pass: String, onDone: (String) -> Unit) {
        if (baseUrl.isBlank()) { onDone("地址不能为空，例如 http://music.example.com:4533 或 http://192.168.1.5:4533"); return }
        var normalized = baseUrl.trim().trimEnd('/')
        if (!normalized.startsWith("http://") && !normalized.startsWith("https://")) normalized = "http://$normalized"
        val srv = com.mucar.player.data.subsonic.SubsonicServer(
            id = System.currentTimeMillis(),
            name = name.ifBlank { normalized },
            baseUrl = normalized,
            username = user,
            password = pass,
        )
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ping = com.mucar.player.data.subsonic.SubsonicClient.testConnection(srv)
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (!ping.ok) { onDone("连接测试失败：${ping.message}"); return@withContext }
                com.mucar.player.data.subsonic.SubsonicStore.upsert(srv)
                _subsonicServers.value = com.mucar.player.data.subsonic.SubsonicStore.load()
                onDone("")
            }
        }
    }

    /** 对已配置服务器测延迟/连通性：结果回主线程，回调 (成功, 文案) */
    fun testSubsonicServer(serverId: Long, onDone: (Boolean, String) -> Unit) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val srv = com.mucar.player.data.subsonic.SubsonicStore.byId(serverId)
            if (srv == null) {
                withContext(kotlinx.coroutines.Dispatchers.Main) { onDone(false, "服务器配置不存在") }
                return@launch
            }
            val ping = com.mucar.player.data.subsonic.SubsonicClient.testConnection(srv)
            withContext(kotlinx.coroutines.Dispatchers.Main) { onDone(ping.ok, ping.message) }
        }
    }

    fun removeSubsonicServer(id: Long) {
        com.mucar.player.data.subsonic.SubsonicStore.remove(id)
        _subsonicServers.value = com.mucar.player.data.subsonic.SubsonicStore.load()
    }

    fun toggleSubsonicServer(id: Long, enabled: Boolean) {
        val list = com.mucar.player.data.subsonic.SubsonicStore.load().map {
            if (it.id == id) it.copy(enabled = enabled) else it
        }
        com.mucar.player.data.subsonic.SubsonicStore.save(list)
        _subsonicServers.value = list
    }

    /**
     * 浏览某层级（IO 线程，结果回主线程）。根目录按绝对 offset 分页，每页大小自适应网络。
     * 回调回传实际使用的 offset 与 pageSize，UI 据此算下一页/上一页，不会跳曲漏曲。
     */
    fun browseSubsonic(
        serverId: Long,
        path: String,
        offset: Int = 0,
        onDone: (entries: List<com.mucar.player.data.subsonic.SubsonicEntry>, error: String, hasMore: Boolean, offset: Int, pageSize: Int) -> Unit,
    ) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val srv = com.mucar.player.data.subsonic.SubsonicStore.byId(serverId)
            val result = srv?.let { com.mucar.player.data.subsonic.SubsonicClient.browse(it, path, offset, 0) }
                ?: com.mucar.player.data.subsonic.SubsonicBrowsePage(emptyList(), offset.coerceAtLeast(0), 100, false, "服务器配置不存在")
            withContext(kotlinx.coroutines.Dispatchers.Main) {
                onDone(result.entries, result.error, result.hasMore, result.offset, result.pageSize)
            }
        }
    }

    /** 整专辑队列播放：把专辑曲目转 Song，从 startIndex 开始。
     *  path 形如 "album/{id}/{name}"；若传的是别的层级则取该层全部曲目。 */
    fun playSubsonicDir(serverId: Long, path: String, startIndex: Int) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val srv = com.mucar.player.data.subsonic.SubsonicStore.byId(serverId) ?: return@launch
            val songs = com.mucar.player.data.subsonic.SubsonicClient.songsForPath(srv, path)
            if (songs.isEmpty()) return@launch
            val idx = startIndex.coerceIn(0, songs.lastIndex)
            withContext(kotlinx.coroutines.Dispatchers.Main) { play(songs, idx) }
        }
    }

    /**
     * 从分页列表点歌：两阶段加载，避免"等全库拉完才出声"的卡顿。
     *
     * 阶段1（秒开）：用当前可见页的 song 条目立刻 play()，UI 不等全库、不显示全屏 loading。
     * 阶段2（后台补全）：静默拉全库，把「当前歌之后」的歌用 addMediaItems 增量追加到队列末尾，
     *   不 seek、不重建 mediaItems、不打断正在播放的歌 —— 因此全程无卡顿。
     * 会话 token：任何新的 play() 或退出都会让 playSession 变化，旧补全过程据此自动放弃。
     */
    fun playSubsonicSong(
        serverId: Long,
        path: String,
        songId: String,
        pageEntries: List<com.mucar.player.data.subsonic.SubsonicEntry> = emptyList(),
    ) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val srv = com.mucar.player.data.subsonic.SubsonicStore.byId(serverId)
            if (srv == null) {
                _playError.value = "服务器配置不存在"
                return@launch
            }

            // ---- 阶段1：当前页秒开 ----
            val pageSongs = pageEntries
                .filter { it.kind == "song" }
                .map { com.mucar.player.data.subsonic.SubsonicClient.songFromEntry(srv, it) }
                .distinctBy { it.id }
            val startBySongId = com.mucar.player.data.subsonic.SubsonicClient.findSongIndex(pageSongs, songId)
            if (pageSongs.isNotEmpty() && startBySongId >= 0) {
                val idx = startBySongId
                withContext(kotlinx.coroutines.Dispatchers.Main) { play(pageSongs, idx) }
            } else if (!path.isBlank() && path != "/") {
                // 专辑/艺术家页：条目可能不含 song，退化为小范围拉取（专辑曲目不多，很快）
                val local = com.mucar.player.data.subsonic.SubsonicClient.songsForPath(srv, path)
                val clean = local.distinctBy { it.id }
                if (clean.isEmpty()) {
                    _playError.value = "没有加载到可播放歌曲"
                    return@launch
                }
                val i = com.mucar.player.data.subsonic.SubsonicClient.findSongIndex(clean, songId).let { if (it >= 0) it else 0 }
                withContext(kotlinx.coroutines.Dispatchers.Main) { play(clean, i) }
            } else {
                _playError.value = "当前页没有可播放的歌曲，请重试"
                return@launch
            }

            // 只有根目录（全库）才需要后台补全；专辑页已经是完整队列
            if (!path.isBlank() && path != "/") return@launch

            val mySession = playSession
            subsonicFillJob?.cancel()
            subsonicFillJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                _subsonicPlayLoading.value = true
                try {
                    val full = com.mucar.player.data.subsonic.SubsonicClient.allSongs(srv)
                    val clean = full.distinctBy { it.id }
                    if (clean.isEmpty()) return@launch
                    // session 变化 = 用户已切歌/退出，放弃补全
                    if (mySession != playSession) return@launch

                    val fullSid = clean.map { it.path.substringAfterLast('/') }
                    // 全库里找到当前正在播的 Subsonic 原始 songId
                    val curFullIdx = fullSid.indexOf(songId)
                    if (curFullIdx < 0) return@launch

                    // 当前页已入队的 sid（按序），全库前缀里与之相同的部分可跳过，避免重复
                    val pageSid = pageSongs.map { it.path.substringAfterLast('/') }.toSet()
                    val toAppend = ArrayList<Song>()
                    for (k in (curFullIdx + 1) until clean.size) {
                        if (fullSid[k] in pageSid) continue // 当前页后半段已经在队列里，不重复追加
                        toAppend += clean[k]
                    }
                    if (toAppend.isEmpty() || mySession != playSession) return@launch

                    // 在 IO 线程构建 MediaItem（避免主线程卡顿）
                    val app = getApplication<Application>()
                    val appendItems = toAppend.map { song ->
                        val playable = if (com.mucar.player.audio.DsdDecoder.isDsd(song.uri)) {
                            val wav = com.mucar.player.audio.DsdDecoder.toCacheWav(app, song)
                            song.copy(uri = wav?.toString() ?: song.uri)
                        } else song
                        playable.toMediaItem(com.mucar.player.data.online.OnlineStore.coverFile(app, playable.id))
                    }
                    if (mySession != playSession) return@launch

                    withContext(kotlinx.coroutines.Dispatchers.Main) {
                        if (mySession == playSession) {
                            val oldQueue = _queue.value.toMutableList()
                            oldQueue.addAll(toAppend)
                            _queue.value = oldQueue
                            // 增量追加到播放器末尾：不 seek、不重建，当前播放完全不受影响
                            player.addMediaItems(appendItems)
                            com.mucar.player.data.AppLog.i(
                                "MainViewModel",
                                "Navidrome 后台补全队列 +${toAppend.size} 首（总 ${oldQueue.size} 首）",
                            )
                        }
                    }
                } catch (t: Throwable) {
                    com.mucar.player.data.AppLog.w(
                        "MainViewModel",
                        "Navidrome 后台补全失败: ${t.javaClass.simpleName} ${t.message}",
                    )
                } finally {
                    _subsonicPlayLoading.value = false
                }
            }
        }
    }

    // ---------- 上次播放的恢复 / 落盘 ----------

    /** 只在启动时恢复一次，避免用户手动清空队列后又被自动填回来 */
    private var restoredOnce = false

    /**
     * 重新打开 App 时，把退出前那首歌放回播放器：队列、第几首、进度全部还原，
     * 但**不自动出声**（暂停态）。用户按一下播放就从原位置继续。
     */
    private fun restoreLastSessionIfPossible() {
        if (restoredOnce) return
        if (player.mediaItemCount > 0) {
            restoredOnce = true
            return
        }
        if (!Prefs.restoreLastSession) {
            restoredOnce = true
            return
        }
        val saved = Prefs.loadSession() ?: run {
            restoredOnce = true
            return
        }
        val library = _rawSongs.value
        if (library.isEmpty()) return // 曲库还没读到，等下一次
        restoredOnce = true

        val byId = library.associateBy { it.id }
        var songs = saved.ids.mapNotNull { byId[it] }
        // 3.4.12：3.4.8 及更早版本把队列硬截断到 600 首。用户升级到 3.4.9 后，
        // 旧快照仍是 600 首，恢复时只还原 600 首；随后全量曲库（几千首）加载完，
        // 界面显示 2790 首，但播放器队列仍是旧的 600 首，看起来像「重开播错歌 /
        // 队列只有 600 首」。这里检测旧截断快照：曲库远大于快照且快照正好 600，
        // 就用全量曲库重建队列，再按 currentId 定位到退出前那一首。
        if (saved.ids.size == 600 && library.size > 600) {
            songs = library
            record("检测到旧版 600 首截断快照，已用全量曲库 ${library.size} 首重建队列")
        }
        if (songs.isEmpty()) {
            record("上次播放的歌已经不在曲库里，跳过恢复")
            return
        }
        // 3.4.9：按歌曲 id 定位退出前那一首，不用保存时的 index。
        // mapNotNull 会在队列里某首歌被删/换卡后缩短列表，旧 index 会指到别的歌；
        // 快照里记了 currentId，就能稳定找回同一首。找不到再退回 index。
        val bySongId = songs.indexOfFirst { it.id == saved.currentId }
        val index = if (bySongId >= 0) bySongId else saved.index.coerceIn(0, songs.lastIndex)
        val pos = saved.position.coerceAtMost(songs[index].durationMs).coerceAtLeast(0L)

        _queue.value = songs
        _index.value = index
        _position.value = pos
        // 先占住 mediaId，避免这次 setMediaItems 被当成「切歌」去加播放次数
        lastTransitionMediaId = songs[index].id.toString()
        artworkKey = null
        player.setMediaItems(
            songs.map { it.toMediaItem(com.mucar.player.data.online.OnlineStore.coverFile(getApplication(), it.id)) },
            index,
            pos,
        )
        player.prepare()
        loadCurrentArtwork(songs[index])
        player.playWhenReady = false
        // 3.4.13：恢复退出前的随机 / 循环模式。setMediaItems 已按 index+pos 定位好
        // 当前歌曲，这里再补上模式，避免 shuffle 影响「退出前那首」的定位。
        player.repeatMode = saved.repeat.coerceIn(
            Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ONE
        )
        player.shuffleModeEnabled = saved.shuffle
        _shuffle.value = saved.shuffle
        _repeat.value = player.repeatMode
        record("恢复上次播放: ${songs[index].title}(第 ${index + 1}/${songs.size} 首，${pos}ms，随机=${saved.shuffle}，循环=${player.repeatMode})")

        // 服务起来，通知栏 / 锁屏 / 蓝牙上立刻有这首（暂停态）
        runCatching {
            androidx.core.content.ContextCompat.startForegroundService(
                getApplication(),
                Intent(getApplication(), PlaybackService::class.java),
            )
        }
    }

    fun setRestoreLastSession(enabled: Boolean) {
        Prefs.restoreLastSession = enabled
        _restoreLastSession.value = enabled
    }

    /**
     * 回到前台时调用。
     *
     * 服务被澎湃 OS 回收时，播放器（进程内单例）还在、歌还在放，但 MediaSession 已经没了，
     * 于是通知栏、锁屏两处一起变空。这里把服务重新拉起来，会话和通知随即恢复。
     */
    fun onAppForeground() {
        if (player.mediaItemCount == 0) return
        SessionState.save(player, force = true)
        PlaybackService.ensureRunning(getApplication())
    }

    fun refreshLibrary() = loadSongs(force = true)

    fun setSortMode(mode: Int) {
        Prefs.sortMode = mode
        _sortMode.value = mode
    }

    private fun sortList(list: List<Song>, mode: Int): List<Song> = when (mode) {
        Prefs.SORT_ARTIST -> list.sortedWith(
            compareBy({ it.artist.lowercase() }, { it.title.lowercase() })
        )
        Prefs.SORT_DURATION -> list.sortedBy { it.durationMs }
        Prefs.SORT_RECENT -> list.sortedByDescending { it.dateAdded }
        else -> list.sortedBy { it.title.lowercase() }
    }

    // ---------- 收藏 ----------

    fun toggleFavorite(song: Song) {
        _favorites.value = Prefs.toggleFavorite(song.id)
    }

    fun setFavOnly(enabled: Boolean) {
        _favOnly.value = enabled
    }

    // ---------- 播放 ----------

    fun play(list: List<Song>, index: Int) {
        val cleanList = list.distinctBy { it.id }
        if (cleanList.isEmpty()) return
        val start = index.coerceIn(0, cleanList.lastIndex)
        playSession++ // 作废仍在进行的后台补全
        subsonicFillJob?.cancel()

        record("开始播放: ${cleanList[start].title}(共 ${cleanList.size} 首，第 ${start + 1} 首)")

        _queue.value = cleanList
        _index.value = start

        // 换队列前把正在进行的衔接撤掉，否则次级播放器还在放上一队的歌
        com.mucar.player.player.CrossfadeEngine.cancel()
        artworkKey = null
        val app = getApplication<Application>()
        // DSD(.dsf/.dff/.dsd) 原生 MediaCodec 不解，先软件转码为 PCM WAV 再排队
        val playable = cleanList.map { song ->
            if (com.mucar.player.audio.DsdDecoder.isDsd(song.uri)) {
                val wav = com.mucar.player.audio.DsdDecoder.toCacheWav(app, song)
                song.copy(uri = wav?.toString() ?: song.uri)
            } else song
        }
        player.setMediaItems(
            playable.map { it.toMediaItem(com.mucar.player.data.online.OnlineStore.coverFile(app, it.id)) },
            start,
            0L,
        )
        player.prepare()
        loadCurrentArtwork(cleanList[start])
        player.playWhenReady = true

        // 立刻落盘：万一进程马上被回收，下次打开也能恢复这首歌
        SessionState.save(player, force = true)

        runCatching {
            val ctx = getApplication<Application>()
            // 必须走 startForegroundService：普通 startService 在 Android 12+ 后台会直接抛异常，
            // 服务起不来 → MediaSession 不存在 → 通知栏和锁屏永远没有播放条。
            androidx.core.content.ContextCompat.startForegroundService(
                ctx,
                Intent(ctx, PlaybackService::class.java),
            )
        }.onFailure {
            record("启动播放服务失败: ${it.javaClass.simpleName}: ${it.message}")
        }
    }

    /**
     * 3.4.17：在线播放当前歌曲。
     *
     * 用 JS 音源脚本把本地歌曲解析成在线播放直链（LX musicUrl），
     * 替换当前 MediaItem 的 uri 播放。直链会过期，只做临时播放：
     * 不写队列快照、不参与「恢复上次播放」。失败/无脚本时保留本地播放。
     */
    private var onlineJob: kotlinx.coroutines.Job? = null

    fun playOnline(song: Song) {
        if (!com.mucar.player.data.Prefs.jsSourceEnabled) {
            _onlineStatus.value = "未启用 JS 音源，无法在线播放"
            record("在线播放: 未启用 JS 音源")
            return
        }
        _onlineStatus.value = "正在解析在线地址..."
        record("在线播放: ${song.title} 解析中")
        onlineJob?.cancel()
        onlineJob = viewModelScope.launch {
            val app = getApplication<Application>()
            val url = com.mucar.player.data.online.OnlinePlayback.resolveUrl(app, song)
            if (url == null) {
                _onlineStatus.value = "JS 音源未解析到可用地址(请确认已导入并启用音源脚本)"
                _isOnlinePlay.value = false
                record("在线播放: ${song.title} 解析失败")
                return@launch
            }
            // 构造在线 MediaItem：uri=http 直链，元数据用本地歌曲信息
            val item = androidx.media3.common.MediaItem.Builder()
                .setUri(url)
                .setMediaId("online-" + song.id)
                .setMediaMetadata(
                    androidx.media3.common.MediaMetadata.Builder()
                        .setTitle(song.title)
                        .setArtist(song.artist)
                        .setAlbumTitle(song.album)
                        .build(),
                )
                .build()
            com.mucar.player.player.CrossfadeEngine.cancel()
            player.setMediaItem(item)
            player.prepare()
            player.playWhenReady = true
            _isOnlinePlay.value = true
            _onlineStatus.value = "在线播放 · JS 音源"
            record("在线播放: ${song.title} 已连接(JS 音源)")
            // 正常播放落盘不受在线影响：仅本地队列走快照
        }
    }

    /** 3.4.17：退出在线播放，回到本地文件那首 */
    fun stopOnline() {
        if (!_isOnlinePlay.value) return
        _isOnlinePlay.value = false
        _onlineStatus.value = ""
        val song = _queue.value.getOrNull(_index.value) ?: return
        player.setMediaItem(
            song.toMediaItem(
                com.mucar.player.data.online.OnlineStore.coverFile(getApplication(), song.id),
            ),
        )
        player.prepare()
        player.playWhenReady = true
        record("在线播放: 已切回本地 ${song.title}")
    }

    /** 3.4.17：在线/本地播放切换按钮 */
    fun toggleOnline() {
        val song = _queue.value.getOrNull(_index.value) ?: return
        if (_isOnlinePlay.value) stopOnline()
        else playOnline(song)
    }

    /** 3.4.19：播放网络搜索结果的在线直链 */
    fun playOnlineUrl(url: String, title: String, artist: String, album: String, platform: String = "") {
        _onlineStatus.value = "正在播放网络歌曲..."
        record("网络搜索: $title 播放中")
        onlineJob?.cancel()
        onlineJob = viewModelScope.launch {
            val item = androidx.media3.common.MediaItem.Builder()
                .setUri(url)
                .setMediaId("netsearch-" + System.currentTimeMillis())
                .setMediaMetadata(
                    androidx.media3.common.MediaMetadata.Builder()
                        .setTitle(title)
                        .setArtist(artist)
                        .setAlbumTitle(album)
                        .build(),
                )
                .build()
            com.mucar.player.player.CrossfadeEngine.cancel()
            player.setMediaItem(item)
            player.prepare()
            player.playWhenReady = true
            _isOnlinePlay.value = true
            _onlineStatus.value = if (platform.isNotBlank()) "在线播放 · $platform" else "在线播放 · 网络搜索"
        }
    }

    /** 下一首播放：插到当前歌曲后面，不打断正在播放的这首（参考 MusicFree） */
    fun playNext(song: Song) {
        val at = if (player.mediaItemCount == 0) 0 else player.currentMediaItemIndex + 1
        player.addMediaItems(
            at,
            listOf(song.toMediaItem(com.mucar.player.data.online.OnlineStore.coverFile(getApplication(), song.id))),
        )

        val q = _queue.value.toMutableList()
        val insertAt = if (q.isEmpty()) 0 else (_index.value + 1).coerceAtMost(q.size)
        q.add(insertAt, song)
        _queue.value = q
        if (_index.value < 0) _index.value = 0
    }

    fun jumpTo(index: Int) {
        if (index in 0 until player.mediaItemCount) {
            com.mucar.player.player.CrossfadeEngine.cancel()
            player.seekTo(index, 0L)
            player.play()
        }
    }

    fun togglePlay() {
        // 暂停/继续都要先撤掉正在进行的衔接：不然次级播放器会自己把下一首放下去
        com.mucar.player.player.CrossfadeEngine.cancel()
        // 耳机单击是延迟执行的，界面上刚点过就别让那一击再补一次
        com.mucar.player.player.MediaButtons.cancelPending()
        if (player.isPlaying) {
            player.pause()
            // 手动暂停就把进度存下来：很多人是「暂停 → 划掉 App」
            SessionState.save(player, force = true)
        } else {
            player.play()
        }
    }

    fun next() {
        com.mucar.player.player.CrossfadeEngine.cancel()
        if (player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
            return
        }
        if (player.repeatMode == Player.REPEAT_MODE_OFF || player.mediaItemCount == 0) return
        // 循环模式下从头开始时重新洗牌，避免新一轮仍按旧顺序回第一批歌
        player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(player.mediaItemCount, Random.nextLong()))
        player.seekTo(0, 0L)
    }

    fun previous() {
        com.mucar.player.player.CrossfadeEngine.cancel()
        if (player.currentPosition > 3000L) {
            player.seekTo(0L)
        } else if (player.hasPreviousMediaItem()) {
            player.seekToPreviousMediaItem()
        } else {
            player.seekTo(0L)
        }
    }

    fun seekTo(positionMs: Long) {
        com.mucar.player.player.CrossfadeEngine.cancel()
        player.seekTo(positionMs.coerceAtLeast(0L))
        _position.value = positionMs.coerceAtLeast(0L)
    }

    fun toggleShuffle() {
        val enabling = !player.shuffleModeEnabled
        if (enabling && player.mediaItemCount > 0) {
            player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(player.mediaItemCount, Random.nextLong()))
        }
        player.shuffleModeEnabled = enabling
    }

    fun cycleRepeat() {
        player.repeatMode = when (player.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    // ---------- 歌词 ----------

    /**
     * 切歌时加载歌词 + 在线补全。
     *
     * 3.2.0 的刮削增强：
     * - **一次查全**：先读本地三级歌词，再按缺口发一次 [OnlineStore.lookup]，
     *   歌词 / 封面 / 专辑年份 / 命中曲目 id 一起拿回来。以前「歌词」和「封面」
     *   两条链路各调一次 lookup，两个国内源会被重复搜索，现在固定各搜一次。
     * - **快切取消**：切歌时取消上一首还没跑完的刮削任务，连着快切不再把请求全发出去；
     *   结果回来后仍按 songId 二次校验，不写回新歌。
     * - **不限制网络类型**：移动网络下照常自动补全（用户长期使用移动网络）。
     */
    fun loadLyrics(song: Song?) {
        if (song == null) {
            _lyrics.value = null
            _lyricOffset.value = 0L
            _onlineDetail.value = null
            onlineDetailSongId = -1L
            _scrapeStatus.value = ""
            com.mucar.player.player.SystemLyrics.clear(getApplication())
            return
        }
        onlineDetailSongId = song.id
        // 先把上次查到的详情填上（有缓存就是瞬间），再去补
        _onlineDetail.value = runCatching {
            com.mucar.player.data.online.OnlineStore.cached(getApplication(), song.id)
        }.getOrNull()
        _lyricOffset.value = Prefs.lyricOffset(song.id)
        // 切歌把上一首的评论状态清掉；评论只在真正滑到第三页时才联网拉
        if (_comments.value.songId != song.id) {
            commentsJob?.cancel()
            _comments.value = CommentsUi(songId = song.id)
        }
        if (lyricsForId == song.id) return
        lyricsForId = song.id
        translationJob?.cancel()
        pendingLanguage = null
        _translationStatus.value = ""
        _lyrics.value = null
        // 切歌先把上一首的歌词从通知栏 / 锁屏上撤掉，避免新歌配旧词
        com.mucar.player.player.SystemLyrics.clear(getApplication())

        // 3.4.2：本地歌词不再等待在线补全。
        // 以前整条 lookup（双源搜索 + 封面下载）跑完才提交 _lyrics，
        // 用户侧表现为切歌后 1~3.7 秒才出歌词，而本地 .lrc 实际只要几十毫秒。
        scrapeJob?.cancel()
        scrapeJob = viewModelScope.launch {
            val app = getApplication<Application>()
            val started = android.os.SystemClock.elapsedRealtime()

            // 1) 本地三级（同名 .lrc / 内嵌标签），完全不联网 —— 读到就立刻上屏
            val local = runCatching { LyricsProvider.loadLocal(app, song) }.getOrNull()
            if (lyricsForId == song.id) {
                com.mucar.player.data.AppLog.i(
                    "歌词",
                    "本地=${if (local != null) "${local.lines.size}行/${local.source}" else "无"} 歌曲=${song.title}" +
                        "(${android.os.SystemClock.elapsedRealtime() - started}ms)",
                )
                if (local != null) {
                    _lyrics.value = local
                    attachTranslation(song, local)
                }
            }

            // 2) 一次在线补全（只为补齐本地缺口：歌词没有、封面、详情）
            val autoLyrics = Prefs.onlineEnabled && Prefs.onlineAutoLyrics
            val autoCover = Prefs.onlineAutoCover
            val wantsOnline = Prefs.onlineEnabled && (autoLyrics || autoCover)
            val r = if (wantsOnline) {
                _scrapeStatus.value = "正在补全歌词 / 封面 / 详情..."
                runCatching {
                    com.mucar.player.data.online.OnlineStore.lookup(
                        context = app,
                        song = song,
                        wantLyrics = local == null && autoLyrics,
                        wantCover = autoCover,
                        wantMeta = true,
                    )
                }.getOrNull()
            } else null

            // 2.5) 3.4.15：JS 音源兜底。内置四平台没补齐的歌词/封面，交给用户导入的
            // LX 自定义源脚本再试一次；默认关闭、超时短、异常全降级，不影响播放。
            val jsFilled = if (wantsOnline && com.mucar.player.data.online.JsSourceFiller.isAvailable()) {
                runCatching {
                    com.mucar.player.data.online.JsSourceFiller.fill(
                        context = app,
                        song = song,
                        needLyrics = local == null && autoLyrics && r?.lyricsLrc.isNullOrBlank(),
                        needCover = autoCover && r?.coverUrl.isNullOrBlank(),
                    )
                }.getOrDefault(com.mucar.player.data.online.JsSourceFiller.Filled())
            } else com.mucar.player.data.online.JsSourceFiller.Filled()
            val finalLrc = r?.lyricsLrc?.takeIf { it.isNotBlank() } ?: jsFilled.lyricsLrc
            val finalCover = r?.coverUrl?.takeIf { it.isNotBlank() } ?: jsFilled.coverUrl

            // 3) 只有本地落空时才用在线歌词
            val result = local ?: if (autoLyrics) {
                finalLrc?.let { lrc ->
                    val (lines, synced) =
                        com.mucar.player.data.online.OnlineStore.toLyricLines(lrc)
                    if (lines.isEmpty()) null
                    else Lyrics(lines = lines, synced = synced, source = "网络 · 在线音源")
                }
            } else null
            if (lyricsForId == song.id && _queue.value.getOrNull(_index.value)?.id == song.id) {
                if (local == null) {
                    _lyrics.value = result
                    if (result != null) attachTranslation(song, result)
                }
            }

            // 4) 详情 + 封面落定
            // 3.4.14：补上 lyricsForId 检查。在线补全跑在网络线程，用户切歌后
            // 旧歌的结果才回来时，不能把旧封面/详情写进新歌界面（竞态串台）。
            if (r != null && lyricsForId == song.id &&
                _queue.value.getOrNull(_index.value)?.id == song.id &&
                onlineDetailSongId == song.id
            ) {
                _onlineDetail.value = r
                // 只有真正发过网络请求才记日志；命中缓存时别刷屏
                if (r.fromNetwork && r.note.isNotBlank()) record("在线补全: ${r.note}")
                if (jsFilled.note.isNotBlank()) record("JS 音源补全: ${jsFilled.note}")
                if (autoCover && finalCover != null) {
                    com.mucar.player.data.online.OnlineStore.ensureCover(app, song.id, finalCover)
                    // 下好了立刻换到当前媒体项上，不然通知栏要等下一首歌才显示新封面
                    applyCoverToCurrentItem(song)
                }
            }

            _scrapeStatus.value = when {
                !Prefs.onlineEnabled -> "已关闭"
                r == null -> "无需补全"
                !r.fromNetwork -> "已缓存，本次未联网"
                r.hasAny -> "补全完成 · " + when (r.storefront) {
                    "163" -> "网易云"
                    "QQ" -> "QQ音乐"
                    null -> "国内源"
                    else -> r.storefront ?: "国内源"
                }
                else -> "本次没有查到新内容"
            }
            val cost = android.os.SystemClock.elapsedRealtime() - started
            record(
                if (result == null) "歌词: 未找到(补全流程总耗时 ${cost}ms)"
                else "歌词: ${result.lines.size} 行 / ${result.source}(补全流程总耗时 ${cost}ms；本地歌词已提前显示)"
            )
        }
    }

    /**
     * 给当前歌词补译文。本地双语 LRC 自带译文、纯中文歌词、开关关闭时都不联网。
     * 对齐率不足时 TranslationStore 会整份丢弃，所以不会出现「译文贴错句」。
     */
    private val _translationStatus = MutableStateFlow("")
    val translationStatus: StateFlow<String> = _translationStatus.asStateFlow()
    private var translationJob: Job? = null
    private var pendingLanguage: String? = null

    fun confirmModelDownload() {
        val language = pendingLanguage ?: return
        val song = _queue.value.getOrNull(_index.value) ?: return
        val base = _lyrics.value ?: return
        pendingLanguage = null
        Prefs.approveModel(language)
        attachTranslation(song, base)
    }

    fun declineModelDownload() {
        pendingLanguage = null
        _translationStatus.value = "已取消模型下载；可在下次切歌或重新匹配时再试"
    }

    fun retryTranslation() {
        val song = _queue.value.getOrNull(_index.value) ?: return
        val base = _lyrics.value ?: return
        attachTranslation(song, base, force = true)
    }

    // ---------- 本地账号（借鉴多用户，纯端侧） ----------
    private val _activeAccountId = MutableStateFlow(com.mucar.player.data.AccountStore.activeId)
    val activeAccountId: StateFlow<String> = _activeAccountId.asStateFlow()

    fun accounts(): List<com.mucar.player.data.AccountStore.Account> =
        com.mucar.player.data.AccountStore.accounts()

    fun switchAccount(id: String, pin: String?): Boolean {
        if (!com.mucar.player.data.AccountStore.switchTo(id, pin)) return false
        _activeAccountId.value = com.mucar.player.data.AccountStore.activeId
        // 切换后重载收藏 / 歌单 / 历史，实现数据隔离
        _favorites.value = com.mucar.player.data.Prefs.favoriteIds()
        _playCounts.value = com.mucar.player.data.PlaylistStore.loadCounts()
        _recentIds.value = com.mucar.player.data.PlaylistStore.loadRecent()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            _playlists.value = com.mucar.player.data.PlaylistStore.loadPlaylists()
        }
        loadSongs(force = true)
        return true
    }

    fun createAccount(name: String, pin: String?) =
        com.mucar.player.data.AccountStore.create(name, pin)

    fun deleteAccount(id: String): Boolean =
        com.mucar.player.data.AccountStore.delete(id)

    // ---------- 听歌识曲 ----------
    private val _recogStatus = MutableStateFlow("")
    val recogStatus: StateFlow<String> = _recogStatus.asStateFlow()

    /** 构建库指纹（后台，逐首进度写回状态） */
    fun buildRecogLibrary() {
        val app = getApplication<Application>()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            _recogStatus.value = "开始为本地库构建指纹..."
            com.mucar.player.data.recog.RecognizerController.buildLibrary(app, _rawSongs.value, onProgress = { i, n ->
                _recogStatus.value = "指纹构建中 $i/$n"
            })
            _recogStatus.value = "指纹构建完成"
        }
    }

    /** 麦克风听歌识曲，返回匹配歌名 */
    fun identifySong(): String {
        val app = getApplication<Application>()
        if (!com.mucar.player.data.recog.RecognizerController.hasMicPermission(app)) {
            _recogStatus.value = "需要录音权限才能识别，请先授权"
            return ""
        }
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            _recogStatus.value = "正在监听 5 秒..."
            val db = com.mucar.player.data.recog.RecognizerController.fingerprintsCached(app, _rawSongs.value)
            val r = com.mucar.player.data.recog.RecognizerController.identify(app, db)
            _recogStatus.value = r?.let { "识别到: ${songTitle(it.first)}" } ?: "未识别到匹配歌曲（指纹库可能未构建或歌曲过短）"
        }
        return ""
    }

    private fun songTitle(songId: Long): String =
        _rawSongs.value.firstOrNull { it.id == songId }?.title ?: "ID $songId"

    private fun attachTranslation(song: Song, base: Lyrics, force: Boolean = false) {
        if (base.lines.all { it.text.isBlank() || !it.translation.isNullOrBlank() }) return
        if (!com.mucar.player.data.LyricLanguage.needsTranslation(base.lines)) {
            _translationStatus.value = "中文歌词无需翻译"
            return
        }
        if (!force && translationJob?.isActive == true) return
        translationJob?.cancel()
        pendingLanguage = null
        translationJob = viewModelScope.launch {
            val started = android.os.SystemClock.elapsedRealtime()
            var finish = "已结束"
            try {
            val app = getApplication<Application>()
            val out = if (Prefs.onlineEnabled && Prefs.onlineTranslation) {
                kotlinx.coroutines.withTimeoutOrNull(30_000L) {
                    com.mucar.player.data.online.TranslationStore.fetch(app, song, force = force)
                } ?: run {
                    finish = "在线查询超时，继续尝试端侧翻译"
                    com.mucar.player.data.online.TranslationStore.Outcome(note = finish)
                }
            } else com.mucar.player.data.online.TranslationStore.Outcome()
            if (lyricsForId != song.id || _queue.value.getOrNull(_index.value)?.id != song.id) {
                finish = "已取消(歌曲已切换)"
                return@launch
            }
            val cur = _lyrics.value ?: return@launch
            if (cur.lines.map { it.timeMs to it.text } != base.lines.map { it.timeMs to it.text }) return@launch
            if (out.lrc != null) {
                val (attached, n) = com.mucar.player.data.online.TranslationStore.attach(cur.lines, out.lrc)
                if (n > 0) {
                    _lyrics.value = cur.copy(lines = attached, translationSource = out.source)
                    _translationStatus.value = "已找到 $n 行(${out.source})"
                    finish = _translationStatus.value
                    return@launch
                }
            }
            val device = com.mucar.player.data.online.OnDeviceTranslation
            val language = device.language(cur.lines)
            if (language == null) {
                _translationStatus.value = "未识别到可翻译的外语歌词(或为中文，无需翻译)"
                return@launch
            }
            if (!Prefs.modelApproved(language)) {
                pendingLanguage = language
                _translationStatus.value = "等待确认下载${device.label(language)}模型"
                return@launch
            }
            _translationStatus.value = "正在准备${device.label(language)}端侧模型并翻译..."
            try {
                val translated = kotlinx.coroutines.withTimeout(90_000L) {
                    device.translate(cur.lines, language)
                }
                if (lyricsForId != song.id || _queue.value.getOrNull(_index.value)?.id != song.id || _lyrics.value !== cur) {
                    finish = "已取消(歌曲或歌词已变化)"
                    return@launch
                }
                _lyrics.value = cur.copy(lines = translated, translationSource = "ML Kit 端侧翻译")
                _translationStatus.value = "端侧翻译完成(${device.label(language)})"
                finish = _translationStatus.value
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                finish = "端侧翻译失败：90秒超时，可重试"
                _translationStatus.value = finish
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _translationStatus.value = "模型下载或翻译失败：${e.message ?: e.javaClass.simpleName}；请重试(国内网络可能无法连接模型服务)"
                finish = _translationStatus.value
            }
            } catch (e: kotlinx.coroutines.CancellationException) {
                finish = "已取消(切歌或重新匹配)"
                throw e
            } catch (e: Exception) {
                finish = "失败：${e.message ?: e.javaClass.simpleName}"
                _translationStatus.value = finish
            } finally {
                val status = if (finish == "已结束") _translationStatus.value.ifBlank { "未找到译文" } else finish
                com.mucar.player.data.AppLog.i("翻译", "${song.title}: $status(${android.os.SystemClock.elapsedRealtime() - started}ms)")
            }
        }
    }

    /**
     * 设置页刚打开「自动补封面」时单独补一次。
     * 主链路已经在 [loadLyrics] 里一次查全，这里只服务于开关切换的即时反馈。
     */
    private fun ensureOnlineMeta(song: Song) {
        if (!Prefs.onlineEnabled || !Prefs.onlineAutoCover) return
        scrapeJob?.cancel()
        scrapeJob = viewModelScope.launch {
            val app = getApplication<Application>()
            val r = runCatching {
                com.mucar.player.data.online.OnlineStore.lookup(
                    context = app,
                    song = song,
                    wantLyrics = false,
                    wantCover = true,
                    wantMeta = true,
                )
            }.getOrNull() ?: return@launch
            if (onlineDetailSongId != song.id) return@launch
            _onlineDetail.value = r
            if (r.coverUrl != null) {
                com.mucar.player.data.online.OnlineStore.ensureCover(app, song.id, r.coverUrl)
                applyCoverToCurrentItem(song)
            }
        }
    }

    /**
     * 把刚下载好的封面挂到当前播放项上。
     * 走 replaceMediaItem，会触发一次 onMediaItemTransition —— 先占住 mediaId 挡掉，
     * 否则会被当成切歌（播放次数 +1、进度重置）。
     */
    private fun applyCoverToCurrentItem(song: Song, refresh: Boolean = false) {
        loadCurrentArtwork(song, refresh)
    }

    private fun loadCurrentArtwork(song: Song, refresh: Boolean = false) {
        val item = player.currentMediaItem ?: return
        if (item.mediaId != song.id.toString()) return
        val onlineFile = com.mucar.player.data.online.OnlineStore.coverFile(getApplication(), song.id)
        val privateCover = com.mucar.player.data.SongTagOverrides.coverFileOrNull(getApplication(), song)
        val key = "${song.id}:${onlineFile.lastModified()}:${onlineFile.length()}:${privateCover?.lastModified()}:${privateCover?.length()}"
        if (!refresh && artworkKey == key) return
        artworkKey = key
        artworkJob?.cancel()
        artworkJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { CurrentArtwork.load(getApplication(), song) }
            val idx = player.currentMediaItemIndex
            val current = player.currentMediaItem ?: return@launch
            if (idx !in 0 until player.mediaItemCount || current.mediaId != song.id.toString() || artworkKey != key) return@launch
            com.mucar.player.data.AppLog.i("封面", "来源=${result.source} 有效位图=${result.detail} 数据=${result.bytes?.size ?: 0}B")
            if (result.bytes == null && current.mediaMetadata.artworkData == null) return@launch
            if (!refresh && current.mediaMetadata.artworkData?.contentEquals(result.bytes) == true) return@launch
            runCatching {
                lastTransitionMediaId = current.mediaId
                player.replaceMediaItem(idx, current.buildUpon()
                    .setMediaMetadata(CurrentArtwork.apply(current.mediaMetadata, result)).build())
            }.onFailure { com.mucar.player.data.AppLog.w("封面", "写入失败=${it.javaClass.simpleName}") }
        }
    }

    /**
     * 手动匹配当前歌曲：歌词 + 封面 + 详情一次查全。播放页按钮与设置页按钮共用。
     * [queryTitle]/[queryArtist] 用于文件名不规范时手动改检索词（SongSync/Halcyon 的做法）。
     *
     * 三条不能破的约束：
     * 1. **不清缓存**：国内源返回 200/0 条可能只是限流，先 clear() 会把已有封面弄丢；
     *    force 让 OnlineStore 内部重查，查不到时沿用旧值。
     * 2. **查询中切歌结果作废**：旧版 rematchOnline() 会拿旧 song 调 loadLyrics()，
     *    把上一首的歌词/详情写回当前状态。
     * 3. **刷新通知封面只走 replaceMediaItem（同 URI）**，不重新 prepare。
     */
    fun matchOnline(queryTitle: String? = null, queryArtist: String? = null) {
        val song = _queue.value.getOrNull(_index.value) ?: return
        val app = getApplication<Application>()
        val qt = queryTitle?.takeIf { it.isNotBlank() } ?: song.title
        val qa = queryArtist?.takeIf { it.isNotBlank() } ?: song.artist

        if (!Prefs.onlineEnabled) {
            _onlineMatch.value = OnlineMatchUi(
                songId = song.id, songTitle = song.title,
                queryTitle = qt, queryArtist = qa,
                finished = true, disabled = true,
                note = "在线补全已关闭，请到'设置 -> 在线补全'开启",
            )
            return
        }

        onlineMatchJob?.cancel()
        _onlineMatch.value = OnlineMatchUi(
            running = true, songId = song.id, songTitle = song.title,
            queryTitle = qt, queryArtist = qa,
        )
        onlineMatchJob = viewModelScope.launch {
            val before = runCatching {
                com.mucar.player.data.online.OnlineStore.cached(app, song.id)
            }.getOrNull()
            val r = runCatching {
                com.mucar.player.data.online.OnlineStore.lookup(
                    context = app,
                    song = song,
                    wantLyrics = true,
                    wantCover = true,
                    wantMeta = true,
                    force = true,
                    queryTitle = qt,
                    queryArtist = qa,
                )
            }.getOrElse { t ->
                com.mucar.player.data.online.OnlineStore.Result(
                    note = "查询异常：" + (t.message ?: t.javaClass.simpleName)
                )
            }

            // 约束 2：查询期间切了歌，这次结果一律作废，不碰当前状态
            if (_queue.value.getOrNull(_index.value)?.id != song.id) {
                _onlineMatch.value = OnlineMatchUi(
                    finished = true, aborted = true,
                    songId = song.id, songTitle = song.title,
                    queryTitle = qt, queryArtist = qa,
                    note = "匹配期间切了歌，这次结果作废",
                )
                return@launch
            }

            if (r.coverUrl != null) {
                // 只有封面地址真的变了才重新下载；否则只触发一次通知重画
                com.mucar.player.data.online.OnlineStore.ensureCover(
                    app, song.id, r.coverUrl, refresh = r.coverUrl != before?.coverUrl
                )
                applyCoverToCurrentItem(song, refresh = true)
            }
            // 译文：与歌词 / 封面 / 详情一起作为「匹配」的第 4 项。
            // 用面板里可能改过的检索词，force=true 忽略负缓存；结果同时写进缓存，
            // 接下来 loadLyrics() 触发的自动补译文会直接命中，不会重复发请求。
            val trans = if (Prefs.onlineTranslation) {
                com.mucar.player.data.online.TranslationStore.fetch(
                    context = app,
                    song = song,
                    queryTitle = qt,
                    queryArtist = qa,
                    force = true,
                )
            } else {
                com.mucar.player.data.online.TranslationStore.Outcome(note = "译文补全已关闭")
            }
            val transText = trans.lrc?.takeIf { it.isNotBlank() }
            if (transText != null) {
                val cur = _lyrics.value
                if (cur != null && lyricsForId == song.id) {
                    val (attached, n) =
                        com.mucar.player.data.online.TranslationStore.attach(cur.lines, transText)
                    if (n > 0 && _queue.value.getOrNull(_index.value)?.id == song.id) {
                        _lyrics.value = cur.copy(lines = attached, translationSource = trans.source)
                    }
                }
            }
            _onlineDetail.value = r
            // 新歌词可能带时间轴，重新走一遍四级来源（本地 .lrc 仍优先）
            lyricsForId = -1L
            loadLyrics(song)
            if (onlineDetailSongId == song.id) _onlineDetail.value = r
            PlaybackService.refreshNotification(app, force = true)
            record("在线匹配：" + r.note.ifBlank { "无结果" })

            val lineCount = r.lyricsLrc?.lineSequence()?.count { it.isNotBlank() } ?: 0
            _onlineMatch.value = OnlineMatchUi(
                songId = song.id, songTitle = song.title,
                queryTitle = qt, queryArtist = qa,
                finished = true, hasAny = r.hasAny,
                storefront = r.storefront,
                lyricLine = when {
                    r.instrumental && !r.hasLyrics -> "纯音乐，无歌词"
                    r.hasLyrics -> "已缓存 $lineCount 行" +
                        if (r.synced) "(带时间轴)" else "(纯文本)"
                    else -> "未找到"
                },
                coverLine = if (r.coverUrl != null) "已找到" else "未找到",
                detailLine = listOfNotNull(r.year, r.genre).joinToString(" · ").ifEmpty { "未找到" },
                translationLine = when {
                    !Prefs.onlineTranslation -> "未开启"
                    transText != null -> "已找到 ${trans.lineCount} 行(${trans.source})"
                    else -> "未找到"
                },
                note = r.note.ifBlank { "这次没有查到新内容" },
            )
        }
    }

    /** 设置页按钮：走同一套逻辑，结果会反映到「在线补全」说明和自检里 */
    fun rematchOnline() = matchOnline()

    // ---------- 播放页评论（QQ音乐单源，联网加载、不落盘） ----------

    /**
     * 加载当前歌曲的评论。只在用户滑到播放页第三页时调用，不预取、不落盘。
     * 同一首歌已经加载过就不再重复发请求；查询期间切歌，回来的结果按 songId 作废。
     */
    fun loadComments(
        song: Song?,
        page: Int = 0,
        force: Boolean = false,
        queryTitle: String? = null,
        queryArtist: String? = null,
    ) {
        if (song == null) return
        val cur = _comments.value
        if (!force && page == 0 && cur.songId == song.id && (cur.loaded || cur.loading)) return
        if (page > 0 && !cur.hasMore) return
        // 只有「用户手动改过词」才把检索词继续传给解析层；否则沿用已回写的缓存 id。
        // 注意 cur.queryTitle 是 CommentStore 回填的原始元数据（可能含 <unknown>），
        // 不能直接当成用户改过的词，否则刷新会把刚解析好的 id 覆盖掉。
        val sameSong = cur.songId == song.id
        val editedNow = queryTitle != null || queryArtist != null
        val userEdited = if (editedNow) true else (sameSong && cur.userEdited)
        val effTitle: String? = if (userEdited)
            (queryTitle ?: cur.queryTitle.takeIf { sameSong }) else null
        val effArtist: String? = if (userEdited)
            (queryArtist ?: cur.queryArtist.takeIf { sameSong }) else null
        commentsJob?.cancel()
        _comments.value = CommentsUi(
            songId = song.id,
            loading = true,
            page = page,
            hot = if (page == 0) emptyList() else cur.hot,
            latest = if (page > 0 && sameSong) cur.latest else emptyList(),
            total = if (sameSong) cur.total else 0,
            hitTitle = cur.hitTitle,
            hitArtist = cur.hitArtist,
            queryTitle = if (userEdited) (effTitle ?: "") else cur.queryTitle,
            queryArtist = if (userEdited) (effArtist ?: "") else cur.queryArtist,
            userEdited = userEdited,
            sources = if (sameSong) cur.sources else "",
        )
        commentsJob = viewModelScope.launch {
            val out = runCatching {
                CommentStore.load(getApplication(), song, page, effTitle, effArtist)
            }.getOrElse { t ->
                CommentStore.Outcome(
                    song.id, page,
                    note = "评论加载异常：" + (t.message ?: "未知错误"),
                )
            }
            // 查询期间切了歌，这次结果一律作废
            if (_comments.value.songId != song.id) return@launch
            _comments.value = if (page == 0) {
                CommentsUi(
                    songId = song.id,
                    hot = out.hot,
                    latest = out.latest,
                    total = out.total,
                    page = 0,
                    hasMore = out.hasMore,
                    loaded = out.ok,
                    note = out.note,
                    hitTitle = out.hitTitle,
                    hitArtist = out.hitArtist,
                    resolvedBy = out.resolvedBy,
                    queryTitle = out.queryTitle,
                    queryArtist = out.queryArtist,
                    userEdited = userEdited,
                    resolveNote = out.resolveNote,
                    sources = out.sources,
                )
            } else {
                _comments.value.copy(
                    loading = false,
                    page = page,
                    latest = _comments.value.latest + out.latest,
                    total = out.total.takeIf { it > 0 } ?: _comments.value.total,
                    hasMore = out.hasMore,
                    loaded = true,
                    note = out.note,
                    hitTitle = out.hitTitle.ifBlank { _comments.value.hitTitle },
                    hitArtist = out.hitArtist.ifBlank { _comments.value.hitArtist },
                )
            }
        }
    }

    /** 评论页「改歌名·歌手」重试：忽略旧 id，用用户填的检索词重新解析曲目并拉评论 */
    fun retryCommentsWithQuery(queryTitle: String, queryArtist: String) {
        val song = _queue.value.getOrNull(_index.value) ?: return
        // 两个都空就等于按原始元数据重来，仍然走强制刷新
        loadComments(song, 0, force = true, queryTitle = queryTitle, queryArtist = queryArtist)
    }

    /** 评论页下拉/点击刷新：强制重新联网拉第一页 */
    fun refreshComments() {
        val song = _queue.value.getOrNull(_index.value) ?: return
        loadComments(song, 0, force = true)
    }

    /** 评论页「加载更多」 */
    fun loadMoreComments() {
        val song = _queue.value.getOrNull(_index.value) ?: return
        val cur = _comments.value
        if (cur.songId != song.id || cur.loading || !cur.hasMore) return
        loadComments(song, cur.page + 1)
    }

    /** 关掉播放页面板时收干净状态，别让下次打开显示上一首的结果 */
    fun dismissOnlineMatch() {
        _onlineMatch.value = OnlineMatchUi()
    }

    /** 歌词整体提前/延后：deltaMs 正数=提前。按歌曲单独记住 */
    fun nudgeLyricOffset(deltaMs: Long) {
        val id = _queue.value.getOrNull(_index.value)?.id ?: return
        val next = (_lyricOffset.value + deltaMs).coerceIn(-10_000L, 10_000L)
        Prefs.setLyricOffset(id, next)
        _lyricOffset.value = next
    }

    fun resetLyricOffset() {
        val id = _queue.value.getOrNull(_index.value)?.id ?: return
        Prefs.clearLyricOffset(id)
        _lyricOffset.value = 0L
    }

    /** 歌词文件/权限诊断：设置页「歌词」区块用 */
    fun lyricsStatus(): String = buildString {
        val song = _queue.value.getOrNull(_index.value)
        if (song == null) {
            append("当前没有播放的歌。")
            return@buildString
        }
        val l = _lyrics.value
        appendLine("歌曲: ${song.title}")
        appendLine("文件: ${song.path.ifBlank { "（无路径）" }}")
        appendLine("当前偏移: ${_lyricOffset.value}ms")
        appendLine(
            "所有文件访问: " +
                if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R ||
                    android.os.Environment.isExternalStorageManager()
                ) "已允许(可读取同目录 .lrc)" else "未允许(只能读内嵌歌词)"
        )
        if (l == null) {
            appendLine("歌词: 未找到")
            appendLine("可把 ${song.path.substringBeforeLast('.').substringAfterLast('/')}.lrc 放进同一目录，或在设置里开启'所有文件访问'。")
        } else {
            appendLine("歌词: ${l.lines.size} 行，来源 ${l.source}，${if (l.synced) "带时间轴" else "纯文本"}${if (l.wordLevel) "，逐字" else ""}")
        }
        appendLine()
        appendLine("--- 系统播放界面(通知栏 / 锁屏)---")
        appendLine(com.mucar.player.player.SystemLyrics.debugState())
        appendLine()
        appendLine("--- 歌曲衔接 ---")
        appendLine(com.mucar.player.player.CrossfadeEngine.status())
        appendLine()
        appendLine("--- 翻译歌词 ---")
        val ly = _lyrics.value
        val transCount = ly?.lines?.count { !it.translation.isNullOrBlank() } ?: 0
        appendLine(
            "显示 " + on(Prefs.showTranslation) + "，联网 " + on(Prefs.onlineTranslation) +
                "，" + if (transCount > 0) {
                    transCount.toString() + " 行(" + (ly?.translationSource ?: "本地双语 LRC") + ")"
                } else "无"
        )
        appendLine()
        appendLine("--- 在线补全 ---")
        appendLine(
            "开关 " + on(Prefs.onlineEnabled) + "，自动歌词 " + on(Prefs.onlineAutoLyrics) +
                "，自动封面 " + on(Prefs.onlineAutoCover)
        )
        val od = _onlineDetail.value
        appendLine(
            if (od == null) "当前歌曲还没有在线记录"
            else "歌词源 " + (od.lyricSource ?: "无") +
                "，封面源 " + (od.metaSource ?: "无") +
                "，店面 " + (when (od.storefront) {
                    "163" -> "网易云"
                    "QQ" -> "QQ音乐"
                    else -> od.storefront ?: "无"
                }) +
                "，" + od.note
        )
        if (od != null && od.checkedAt > 0) {
            val min = (System.currentTimeMillis() - od.checkedAt) / 60_000L
            appendLine(
                "上次联网查询 " + (if (min < 1) "不到 1 分钟" else "${min} 分钟") + "前" +
                    if (od.hasAny) "(已缓存，不会再发请求)" else "(负缓存，6 小时内不自动重试)"
            )
        }
        appendLine()
        appendLine("--- 耳机与蓝牙 ---")
        appendLine(com.mucar.player.player.MediaButtons.status())
        appendLine(com.mucar.player.player.AudioRouteMonitor.status())
        append(com.mucar.player.player.AudioRouteMonitor.describeRouteNow(getApplication()))
    }

    // ---------- 睡眠定时 ----------

    fun startSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        val total = minutes * 60
        _sleepRemainSec.value = total
        sleepJob = viewModelScope.launch {
            var remain = total
            while (remain > 0 && isActive) {
                delay(1000)
                remain--
                _sleepRemainSec.value = remain
            }
            if (isActive) {
                player.pause()
                _sleepRemainSec.value = null
            }
        }
    }

    fun cancelSleepTimer() {
        sleepJob?.cancel()
        sleepJob = null
        _sleepRemainSec.value = null
    }

    // ---------- 音效 ----------

    fun selectPreset(presetId: String) = effects.selectPreset(presetId)

    fun setCustom(
        bass: Int? = null,
        mid: Int? = null,
        treble: Int? = null,
        surround: Int? = null,
        loudness: Int? = null,
    ) = effects.setCustom(bass, mid, treble, surround, loudness)

    fun setEffectsEnabled(enabled: Boolean) = effects.setEnabled(enabled)

    // ---------- 主题 ----------

    fun setThemeMode(mode: Int) {
        Prefs.themeMode = mode
        _themeMode.value = mode
    }

    fun setDynamicColor(enabled: Boolean) {
        Prefs.dynamicColor = enabled
        _dynamicColor.value = enabled
    }

    fun setLyricsColor(index: Int) {
        Prefs.lyricsColor = index
        _lyricsColor.value = index
    }

    // ---------- 桌面浮动歌词 ----------

    fun setFloatingLyrics(enabled: Boolean) {
        Prefs.floatingLyrics = enabled
        _floatingLyrics.value = enabled
        if (enabled) {
            FloatingLyrics.show(getApplication())
            val song = _queue.value.getOrNull(_index.value)
            FloatingLyrics.update(song?.title, null)
        } else {
            FloatingLyrics.hide(getApplication())
        }
    }

    // ---------- 音频输出 ----------

    fun setHiResFloatOutput(enabled: Boolean) {
        Prefs.hiResFloatOutput = enabled
        _hiResFloatOutput.value = enabled
    }

    private fun errorCodeName(code: Int): String = when (code) {
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "文件不存在"
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "无读取权限"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED -> "容器格式损坏/不支持"
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> "容器格式不支持"
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> "清单不支持"
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED -> "解码器初始化失败"
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED -> "找不到解码器"
        PlaybackException.ERROR_CODE_DECODING_FAILED -> "解码失败"
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> "音频格式不支持"
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED -> "音频输出初始化失败(采样率/位深不支持)"
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED -> "音频输出写入失败"
        else -> "未知错误"
    }

    // ---------- 歌单 ----------

    private val _playlistImportStatus = MutableStateFlow<String?>(null)
    val playlistImportStatus: StateFlow<String?> = _playlistImportStatus.asStateFlow()

    fun importPlaylist(uri: Uri, displayName: String) {
        if (_playlistImportStatus.value == "正在导入歌单...") return
        _playlistImportStatus.value = "正在导入歌单..."
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use {
                        parseLocalPlaylist(it, _rawSongs.value)
                    } ?: error("无法读取所选文件")
                }
                if (result.songIds.isEmpty()) {
                    _playlistImportStatus.value = "未导入：命中 0 首，缺失 ${result.missing} 首(库内无匹配歌曲)"
                    return@launch
                }
                val base = displayName.substringBeforeLast('.').trim().ifBlank { "导入歌单" }
                val current = _playlists.value.toMutableList()
                var name = base
                var number = 2
                while (current.any { it.name == name } || name == "最近播放" || name == "最常播放") {
                    name = "$base ($number)"
                    number++
                }
                current += Playlist(name, result.songIds)
                PlaylistStore.savePlaylists(current)
                _playlists.value = current
                _playlistImportStatus.value = "已导入'$name'：命中 ${result.matched} 首，缺失 ${result.missing} 首，去重后 ${result.songIds.size} 首"
            } catch (e: Exception) {
                _playlistImportStatus.value = "导入失败：${e.message ?: "无法读取文件"}"
            }
        }
    }

    fun createPlaylist(name: String) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val cur = _playlists.value.toMutableList()
            if (cur.any { it.name == name.trim() }) return@launch
            cur += Playlist(name.trim(), emptyList())
            PlaylistStore.savePlaylists(cur)
            _playlists.value = cur
        }
    }

    fun deletePlaylist(name: String) {
        viewModelScope.launch {
            val cur = _playlists.value.filterNot { it.name == name }
            PlaylistStore.savePlaylists(cur)
            _playlists.value = cur
        }
    }

    fun addToPlaylist(playlistName: String, song: Song) {
        viewModelScope.launch {
            val cur = _playlists.value.toMutableList()
            val idx = cur.indexOfFirst { it.name == playlistName }
            if (idx < 0) {
                cur += Playlist(playlistName, listOf(song.id))
            } else {
                val p = cur[idx]
                if (song.id in p.songIds) return@launch
                cur[idx] = p.copy(songIds = p.songIds + song.id)
            }
            PlaylistStore.savePlaylists(cur)
            _playlists.value = cur
        }
    }

    fun removeFromPlaylist(playlistName: String, songId: Long) {
        viewModelScope.launch {
            val cur = _playlists.value.toMutableList()
            val idx = cur.indexOfFirst { it.name == playlistName }
            if (idx >= 0) {
                cur[idx] = cur[idx].copy(songIds = cur[idx].songIds - songId)
                PlaylistStore.savePlaylists(cur)
                _playlists.value = cur
            }
        }
    }

    /** 全部随机播放 */
    fun playAllShuffled(songs: List<Song>) {
        val clean = songs.distinctBy { it.id }
        if (clean.isEmpty()) return
        player.shuffleModeEnabled = false
        play(clean, 0)
        player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(clean.size, Random.nextLong()))
        player.shuffleModeEnabled = true
    }

    /**
     * 通知栏 / 锁屏封面：MediaStore 的专辑封面 URI。
     * 拿不到时只影响图片，不影响文字与按钮。
     */
}
