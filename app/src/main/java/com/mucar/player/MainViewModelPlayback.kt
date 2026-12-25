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

// MainViewModel 拆分：MainViewModelPlayback.kt（扩展函数，逻辑与原 MainViewModel.kt 逐行一致）


/** 只在启动时恢复一次，避免用户手动清空队列后又被自动填回来 */

/**
 * 重新打开 App 时，把退出前那首歌放回播放器：队列、第几首、进度全部还原，
 * 但**不自动出声**（暂停态）。用户按一下播放就从原位置继续。
 */
internal fun MainViewModel.restoreLastSessionIfPossible() {
    if (restoredOnce) return
    if (player.mediaItemCount > 0) {
        restoredOnce = true
        return
    }
    if (!Prefs.restoreLastSession) {
        restoredOnce = true
        refreshContinueSession()
        return
    }
    val saved = Prefs.loadSession() ?: run {
        restoredOnce = true
        return
    }
    val library = (_rawSongs.value + _onlineSongs.value).distinctBy { it.id }
    if (library.isEmpty()) return // 曲库还没读到，等下一次
    restoredOnce = true
    val resolved = com.mucar.player.data.SessionResume.resolve(
        savedIds = saved.ids,
        savedIndex = saved.index,
        currentId = saved.currentId,
        positionMs = saved.position,
        library = library,
    ) ?: run {
        record("上次播放的歌已经不在曲库里，跳过恢复")
        refreshContinueSession()
        return
    }
    applySavedSession(saved, resolved, autoPlay = false)
    refreshContinueSession()
}

/** 把上次会话快照装进播放器：启动恢复（暂停态）与首页「继续播放」（直接出声）共用。 */
internal fun MainViewModel.applySavedSession(
    saved: Prefs.SavedSession,
    resolved: com.mucar.player.data.SessionResume.Resolved,
    autoPlay: Boolean,
) {
    val songs = resolved.queue
    val index = resolved.index
    val pos = resolved.positionMs
    _queue.value = songs
    _index.value = index
    _position.value = pos
    // 先占住 mediaId，避免这次 setMediaItems 被当成「切歌」去加播放次数
    lastTransitionMediaId = songs[index].id.toString()
    artworkKey = null
    player.setMediaItems(songs.map { mediaItemForSong(it) }, index, pos)
    val currentOnline = com.mucar.player.data.online.OnlineTrack.isOnline(songs[index])
    _isOnlinePlay.value = currentOnline
    // 在线曲目也直接 prepare：DataSource 层懒解析直链，暂停态恢复同样能预热
    player.prepare()
    loadCurrentArtwork(songs[index])
    player.playWhenReady = autoPlay
    if (currentOnline) ensureOnlineResolved(index, autoPlayAfter = autoPlay, startPositionMs = pos)
    preResolveOnlineAround(index)
    // 恢复退出前的随机 / 循环模式。setMediaItems 已按 index+pos 定位好
    // 当前歌曲，这里再补上模式，避免 shuffle 影响「退出前那首」的定位。
    // 1.4.16：不能钳到 REPEAT_MODE_ONE——ALL(2) 会被压成单曲循环(1)
    player.repeatMode = com.mucar.player.data.PlayMode.normalize(saved.repeat)
    player.shuffleModeEnabled = saved.shuffle
    _shuffle.value = saved.shuffle
    _repeat.value = player.repeatMode
    record("恢复上次播放: ${songs[index].title}(第 ${index + 1}/${songs.size} 首，${pos}ms，随机=${saved.shuffle}，循环=${player.repeatMode}，自动播放=$autoPlay)")

    // 服务起来，通知栏 / 锁屏 / 蓝牙上立刻有这首
    runCatching {
        androidx.core.content.ContextCompat.startForegroundService(
            getApplication(),
            Intent(getApplication(), PlaybackService::class.java),
        )
    }
}

/** 首页「继续播放」一键恢复：已装载同一首就直接播，否则按快照重建队列并从进度处出声。 */
fun MainViewModel.resumeLastSession() {
    val saved = Prefs.loadSession()
    val current = _queue.value.getOrNull(_index.value)
    if (saved != null && player.mediaItemCount > 0 && current?.id == saved.currentId) {
        com.mucar.player.player.CrossfadeEngine.cancel()
        player.play()
        return
    }
    if (saved == null) {
        refreshContinueSession()
        return
    }
    val resolved = com.mucar.player.data.SessionResume.resolve(
        savedIds = saved.ids,
        savedIndex = saved.index,
        currentId = saved.currentId,
        positionMs = saved.position,
        library = (_rawSongs.value + _onlineSongs.value).distinctBy { it.id },
    ) ?: run {
        refreshContinueSession()
        return
    }
    restoredOnce = true
    com.mucar.player.player.CrossfadeEngine.cancel()
    applySavedSession(saved, resolved, autoPlay = true)
}

