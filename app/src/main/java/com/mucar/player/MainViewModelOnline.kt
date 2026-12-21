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

// MainViewModel 拆分：MainViewModelOnline.kt（扩展函数，逻辑与原 MainViewModel.kt 逐行一致）

internal fun MainViewModel.ensureOnlineMeta(song: Song) {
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
internal fun MainViewModel.applyCoverToCurrentItem(song: Song, refresh: Boolean = false) {
    loadCurrentArtwork(song, refresh)
}

internal fun MainViewModel.loadCurrentArtwork(song: Song, refresh: Boolean = false) {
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
fun MainViewModel.matchOnline(queryTitle: String? = null, queryArtist: String? = null) {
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
fun MainViewModel.rematchOnline() = matchOnline()

// ---------- 播放页评论（QQ音乐单源，联网加载、不落盘） ----------

/**
 * 加载当前歌曲的评论。只在用户滑到播放页第三页时调用，不预取、不落盘。
 * 同一首歌已经加载过就不再重复发请求；查询期间切歌，回来的结果按 songId 作废。
 */
fun MainViewModel.loadComments(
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
fun MainViewModel.retryCommentsWithQuery(queryTitle: String, queryArtist: String) {
    val song = _queue.value.getOrNull(_index.value) ?: return
    // 两个都空就等于按原始元数据重来，仍然走强制刷新
    loadComments(song, 0, force = true, queryTitle = queryTitle, queryArtist = queryArtist)
}

/** 评论页下拉/点击刷新：强制重新联网拉第一页 */
fun MainViewModel.refreshComments() {
    val song = _queue.value.getOrNull(_index.value) ?: return
    loadComments(song, 0, force = true)
}

/** 评论页「加载更多」 */
fun MainViewModel.loadMoreComments() {
    val song = _queue.value.getOrNull(_index.value) ?: return
    val cur = _comments.value
    if (cur.songId != song.id || cur.loading || !cur.hasMore) return
    loadComments(song, cur.page + 1)
}

/** 关掉播放页面板时收干净状态，别让下次打开显示上一首的结果 */
fun MainViewModel.dismissOnlineMatch() {
    _onlineMatch.value = OnlineMatchUi()
}

/** 歌词整体提前/延后：deltaMs 正数=提前。按歌曲单独记住 */
