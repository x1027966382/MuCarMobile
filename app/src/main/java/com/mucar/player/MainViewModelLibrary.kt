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

// MainViewModel 拆分：MainViewModelLibrary.kt（扩展函数，逻辑与原 MainViewModel.kt 逐行一致）

fun MainViewModel.refreshSongMetadata() {
    loadSongs(force = true)
    _queue.value.getOrNull(_index.value)?.let { song ->
        artworkKey = null
        loadCurrentArtwork(song, refresh = true)
    }
}

fun MainViewModel.loadSongs(force: Boolean = false) {
    if (_loading.value && !force) return
    viewModelScope.launch {
        _loading.value = true
        val app = getApplication<Application>()
        _rawSongs.value = runCatching {
            repository.loadSongs().map { com.mucar.player.data.SongTagOverrides.apply(app, it) }
        }.getOrDefault(emptyList())
        _loading.value = false
        // 播放器还在放（VM 重建接管时队列是元数据占位）：曲库到位后升级成真歌曲
        syncPlaybackStateFromPlayer()
        // 曲库到位了才能把「上次播到哪儿」换成真正的歌曲
        restoreLastSessionIfPossible()
        refreshContinueSession()
        // Navidrome 网络曲库不再在启动/连接时全量并入，避免首屏被公网分页拖慢；
        // 只有从浏览器点击播放时才拉取全库队列。
    }
}


fun MainViewModel.refreshLibrary() = loadSongs(force = true)

// ---------- 播放历史 ----------

fun MainViewModel.removePlayHistory(songId: Long) {
    _playHistory.value = PlaylistStore.removeHistory(songId)
    _recentIds.value = PlaylistStore.removeRecent(songId)
}

fun MainViewModel.clearPlayHistory() {
    _playHistory.value = PlaylistStore.clearHistory()
    _recentIds.value = PlaylistStore.clearRecent()
}

// ---------- 搜索历史 ----------

fun MainViewModel.recordSearch(term: String) {
    _searchHistory.value = Prefs.recordSearchHistory(term)
}

fun MainViewModel.removeSearchHistory(term: String) {
    _searchHistory.value = Prefs.removeSearchHistory(term)
}

fun MainViewModel.clearSearchHistory() {
    _searchHistory.value = Prefs.clearSearchHistory()
}

fun MainViewModel.setSortMode(mode: Int) {
    Prefs.sortMode = mode
    _sortMode.value = mode
}

fun MainViewModel.setPlaylistSortMode(mode: Int) {
    val v = com.mucar.player.data.PlaylistSort.normalize(mode)
    Prefs.playlistSortMode = v
    _playlistSortMode.value = v
}

internal fun MainViewModel.sortList(list: List<Song>, mode: Int): List<Song> = when (mode) {
    Prefs.SORT_ARTIST -> list.sortedWith(
        compareBy({ it.artist.lowercase() }, { it.title.lowercase() })
    )
    Prefs.SORT_DURATION -> list.sortedBy { it.durationMs }
    Prefs.SORT_RECENT -> list.sortedByDescending { it.dateAdded }
    else -> list.sortedBy { it.title.lowercase() }
}

// ---------- 收藏 ----------

fun MainViewModel.toggleFavorite(song: Song) {
    if (com.mucar.player.data.online.OnlineTrack.isOnline(song)) {
        com.mucar.player.data.online.OnlineTrackStore.remember(song)
        _onlineSongs.value = com.mucar.player.data.online.OnlineTrackStore.load()
    }
    _favorites.value = Prefs.toggleFavorite(song.id)
}

fun MainViewModel.setFavOnly(enabled: Boolean) {
    _favOnly.value = enabled
}

// ---------- 播放 ----------


fun MainViewModel.accounts(): List<com.mucar.player.data.AccountStore.Account> =
    com.mucar.player.data.AccountStore.accounts()