/** 按 Prefs 快照 + 当前曲库刷新首页「继续播放」卡（曲库到位、暂停、切歌后调用）。 */
internal fun MainViewModel.refreshContinueSession() {
    val saved = Prefs.loadSession()
    _continueSession.value = saved?.let {
        com.mucar.player.data.SessionResume.resolve(
            savedIds = it.ids,
            savedIndex = it.index,
            currentId = it.currentId,
            positionMs = it.position,
            library = (_rawSongs.value + _onlineSongs.value).distinctBy { it.id },
        )?.let { r ->
            com.mucar.player.data.ContinueSession(
                song = r.song,
                positionMs = r.positionMs,
                queueSize = r.queue.size,
                index = r.index,
            )
        }
    }
}

fun MainViewModel.setRestoreLastSession(enabled: Boolean) {
    Prefs.restoreLastSession = enabled
    _restoreLastSession.value = enabled
}

/**
 * 回到前台时调用。
 *
 * 服务被澎湃 OS 回收时，播放器（进程内单例）还在、歌还在放，但 MediaSession 已经没了，
 * 于是通知栏、锁屏两处一起变空。这里把服务重新拉起来，会话和通知随即恢复。
 */
fun MainViewModel.onAppForeground() {
    // 先把播放器真实状态同步回 UI 状态（见 syncPlaybackStateFromPlayer），
    // 否则退桌面期间 Activity/VM 被回收重建后，首页会误报暂停。
    syncPlaybackStateFromPlayer()
    if (player.mediaItemCount == 0) return
    SessionState.save(player, force = true)
    refreshContinueSession()
    PlaybackService.ensureRunning(getApplication())
}

/**
 * 把单例播放器（PlayerHolder）的真实状态同步回 ViewModel 的 UI 状态。
 *
 * 根因（1.4.29 修）：播放器是进程单例、靠前台服务在后台继续放；但退桌面后
 * HyperOS 可能回收 Activity，连带 ViewModel 一起销毁。回前台时新建的 VM
 * 队列为空、_isPlaying=false，监听器只能收到「之后」的变化事件，当前正在
 * 播放这一事实永远补不回来——于是迷你条消失、首页「继续播放」卡冒出来
 * 显示播放键，歌却明明在放。restoreLastSessionIfPossible 见播放器里有歌
 * 就直接返回，也没做这次接管。
 *
 * 因此 VM 初始化、回前台、曲库到位三处都调用本函数对齐：播放/暂停、
 * 队列（按 mediaId 从曲库/在线目录还原，曲库还没到位时先用 MediaItem
 * 元数据占位，曲库到位后再升级成真歌曲）、下标、进度、随机/循环。
 * 返回播放器里是否有歌。
 */
internal fun MainViewModel.syncPlaybackStateFromPlayer(): Boolean {
    if (player.mediaItemCount == 0) return false
    val idx = player.currentMediaItemIndex.coerceIn(0, player.mediaItemCount - 1)
    val currentId = player.currentMediaItem?.mediaId?.toLongOrNull()
    val queueCurrent = _queue.value.getOrNull(_index.value)
    // 占位歌曲（元数据拼的、时长 0）若已能在曲库里找到真身，也要重建升级
    val placeholders = _queue.value.filter { it.durationMs == 0L && it.path.isEmpty() }
    val library by lazy {
        (_rawSongs.value + _onlineSongs.value).distinctBy { it.id }.associateBy { it.id }
    }
    val needRebuild = _queue.value.size != player.mediaItemCount ||
        queueCurrent?.id != currentId ||
        placeholders.any { it.id in library }
    if (needRebuild) {
        _queue.value = (0 until player.mediaItemCount).map { i ->
            val item = player.getMediaItemAt(i)
            val id = item.mediaId.toLongOrNull()
            library[id] ?: run {
                val md = item.mediaMetadata
                val artwork = md.artworkUri?.toString()
                Song(
                    id = id ?: -(i + 1).toLong(),
                    uri = item.localConfiguration?.uri?.toString().orEmpty(),
                    title = md.title?.toString()?.takeIf { it.isNotBlank() } ?: "未知歌曲",
                    artist = md.artist?.toString().orEmpty(),
                    album = md.albumTitle?.toString().orEmpty(),
                    albumId = artwork?.substringAfterLast('/')?.toLongOrNull() ?: 0L,
                    durationMs = if (i == idx) player.duration.coerceAtLeast(0L) else 0L,
                    coverUrl = artwork?.takeIf { it.startsWith("http") },
                )
            }
        }
        record("接管单例播放器状态: 队列 ${_queue.value.size} 首，当前第 ${idx + 1} 首")
    }
    _index.value = idx
    _isPlaying.value = com.mucar.player.data.SessionResume.isEffectivelyPlaying(
        isPlaying = player.isPlaying,
        playWhenReady = player.playWhenReady,
        endedOrIdle = player.playbackState == Player.STATE_ENDED ||
            player.playbackState == Player.STATE_IDLE,
    )
    _position.value = player.currentPosition.coerceAtLeast(0L)
    _duration.value = player.duration.coerceAtLeast(0L)
    _shuffle.value = player.shuffleModeEnabled
    _repeat.value = player.repeatMode
    // 占住当前 mediaId，避免接管后第一次元数据刷新被当成切歌重复计数
    currentId?.let { lastTransitionMediaId = it.toString() }
    _isOnlinePlay.value = _queue.value.getOrNull(idx)?.let {
        com.mucar.player.data.online.OnlineTrack.isOnline(it)
    } == true
    restoredOnce = true
    return true
}


