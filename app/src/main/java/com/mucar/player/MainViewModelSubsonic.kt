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
import kotlinx.coroutines.async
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

// MainViewModel 拆分：MainViewModelSubsonic.kt（扩展函数，逻辑与原 MainViewModel.kt 逐行一致）

// ---------- Navidrome / Subsonic 服务器管理 ----------

fun MainViewModel.subsonicServerList(): List<com.mucar.player.data.subsonic.SubsonicServer> =
    com.mucar.player.data.subsonic.SubsonicStore.load()

/** 手动每页条数（0=自动自适应）。改完由 AppRoot 触发当前页重载。 */

fun MainViewModel.setSubsonicPageSize(size: Int) {
    val v = size.coerceIn(0, 200)
    com.mucar.player.data.Prefs.subsonicPageSize = v
    _subsonicPageSize.value = v
}

/** 添加服务器：先 ping 测连接，成功才入库。回调回主线程（空串=成功） */
fun MainViewModel.addSubsonicServer(name: String, baseUrl: String, user: String, pass: String, onDone: (String) -> Unit) {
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
fun MainViewModel.testSubsonicServer(serverId: Long, onDone: (Boolean, String) -> Unit) {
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

fun MainViewModel.removeSubsonicServer(id: Long) {
    com.mucar.player.data.subsonic.SubsonicStore.remove(id)
    _subsonicServers.value = com.mucar.player.data.subsonic.SubsonicStore.load()
}

fun MainViewModel.toggleSubsonicServer(id: Long, enabled: Boolean) {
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
fun MainViewModel.browseSubsonic(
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
fun MainViewModel.playSubsonicDir(serverId: Long, path: String, startIndex: Int) {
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
fun MainViewModel.playSubsonicSong(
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

/** 浏览器内搜索：search3 真查询（歌曲+专辑+艺术家），回调回主线程。 */
fun MainViewModel.searchSubsonic(
    serverId: Long,
    query: String,
    onDone: (entries: List<com.mucar.player.data.subsonic.SubsonicEntry>, error: String) -> Unit,
) {
    viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        val srv = com.mucar.player.data.subsonic.SubsonicStore.byId(serverId)
        val result = if (srv == null) {
            emptyList<com.mucar.player.data.subsonic.SubsonicEntry>() to "服务器配置不存在"
        } else runCatching {
            com.mucar.player.data.subsonic.SubsonicClient.searchEntries(srv, query) to ""
        }.getOrElse { emptyList<com.mucar.player.data.subsonic.SubsonicEntry>() to "搜索失败，请重试" }
        withContext(kotlinx.coroutines.Dispatchers.Main) { onDone(result.first, result.second) }
    }
}

/** 全局搜索并入 Navidrome：所有启用服务器并行 search3，只取歌曲。 */
fun MainViewModel.searchNavidromeAll(query: String, onDone: (List<Song>) -> Unit) {
    viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        val servers = com.mucar.player.data.subsonic.SubsonicStore.enabledServers()
        val songs = if (servers.isEmpty() || query.isBlank()) emptyList() else {
            servers.map { srv ->
                async {
                    com.mucar.player.data.subsonic.SubsonicClient.searchSongs(srv, query)
                }
            }.flatMap { it.await() }.distinctBy { it.id }
        }
        withContext(kotlinx.coroutines.Dispatchers.Main) { onDone(songs) }
    }
}

// ---------- Navidrome scrobble 回写 ----------

/** 切歌：上一首若已过半先补报，再为新曲目报 nowPlaying（submission=false）。 */
internal fun MainViewModel.onScrobbleTransition(song: Song?) {
    val prev = scrobbleTarget
    if (prev != null && !scrobbleSubmitted &&
        com.mucar.player.data.subsonic.ScrobbleLogic.shouldSubmit(
            scrobbleLastPosMs, scrobbleLastDurMs, ended = false,
        )
    ) submitScrobble(prev)
    scrobbleTarget = song?.let {
        com.mucar.player.data.subsonic.ScrobbleLogic.parsePath(it.path)
    }?.let { (serverId, songId) -> Triple(serverId, songId, System.currentTimeMillis()) }
    scrobbleSubmitted = false
    scrobbleLastPosMs = 0L
    scrobbleLastDurMs = song?.durationMs ?: 0L
    scrobbleTarget?.let { target ->
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.mucar.player.data.subsonic.SubsonicStore.byId(target.first)?.let { srv ->
                com.mucar.player.data.subsonic.SubsonicClient.scrobble(
                    srv, target.second, submission = false, timeMs = target.third,
                )
            }
        }
    }
}

/** 播放中 tick：过半即上报一次；单曲循环回到开头则重置，下一遍再计。 */
internal fun MainViewModel.onScrobbleTick(positionMs: Long, durationMs: Long) {
    val target = scrobbleTarget ?: return
    if (durationMs > 0L) scrobbleLastDurMs = durationMs
    if (scrobbleSubmitted && scrobbleLastDurMs > 0L &&
        scrobbleLastPosMs >= scrobbleLastDurMs - 5_000L && positionMs < 3_000L
    ) {
        // 单曲循环重播：新的一遍，开始时刻刷新
        scrobbleTarget = Triple(target.first, target.second, System.currentTimeMillis())
        scrobbleSubmitted = false
    }
    scrobbleLastPosMs = positionMs
    if (!scrobbleSubmitted &&
        com.mucar.player.data.subsonic.ScrobbleLogic.shouldSubmit(
            positionMs, scrobbleLastDurMs, ended = false,
        )
    ) {
        scrobbleSubmitted = true
        submitScrobble(scrobbleTarget ?: return)
    }
}

/** 队列播完：最后一首过半/接近结尾补报。 */
internal fun MainViewModel.onScrobbleEnded() {
    val target = scrobbleTarget ?: return
    if (scrobbleSubmitted) return
    val pos = maxOf(scrobbleLastPosMs, player.currentPosition)
    val dur = maxOf(scrobbleLastDurMs, player.duration)
    if (com.mucar.player.data.subsonic.ScrobbleLogic.shouldSubmit(pos, dur, ended = true)) {
        scrobbleSubmitted = true
        submitScrobble(target)
    }
}

private fun MainViewModel.submitScrobble(target: Triple<Long, String, Long>) {
    viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        com.mucar.player.data.subsonic.SubsonicStore.byId(target.first)?.let { srv ->
            com.mucar.player.data.subsonic.SubsonicClient.scrobble(
                srv, target.second, submission = true, timeMs = target.third,
            )
        }
    }
}