fun MainViewModel.switchAccount(id: String, pin: String?): Boolean {
    // 待落盘听歌段属于旧档案，切档前先落盘防串档
    com.mucar.player.player.PlayStatsTracker.flush()
    if (!com.mucar.player.data.AccountStore.switchTo(id, pin)) return false
    _activeAccountId.value = com.mucar.player.data.AccountStore.activeId
    // 切换后重载收藏 / 歌单 / 历史，实现数据隔离
    _favorites.value = com.mucar.player.data.Prefs.favoriteIds()
    _playCounts.value = com.mucar.player.data.PlaylistStore.loadCounts()
    _recentIds.value = com.mucar.player.data.PlaylistStore.loadRecent()
    _searchHistory.value = com.mucar.player.data.Prefs.searchHistory()
    _playHistory.value = com.mucar.player.data.PlaylistStore.loadHistory()
    // 周报按档案隔离：切档后立刻换成新档的听歌日志
    _weeklyReport.value = com.mucar.player.data.ListeningStore.report()
    viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        _playlists.value = com.mucar.player.data.PlaylistStore.loadPlaylists()
    }
    loadSongs(force = true)
    return true
}

fun MainViewModel.createAccount(name: String, pin: String?) =
    com.mucar.player.data.AccountStore.create(name, pin)

fun MainViewModel.deleteAccount(id: String): Boolean =
    com.mucar.player.data.AccountStore.delete(id)

// ---------- 听歌识曲 ----------

/** 构建库指纹（后台，逐首进度写回状态） */
fun MainViewModel.buildRecogLibrary() {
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
fun MainViewModel.identifySong(): String {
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

internal fun MainViewModel.songTitle(songId: Long): String =
    _rawSongs.value.firstOrNull { it.id == songId }?.title ?: "ID $songId"


// ---------- 歌单 ----------


fun MainViewModel.importPlaylist(uri: Uri, displayName: String) {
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
            while (current.any { it.name == name } || name == "最近播放" || name == "播放历史" || name == "最常播放") {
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

fun MainViewModel.createPlaylist(name: String) {
    if (name.isBlank()) return
    viewModelScope.launch {
        val cur = _playlists.value.toMutableList()
        if (name.trim() in setOf("最近播放", "播放历史", "最常播放")) return@launch
        if (cur.any { it.name == name.trim() }) return@launch
        cur += Playlist(name.trim(), emptyList())
        PlaylistStore.savePlaylists(cur)
        _playlists.value = cur
    }
}

fun MainViewModel.deletePlaylist(name: String) {
    viewModelScope.launch {
        val cur = _playlists.value.filterNot { it.name == name }
        PlaylistStore.savePlaylists(cur)
        _playlists.value = cur
    }
}

fun MainViewModel.addToPlaylist(playlistName: String, song: Song) {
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

/** 发现页详情/导入歌单保存为本地歌单：在线曲目先登记目录再合并 id。 */
fun MainViewModel.addOnlineResultsToPlaylist(
    name: String,
    results: List<com.mucar.player.data.online.OnlineSearch.Result>,
) {
    if (name.isBlank() || results.isEmpty()) return
    val songs = results.map {
        com.mucar.player.data.online.OnlineTrackRef.fromResult(it).toSong()
    }
    com.mucar.player.data.online.OnlineTrackStore.rememberAll(songs)
    _onlineSongs.value = com.mucar.player.data.online.OnlineTrackStore.load()
    viewModelScope.launch {
        val cur = _playlists.value.toMutableList()
        val idx = cur.indexOfFirst { it.name == name.trim() }
        val ids = songs.map { it.id }
        if (idx < 0) {
            cur += Playlist(name.trim(), ids.distinct())
        } else {
            val p = cur[idx]
            cur[idx] = p.copy(songIds = (p.songIds + ids).distinct())
        }
        PlaylistStore.savePlaylists(cur)
        _playlists.value = cur
    }
}

fun MainViewModel.removeFromPlaylist(playlistName: String, songId: Long) {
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

/** 全部随机播放：起始曲真随机（旧实现先 play(0) 再开随机，首曲永远是队列第一首）。 */
fun MainViewModel.playAllShuffled(songs: List<Song>) {
    val clean = songs.distinctBy { it.id }
    if (clean.isEmpty()) return
    val avoid = clean.indexOfFirst { it.id == lastShuffleStartId }
    val start = com.mucar.player.data.ShuffleStart.pickIndex(clean.size, avoid)
    lastShuffleStartId = clean[start].id
    player.shuffleModeEnabled = false
    play(clean, start)
    player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(clean.size, Random.nextLong()))
    player.shuffleModeEnabled = true
}

/**
 * 通知栏 / 锁屏封面：MediaStore 的专辑封面 URI。
 * 拿不到时只影响图片，不影响文字与按钮。
 */