fun MainViewModel.play(list: List<Song>, index: Int) {
    val cleanList = list.distinctBy { it.id }
    if (cleanList.isEmpty()) return
    val start = index.coerceIn(0, cleanList.lastIndex)
    // 移动网络播放关：起始曲是网络曲目就不开始（队列保持原样，可改播本地歌）
    if (!com.mucar.player.data.CellularNetwork
            .canPlaySong(getApplication(), cleanList[start])
    ) {
        _onlineStatus.value =
            com.mucar.player.data.CellularPolicy.PLAY_BLOCKED_MESSAGE
        android.widget.Toast.makeText(
            getApplication(),
            com.mucar.player.data.CellularPolicy.PLAY_BLOCKED_MESSAGE,
            android.widget.Toast.LENGTH_LONG,
        ).show()
        record("移动网络播放已关，拦截播放: ${cleanList[start].title}")
        return
    }
    playSession++ // 作废仍在进行的后台补全
    onlineConsecutiveFailures = 0
    cleanList.getOrNull(index.coerceIn(0, cleanList.lastIndex))?.let {
        onlineRetryCounts.remove(it.id)
        if (com.mucar.player.data.online.OnlineTrack.isOnline(it)) {
            com.mucar.player.data.online.OnlineUrlCache.resetExclusions(it.uri)
        }
    }
    subsonicFillJob?.cancel()

    com.mucar.player.data.online.OnlineTrackStore.rememberAll(cleanList)
    _onlineSongs.value = com.mucar.player.data.online.OnlineTrackStore.load()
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
    player.setMediaItems(playable.map { mediaItemForSong(it) }, start, 0L)
    val startOnline = com.mucar.player.data.online.OnlineTrack.isOnline(cleanList[start])
    _isOnlinePlay.value = startOnline
    player.prepare()
    if (startOnline && !com.mucar.player.data.online.OnlineUrlCache.isResolved(cleanList[start].uri)) {
        _onlineStatus.value = "正在解析在线地址（多源竞速）..."
    }
    loadCurrentArtwork(cleanList[start])
    player.playWhenReady = true
    if (startOnline) ensureOnlineResolved(start, autoPlayAfter = true)
    preResolveOnlineAround(start)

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
 * 用 MusicFree 插件把本地歌曲解析成在线播放直链（getMediaSource），
 * 替换当前 MediaItem 的 uri 播放。直链会过期，只做临时播放：
 * 不写队列快照、不参与「恢复上次播放」。失败/无插件时保留本地播放。
 */

fun MainViewModel.playOnline(song: Song) {
    if (com.mucar.player.data.CellularNetwork.isPlayBlocked(getApplication())) {
        _onlineStatus.value =
            com.mucar.player.data.CellularPolicy.PLAY_BLOCKED_MESSAGE
        android.widget.Toast.makeText(
            getApplication(),
            com.mucar.player.data.CellularPolicy.PLAY_BLOCKED_MESSAGE,
            android.widget.Toast.LENGTH_LONG,
        ).show()
        return
    }
    if (!com.mucar.player.data.Prefs.pluginEnabled) {
        _onlineStatus.value = "未启用 MusicFree 插件，无法在线播放"
        record("在线播放: 未启用 MusicFree 插件")
        return
    }
    _onlineStatus.value = "正在解析在线地址..."
    record("在线播放: ${song.title} 解析中")
    onlineJob?.cancel()
    onlineJob = viewModelScope.launch {
        val app = getApplication<Application>()
        val url = com.mucar.player.data.online.OnlinePlayback.resolveUrl(app, song)
        if (url == null) {
            _onlineStatus.value = "MusicFree 插件未解析到可用地址(请确认已导入并启用插件)"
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
        _onlineStatus.value = "在线播放 · MusicFree 插件"
        record("在线播放: ${song.title} 已连接(MusicFree 插件)")
        // 正常播放落盘不受在线影响：仅本地队列走快照
    }
}

/** 3.4.17：退出在线播放，回到本地文件那首 */
fun MainViewModel.stopOnline() {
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
fun MainViewModel.toggleOnline() {
    val song = _queue.value.getOrNull(_index.value) ?: return
    // 队列内在线曲目本身就是在线播放，旧的单曲切换会毁队列，直接忽略
    if (com.mucar.player.data.online.OnlineTrack.isOnline(song)) return
    if (_isOnlinePlay.value) stopOnline()
    else playOnline(song)
}

/** 兼容旧调用：已解析直链也进统一队列（收藏/最近播放可用）。 */
fun MainViewModel.playOnlineUrl(url: String, title: String, artist: String, album: String, platform: String = "") {
    val result = com.mucar.player.data.online.OnlineSearch.Result(
        source = com.mucar.player.data.online.SourceIds.QQ,
        sourceLabel = platform.ifBlank { "在线" },
        songId = title + "|" + artist,
        songmid = "",
        title = title, artist = artist, album = album,
        durationMs = 0L, coverUrl = null,
    )
    val song = com.mucar.player.data.online.OnlineTrackRef.fromResult(result).toSong()
    com.mucar.player.data.online.OnlineUrlCache.seed(song.uri, com.mucar.player.data.online.ResolvedOnline(
        url = url, platformLabel = platform.ifBlank { "在线" },
        pluginName = "MusicFree 插件", attemptKey = "legacy|${song.id}",
    ))
    play(listOf(song), 0)
}

/** 在线/本地统一 MediaItem：在线未解析时用占位 URI，解析后 replaceMediaItem 换直链。 */
internal fun MainViewModel.mediaItemForSong(song: Song): MediaItem {
    val ref = com.mucar.player.data.online.OnlineTrack.refOf(song)
        ?: return song.toMediaItem(
            com.mucar.player.data.online.OnlineStore.coverFile(getApplication(), song.id)
        )
    return MediaItem.Builder()
        .setUri(song.uri)
        .setMediaId(song.id.toString())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(song.title)
                .setArtist(song.artist)
                .setAlbumTitle(song.album)
                .setAlbumArtist(song.artist)
                .setArtworkUri(ref.coverUrl?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) })
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .build()
        )
        .build()
}

/** 搜索结果整队播放：在线歌曲与本地歌曲同队列，可下一首/收藏/最近播放。 */
fun MainViewModel.playOnlineResults(
    results: List<com.mucar.player.data.online.OnlineSearch.Result>,
    index: Int,
) {
    if (results.isEmpty()) return
    val songs = results.map {
        com.mucar.player.data.online.OnlineTrackRef.fromResult(it).toSong()
    }
    play(songs, index)
}

/** 预热队列某首在线歌的直链缓存（与 DataSource loader 共用单飞，不替换 MediaItem）。 */
internal fun MainViewModel.ensureOnlineResolved(
    index: Int,
    autoPlayAfter: Boolean,
    startPositionMs: Long = 0L,
) {
    val song = _queue.value.getOrNull(index) ?: return
    val ref = com.mucar.player.data.online.OnlineTrack.refOf(song) ?: return
    if (com.mucar.player.data.CellularNetwork.isPlayBlocked(getApplication())) {
        if (index == _index.value) {
            _onlineStatus.value =
                com.mucar.player.data.CellularPolicy.PLAY_BLOCKED_MESSAGE
        }
        return
    }
    if (com.mucar.player.data.online.OnlineUrlCache.isResolved(song.uri)) {
        if (index == _index.value) {
            val resolved = com.mucar.player.data.online.OnlineUrlCache.peek(song.uri)
            if (resolved != null) {
                _onlineStatus.value = "在线播放 · ${resolved.platformLabel} · ${resolved.pluginName}"
            }
        }
        return
    }
    if (!com.mucar.player.data.online.OnlineSearch.hasUsablePlugin()) {
        if (index == _index.value) {
            _onlineStatus.value = "未导入/启用 MusicFree 插件：到 设置 → 媒体库 → MusicFree 插件 导入插件后即可在线播放"
        }
        return
    }
    val isCurrent = index == _index.value
    if (isCurrent) _onlineStatus.value = "正在解析在线地址（多源竞速）..."
    // 取消旧竞速（1.4.14）：当前曲目的新解析取消上一首未完成的当前竞速
    // 与旧预热；预热只取消旧预热，不动当前。连同单飞 Deferred 一起取消，
    // 旧竞速真正停下，不与新歌抢插件/网络资源。
    if (isCurrent) {
        if (onlineResolveUri != song.uri) {
            onlineResolveJob?.cancel()
            onlineResolveUri?.let {
                com.mucar.player.data.online.OnlineUrlCache.cancelResolve(it)
            }
        }
        onlinePrewarmWaitJob?.cancel()
        if (onlinePrewarmUri != song.uri) {
            onlinePrewarmJob?.cancel()
            onlinePrewarmUri?.let {
                com.mucar.player.data.online.OnlineUrlCache.cancelResolve(it)
            }
            onlinePrewarmJob = null
            onlinePrewarmUri = null
        }
    } else if (onlinePrewarmUri != song.uri) {
        onlinePrewarmJob?.cancel()
        onlinePrewarmUri?.let {
            com.mucar.player.data.online.OnlineUrlCache.cancelResolve(it)
        }
    }
    val job = viewModelScope.launch {
        val resolved = com.mucar.player.data.online.OnlineUrlCache.resolve(
            ref,
            // 预热降并发：当前曲目竞速/换源重试优先，预热不抢 JS 闸门
            raceWindow = if (isCurrent) 4 else 2,
        )
        if (_queue.value.getOrNull(_index.value)?.id != song.id) return@launch
        if (resolved == null) {
            val reason = com.mucar.player.data.online.OnlineSearch.lastResolveFailure
            _onlineStatus.value = "所有插件都未解析到可用地址，可换一首或检查 MusicFree 插件" +
                if (reason.isNotBlank()) "（$reason）" else ""
            record("在线播放解析失败: ${song.title}")
        } else {
            _isOnlinePlay.value = true
            _onlineStatus.value = "在线播放 · ${resolved.platformLabel} · ${resolved.pluginName}"
            record("在线播放: ${song.title} 已连接(${resolved.pluginName}/${resolved.platformLabel})")
        }
    }
    if (isCurrent) {
        onlineResolveJob = job
        onlineResolveUri = song.uri
    } else {
        onlinePrewarmJob = job
        onlinePrewarmUri = song.uri
    }
}

/**
 * 提前解析下一首在线歌，避免自动切歌时才等插件（切歌不卡优先）。
 * 1.4.12：当前曲目还没解析成功时不预热下一首——此前当前竞速 4 路 +
 * 预热再 4 路，同插件同密钥 8 路并发打接口，易限流全超时。
 * 当前解析完成（成功或失败）后再预热下一首，串行等当前完成。
 */
internal fun MainViewModel.preResolveOnlineAround(index: Int) {
    val next = _queue.value.getOrNull(index + 1) ?: return
    if (!com.mucar.player.data.online.OnlineTrack.isOnline(next)) return
    if (com.mucar.player.data.online.OnlineUrlCache.isResolved(next.uri)) return
    val current = _queue.value.getOrNull(index) ?: return
    val currentRef = com.mucar.player.data.online.OnlineTrack.refOf(current)
    onlinePrewarmWaitJob?.cancel()
    onlinePrewarmWaitJob = viewModelScope.launch {
        // 防卡死（真机 19:02 日志）：当前曲目刚解析出直链就预热下一首，
        // 当前随即 3003 换源重试时，预热 4 路与重试 4 路抢 JS 实例闸门
        // （上限 6），重试的头部插件排队 5s 后「引擎繁忙」全失败，
        // 后面几首同样被堵。预热延后 8s：当前真播起来（或已换源落定）
        // 再预热，且预热竞速窗口降到 2（见 ensureOnlineResolved）。
        if (currentRef != null &&
            !com.mucar.player.data.online.OnlineUrlCache.isResolved(current.uri)
        ) {
            com.mucar.player.data.online.OnlineUrlCache.resolve(currentRef)
        }
        delay(8_000L)
        // 期间用户切歌/当前曲目已换，旧预热作废
        if (_index.value != index) return@launch
        if (_queue.value.getOrNull(index)?.id != current.id) return@launch
        if (_queue.value.getOrNull(index + 1)?.id != next.id) return@launch
        ensureOnlineResolved(index + 1, autoPlayAfter = false)
    }
}

/**
 * 在线直链播放中途失效（403/过期/断流）自动换源：排除刚失败的尝试，
 * 重新 prepare 从原进度续播，DataSource 会竞速解析下一个源。
 * 单曲最多重试 3 轮；耗尽后跳下一首，连续失败 3 首则停下报错防无限跳歌。
 * 暂停态出错不换源不跳歌（开机恢复没网时不自动跳走）。
 */
internal fun MainViewModel.retryOnlineAfterError(error: PlaybackException): Boolean {
    val index = _index.value
    val song = _queue.value.getOrNull(index) ?: return false
    if (!com.mucar.player.data.online.OnlineTrack.isOnline(song)) return false
    if (!player.playWhenReady) return false
    val retries = (onlineRetryCounts[song.id] ?: 0) + 1
    if (retries > 3) {
        onlineConsecutiveFailures++
        if (onlineConsecutiveFailures >= 3 || !player.hasNextMediaItem()) {
            _onlineStatus.value = "在线播放连续失败，已停止自动跳歌"
            return false
        }
        _onlineStatus.value = "「${song.title}」所有插件失败，跳到下一首"
        record("在线播放跳过: ${song.title}")
        player.seekToNextMediaItem()
        player.prepare()
        player.playWhenReady = true
        return true
    }
    onlineRetryCounts[song.id] = retries
    com.mucar.player.data.online.OnlineUrlCache.invalidate(song.uri)
    val pos = player.currentPosition.coerceAtLeast(0L)
    _onlineStatus.value = "直链失效，正在换源重试（$retries/3）..."
    record("在线直链失效换源: ${song.title} 第 $retries 次 code=${error.errorCode}")
    com.mucar.player.player.CrossfadeEngine.cancel()
    // 换源重试优先于预热：撤掉预热等待/竞速，JS 闸门全给当前曲目
    onlinePrewarmWaitJob?.cancel()
    onlinePrewarmJob?.cancel()
    onlinePrewarmUri?.let {
        com.mucar.player.data.online.OnlineUrlCache.cancelResolve(it)
    }
    onlinePrewarmJob = null
    onlinePrewarmUri = null
    ensureOnlineResolved(index, autoPlayAfter = true, startPositionMs = pos)
    player.seekTo(index, pos)
    player.prepare()
    player.playWhenReady = true
    return true
}

/** 下一首播放：插到当前歌曲后面，不打断正在播放的这首（参考 MusicFree） */
fun MainViewModel.playNext(song: Song) {
    val existing = _queue.value.indexOfFirst { it.id == song.id }
    if (existing >= 0 && existing != _index.value) {
        // 已在队列：移到下一首位置，避免同 mediaId 两份导致计数/衔接混乱
        val q = _queue.value.toMutableList()
        val moved = q.removeAt(existing)
        val insertAt = (_index.value + 1).coerceAtMost(q.size)
        q.add(insertAt, moved)
        _queue.value = q
        if (existing < player.mediaItemCount) {
            player.moveMediaItem(existing, insertAt)
        }
        return
    }
    val at = if (player.mediaItemCount == 0) 0 else player.currentMediaItemIndex + 1
    if (com.mucar.player.data.online.OnlineTrack.isOnline(song)) {
        com.mucar.player.data.online.OnlineTrackStore.remember(song)
        _onlineSongs.value = com.mucar.player.data.online.OnlineTrackStore.load()
    }
    player.addMediaItems(at, listOf(mediaItemForSong(song)))

    val q = _queue.value.toMutableList()
    val insertAt = if (q.isEmpty()) 0 else (_index.value + 1).coerceAtMost(q.size)
    q.add(insertAt, song)
    _queue.value = q
    if (_index.value < 0) _index.value = 0
    if (com.mucar.player.data.online.OnlineTrack.isOnline(song)) {
        ensureOnlineResolved(at, autoPlayAfter = false)
    }
}

fun MainViewModel.jumpTo(index: Int) {
    val target = _queue.value.getOrNull(index)
    if (target != null &&
        !com.mucar.player.data.CellularNetwork.canPlaySong(getApplication(), target)
    ) {
        _onlineStatus.value =
            com.mucar.player.data.CellularPolicy.PLAY_BLOCKED_MESSAGE
        android.widget.Toast.makeText(
            getApplication(),
            com.mucar.player.data.CellularPolicy.PLAY_BLOCKED_MESSAGE,
            android.widget.Toast.LENGTH_LONG,
        ).show()
        return
    }
    if (index in 0 until player.mediaItemCount) {
        com.mucar.player.player.CrossfadeEngine.cancel()
        player.seekTo(index, 0L)
        val song = _queue.value.getOrNull(index)
        if (song != null && com.mucar.player.data.online.OnlineTrack.isOnline(song) &&
            !com.mucar.player.data.online.OnlineUrlCache.isResolved(song.uri)
        ) {
            player.playWhenReady = true
            ensureOnlineResolved(index, autoPlayAfter = true)
        } else {
            player.play()
        }
        preResolveOnlineAround(index)
    }
}

fun MainViewModel.togglePlay() {
    // 暂停/继续都要先撤掉正在进行的衔接：不然次级播放器会自己把下一首放下去
    com.mucar.player.player.CrossfadeEngine.cancel()
    // 耳机单击是延迟执行的，界面上刚点过就别让那一击再补一次
    com.mucar.player.player.MediaButtons.cancelPending()
    val current = _queue.value.getOrNull(_index.value)
    if (!player.isPlaying && current != null &&
        !com.mucar.player.data.CellularNetwork.canPlaySong(getApplication(), current)
    ) {
        _onlineStatus.value =
            com.mucar.player.data.CellularPolicy.PLAY_BLOCKED_MESSAGE
        android.widget.Toast.makeText(
            getApplication(),
            com.mucar.player.data.CellularPolicy.PLAY_BLOCKED_MESSAGE,
            android.widget.Toast.LENGTH_LONG,
        ).show()
        return
    }
    if (!player.isPlaying && current != null &&
        com.mucar.player.data.online.OnlineTrack.isOnline(current) &&
        !com.mucar.player.data.online.OnlineUrlCache.isResolved(current.uri)
    ) {
        player.playWhenReady = true
        ensureOnlineResolved(_index.value, autoPlayAfter = true)
    } else if (player.isPlaying) {
        player.pause()
        // 手动暂停就把进度存下来：很多人是「暂停 → 划掉 App」
        SessionState.save(player, force = true)
    } else {
        player.play()
    }
}

fun MainViewModel.next() {
    com.mucar.player.player.CrossfadeEngine.cancel()
    if (player.hasNextMediaItem()) {
        player.seekToNextMediaItem()
        return
    }
    if (player.repeatMode == Player.REPEAT_MODE_OFF || player.mediaItemCount == 0) return
    // 循环模式下从头开始时重新洗牌，避免新一轮仍按旧顺序回第一批歌；
    // 随机模式下新一轮起始曲也随机，不固定跳回队列第一首
    player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(player.mediaItemCount, Random.nextLong()))
    val start = if (player.shuffleModeEnabled) {
        com.mucar.player.data.ShuffleStart.pickIndex(player.mediaItemCount, player.currentMediaItemIndex)
    } else 0
    player.seekTo(start, 0L)
}

fun MainViewModel.previous() {
    com.mucar.player.player.CrossfadeEngine.cancel()
    if (player.currentPosition > 3000L) {
        player.seekTo(0L)
    } else if (player.hasPreviousMediaItem()) {
        player.seekToPreviousMediaItem()
    } else {
        player.seekTo(0L)
    }
}

fun MainViewModel.seekTo(positionMs: Long) {
    com.mucar.player.player.CrossfadeEngine.cancel()
    player.seekTo(positionMs.coerceAtLeast(0L))
    _position.value = positionMs.coerceAtLeast(0L)
}

fun MainViewModel.toggleShuffle() {
    val enabling = !player.shuffleModeEnabled
    if (enabling && player.mediaItemCount > 0) {
        player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(player.mediaItemCount, Random.nextLong()))
    }
    player.shuffleModeEnabled = enabling
}

fun MainViewModel.cycleRepeat() {
    player.repeatMode = com.mucar.player.data.PlayMode.next(player.repeatMode)
}

// ---------- 歌词 ----------

// ---------- 睡眠定时 ----------

fun MainViewModel.startSleepTimer(minutes: Int) {
    sleepJob?.cancel()
    clearSleepWaitPending()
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
            when (com.mucar.player.data.SleepTimerLogic.onExpire(
                waitTrackEnd = _sleepWaitTrackEnd.value,
                isPlaying = player.isPlaying,
            )) {
                com.mucar.player.data.SleepTimerLogic.ExpireAction.PAUSE_NOW -> {
                    player.pause()
                    _sleepRemainSec.value = null
                }
                com.mucar.player.data.SleepTimerLogic.ExpireAction.WAIT_TRACK_END -> {
                    // 挂待停：曲终由 pauseAtEnd 暂停、或自动切歌时 VM 暂停；
                    // 混音引擎见 PlayerHolder 标记后不再启动交叉。
                    _sleepWaitPending.value = true
                    com.mucar.player.player.PlayerHolder
                        .sleepWaitTrackEndPending = true
                    runCatching { player.setPauseAtEndOfMediaItems(true) }
                    record("睡眠定时到点，等当前曲放完再停")
                }
            }
        }
    }
}

fun MainViewModel.cancelSleepTimer() {
    sleepJob?.cancel()
    sleepJob = null
    _sleepRemainSec.value = null
    clearSleepWaitPending()
}

/** 清待停标记并恢复曲终不暂停（不改变当前播放状态）。 */
internal fun MainViewModel.clearSleepWaitPending() {
    if (_sleepWaitPending.value) {
        _sleepWaitPending.value = false
        _sleepRemainSec.value = null
    }
    com.mucar.player.player.PlayerHolder.sleepWaitTrackEndPending = false
    runCatching { player.setPauseAtEndOfMediaItems(false) }
}

/** 待停期间切歌：自动/重播/混音交接 → 暂停收尾；手动切歌 → 只取消待停。 */
internal fun MainViewModel.handleSleepWaitTransition(reason: Int) {
    val autoOrRepeat = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
        reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT ||
        com.mucar.player.player.CrossfadeEngine.isTransitioning()
    when (com.mucar.player.data.SleepTimerLogic.onTransition(
        pending = _sleepWaitPending.value,
        autoOrRepeat = autoOrRepeat,
    )) {
        com.mucar.player.data.SleepTimerLogic.TransitionAction.PAUSE_AND_CLEAR -> {
            clearSleepWaitPending()
            player.pause()
            record("当前曲放完，睡眠定时暂停")
        }
        com.mucar.player.data.SleepTimerLogic.TransitionAction.CLEAR_ONLY ->
            clearSleepWaitPending()
        com.mucar.player.data.SleepTimerLogic.TransitionAction.IGNORE -> Unit
    }
}

/** pauseAtEndOfMediaItems 曲终暂停（未切歌）时收尾待停。 */
internal fun MainViewModel.handleSleepWaitPausedAtEnd() {
    if (!_sleepWaitPending.value) return
    val duration = player.duration
    val nearEnd = duration > 0L && player.currentPosition >= duration - 1_500L
    if (nearEnd || player.playbackState == Player.STATE_ENDED) {
        clearSleepWaitPending()
        player.pause()
        record("当前曲放完，睡眠定时暂停")
    }
}

fun MainViewModel.setSleepWaitTrackEnd(enabled: Boolean) {
    Prefs.sleepWaitTrackEnd = enabled
    _sleepWaitTrackEnd.value = enabled
    if (com.mucar.player.data.SleepTimerLogic.shouldPauseWhenWaitDisabled(
            pending = _sleepWaitPending.value,
            newWaitTrackEnd = enabled,
        )
    ) {
        clearSleepWaitPending()
        player.pause()
        _sleepRemainSec.value = null
    }
}

fun MainViewModel.setCellularPlayAllowed(enabled: Boolean) {
    Prefs.cellularPlayAllowed = enabled
    _cellularPlayAllowed.value = enabled
}

fun MainViewModel.setCellularDownloadAllowed(enabled: Boolean) {
    Prefs.cellularDownloadAllowed = enabled
    _cellularDownloadAllowed.value = enabled
    // 开启后立刻让排队等待的下载开始；关闭不中断已在下载的任务
    if (enabled) {
        com.mucar.player.data.online.DownloadQueueManager.pumpNow()
    }
}

fun MainViewModel.setAllowSimultaneousPlay(enabled: Boolean) {
    Prefs.allowSimultaneousPlay = enabled
    _allowSimultaneousPlay.value = enabled
    com.mucar.player.player.PlayerHolder.applyAudioFocusPolicy()
    record("同时播放" + if (enabled) "开（不抢音频焦点）" else "关（标准音频焦点）")
}

// ---------- 音效 ----------

fun MainViewModel.selectPreset(presetId: String) = effects.selectPreset(presetId)

fun MainViewModel.setEqBand(index: Int, db: Float) = effects.setEqBand(index, db)

fun MainViewModel.setEffectCustom(
    bassBoost: Int? = null,
    surround: Int? = null,
    reverb: Int? = null,
    loudnessCompensation: Int? = null,
) = effects.setCustom(bassBoost, surround, reverb, loudnessCompensation)

fun MainViewModel.setEffectsEnabled(enabled: Boolean) = effects.setEnabled(enabled)

fun MainViewModel.setBassMaxEnabled(enabled: Boolean) = effects.setBassMaxEnabled(enabled)

fun MainViewModel.setNormalizationEnabled(enabled: Boolean) {
    effects.setNormalizationEnabled(enabled)
    currentSong.value?.let { applyNormalizationFor(it) }
        ?: run { com.mucar.player.player.PlayerHolder.gainProcessor.baseGain = 1f }
}

/**
 * 响度均衡：为当前曲请求基础增益。缓存命中立即生效；
 * 未命中先 1f 播放、后台分析完再平滑下发，绝不阻塞切歌。
 */
fun MainViewModel.applyNormalizationFor(song: Song) {
    val processor = com.mucar.player.player.PlayerHolder.gainProcessor
    if (!effects.state.value.normalizationEnabled) {
        processor.baseGain = 1f
        com.mucar.player.audio.LoudnessNormalizer.cancelAll()
        return
    }
    val songId = song.id
    com.mucar.player.audio.LoudnessNormalizer.requestGain(
        getApplication(), song.uri,
    ) { gain ->
        // 分析期间切走了就作废，避免把上一首的增益套到新歌上
        if (currentSong.value?.id == songId) processor.baseGain = gain
    }
}

fun MainViewModel.saveCustomEffect(name: String) = effects.saveCustomProfile(name)

fun MainViewModel.deleteCustomEffect(id: String) = effects.deleteCustomProfile(id)

fun MainViewModel.importEffectProfiles(json: String): Int = effects.importProfiles(json)

fun MainViewModel.exportEffectJson(): String = effects.exportCurrentJson()

// ---------- 主题 ----------

fun MainViewModel.setDynamicColor(enabled: Boolean) {
    Prefs.dynamicColor = enabled
    _dynamicColor.value = enabled
}

fun MainViewModel.setLyricsColor(index: Int) {
    Prefs.lyricsColor = index
    _lyricsColor.value = index
}

// ---------- 桌面浮动歌词 ----------

fun MainViewModel.setFloatingLyrics(enabled: Boolean) {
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

internal fun MainViewModel.errorCodeName(code: Int): String = when (code) {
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

/**
 * 外部打开音频文件（文件管理器 VIEW intent，含 m4b）：读元数据组一首歌直接播。
 * 已在曲库里的文件优先用曲库条目（封面/歌词/收藏都对得上）。
 */
fun MainViewModel.playExternal(uri: android.net.Uri, mimeType: String?) {
    val app = getApplication<Application>()
    viewModelScope.launch {
        val song = withContext(Dispatchers.IO) {
            val displayName = runCatching {
                app.contentResolver.query(
                    uri,
                    arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                    null, null, null,
                )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull() ?: uri.lastPathSegment
            if (!com.mucar.player.data.ExternalAudio.isAudio(
                    displayName.orEmpty(), mimeType,
                )
            ) {
                return@withContext null
            }
            // 曲库里已有同 uri 的直接用
            _rawSongs.value.firstOrNull { it.uri == uri.toString() }
                ?.let { return@withContext it }
            var title = com.mucar.player.data.ExternalAudio.titleOf(displayName)
            var artist = "未知艺术家"
            var album = "外部文件"
            var durationMs = 0L
            runCatching {
                val retriever = android.media.MediaMetadataRetriever()
                try {
                    retriever.setDataSource(app, uri)
                    retriever.extractMetadata(
                        android.media.MediaMetadataRetriever.METADATA_KEY_TITLE,
                    )?.takeIf { it.isNotBlank() }?.let { title = it }
                    retriever.extractMetadata(
                        android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST,
                    )?.takeIf { it.isNotBlank() }?.let { artist = it }
                    retriever.extractMetadata(
                        android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM,
                    )?.takeIf { it.isNotBlank() }?.let { album = it }
                    durationMs = retriever.extractMetadata(
                        android.media.MediaMetadataRetriever.METADATA_KEY_DURATION,
                    )?.toLongOrNull() ?: 0L
                } finally {
                    retriever.release()
                }
            }
            Song(
                id = com.mucar.player.data.ExternalAudio.externalId(uri.toString()),
                uri = uri.toString(),
                title = title,
                artist = artist,
                album = album,
                albumId = 0L,
                durationMs = durationMs,
                path = displayName.orEmpty(),
                dateAdded = System.currentTimeMillis() / 1000L,
            )
        }
        if (song == null) {
            record("外部打开：不是可识别的音频文件")
            android.widget.Toast.makeText(
                app, "不是可识别的音频文件", android.widget.Toast.LENGTH_SHORT,
            ).show()
        } else {
            record("外部打开播放: ${song.title}")
            play(listOf(song), 0)
        }
    }
}
