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

// MainViewModel 拆分：MainViewModelLyrics.kt（扩展函数，逻辑与原 MainViewModel.kt 逐行一致）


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
fun MainViewModel.loadLyrics(song: Song?) {
    if (song == null) {
        // 停播/清空队列：旧补全与预热一并取消，不让请求在后台继续堆积
        scrapeJob?.cancel(); scrapeJob = null
        prewarmJob?.cancel(); prewarmJob = null
        lyricsForId = -1L
        com.mucar.player.player.LyricHolder.clear()
        _lyrics.value = null
        _lyricOffset.value = 0L
        _onlineDetail.value = null
        onlineDetailSongId = -1L
        _scrapeStatus.value = ""
        com.mucar.player.player.SystemLyrics.clear(getApplication())
        return
    }
    onlineDetailSongId = song.id
    com.mucar.player.player.LyricHolder.songId = song.id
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
    _lyrics.value = null
    // 切歌先把上一首的歌词从通知栏 / 锁屏上撤掉，避免新歌配旧词
    com.mucar.player.player.SystemLyrics.clear(getApplication())

    // 切歌取消上一首的补全与预热：快速连切时只有最后一首真正联网。
    // 注意下方不能用 runCatching 包 suspend 调用——它会吞 CancellationException，
    // 被取消的任务还会继续跑 JS 兜底/预热，取消等于没取消。
    scrapeJob?.cancel()
    prewarmJob?.cancel(); prewarmJob = null
    scrapeJob = viewModelScope.launch {
        val app = getApplication<Application>()
        val started = android.os.SystemClock.elapsedRealtime()

        // 0) 手动关联歌词优先级最高（用户选的，纠正自动匹配）
        val manual = runCatching {
            com.mucar.player.data.ManualLyricsStore.load(app, song.id)
        }.getOrNull()
        if (manual != null && lyricsForId == song.id) _lyrics.value = manual
        // 1) 本地歌词（内嵌 > 同名 .lrc），完全不联网 —— 读到就立刻上屏
        val local = try {
            LyricsProvider.loadLocal(app, song)
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            null
        }
        if (lyricsForId == song.id) {
            com.mucar.player.data.AppLog.i(
                "歌词",
                "本地=${if (local != null) "${local.lines.size}行/${local.source}" else "无"} 歌曲=${song.title}" +
                    "(${android.os.SystemClock.elapsedRealtime() - started}ms)",
            )
            if (manual == null && local != null) _lyrics.value = local
        }

        // 2) 按缺口决定要不要联网（FillNeeds）：本地歌词/封面已满足、
        // 详情已缓存、或负缓存期内的项，一律不发四源搜索。
        val autoLyrics = Prefs.onlineEnabled && Prefs.onlineAutoLyrics
        val autoCover = Prefs.onlineAutoCover
        val wantsOnline = Prefs.onlineEnabled && (autoLyrics || autoCover)
        val cachedDetail = _onlineDetail.value
        val hasLocalCover = withContext(Dispatchers.IO) {
            com.mucar.player.data.online.OnlineStore.hasCachedCoverFile(app, song.id) ||
                com.mucar.player.data.SongTagOverrides.coverFileOrNull(app, song) != null ||
                song.coverUrl != null ||
                cachedDetail?.coverUrl != null
        }
        val needs = if (wantsOnline) {
            com.mucar.player.data.online.FillNeeds.decide(
                autoLyrics = autoLyrics,
                autoCover = autoCover,
                wantMeta = true,
                // 本地歌词质量足够（带时间轴/逐字且行数完整）才算满足；
                // 纯文本残句仍联网找带时间轴版升级
                hasLocalLyrics = manual != null || (local != null &&
                    com.mucar.player.data.online.FillNeeds.localLyricsGoodEnough(
                        local.lines.size, local.synced, local.wordLevel,
                    )),
                hasLocalCover = hasLocalCover,
                cached = cachedDetail?.let {
                    com.mucar.player.data.online.FillNeeds.Cached(
                        hasLyrics = it.hasLyrics,
                        hasCoverUrl = it.coverUrl != null,
                        hasStaleCoverUrl = it.hasStaleCoverUrl,
                        metaChecked = it.metaChecked || it.checkedAt > 0L,
                        invalidYear = it.invalidYear,
                        lyricsCheckedAt = it.lyricsCheckedAt,
                        metaCheckedAt = it.metaCheckedAt,
                    )
                },
                now = System.currentTimeMillis(),
            )
        } else com.mucar.player.data.online.FillNeeds.Needs()
        val r = when {
            !wantsOnline -> null
            !needs.any -> cachedDetail // 已满足：不联网，直接用缓存详情
            else -> {
                _scrapeStatus.value = "正在补全歌词 / 封面 / 详情..."
                try {
                    com.mucar.player.data.online.OnlineStore.lookup(
                        context = app,
                        song = song,
                        wantLyrics = needs.lyrics,
                        wantCover = needs.cover,
                        wantMeta = needs.meta,
                    )
                } catch (t: Throwable) {
                    if (t is kotlinx.coroutines.CancellationException) throw t
                    null
                }
            }
        }
        if (wantsOnline && !needs.any) {
            com.mucar.player.data.AppLog.d(
                "在线补全",
                "本地/缓存已满足，跳过联网 歌曲=${song.title}",
            )
        }

        // 2.5) MusicFree 插件兜底：只有仍有真实缺口时才调插件，
        // 已满足时不再对每个插件发 lyric/pic 请求。
        val jsNeedLyrics = needs.lyrics && r?.lyricsLrc.isNullOrBlank()
        val jsNeedCover = needs.cover && r?.coverUrl.isNullOrBlank()
        val jsFilled = if ((jsNeedLyrics || jsNeedCover) &&
            com.mucar.player.data.online.PluginFiller.isAvailable()
        ) {
            try {
                com.mucar.player.data.online.PluginFiller.fill(
                    context = app,
                    song = song,
                    needLyrics = jsNeedLyrics,
                    needCover = jsNeedCover,
                )
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                com.mucar.player.data.online.PluginFiller.Filled()
            }
        } else com.mucar.player.data.online.PluginFiller.Filled()
        val finalLrc = r?.lyricsLrc?.takeIf { it.isNotBlank() } ?: jsFilled.lyricsLrc
        val finalCover = r?.coverUrl?.takeIf { it.isNotBlank() } ?: jsFilled.coverUrl

        // 3) 本地质量足够用本地；本地纯文本/残句且在线拿到带时间轴/逐字版则升级
        val onlineLyrics = if (autoLyrics) {
            finalLrc?.let { lrc ->
                val (lines, synced) =
                    com.mucar.player.data.online.OnlineStore.toLyricLines(lrc)
                if (lines.isEmpty()) null
                else Lyrics(
                    lines = lines, synced = synced,
                    wordLevel = lines.any { it.words.isNotEmpty() },
                    source = "网络 · 在线插件",
                )
            }
        } else null
        fun quality(l: Lyrics?): Int = when {
            l == null -> 0
            l.wordLevel -> 3
            l.synced -> 2
            else -> 1
        }
        val result = manual
            ?: if (quality(onlineLyrics) > quality(local)) onlineLyrics else local
        if (lyricsForId == song.id && _queue.value.getOrNull(_index.value)?.id == song.id) {
            if (result !== local) _lyrics.value = result
        }

        // 4) 详情 + 封面落定（切歌后旧结果不写回新歌）
        if (r != null && lyricsForId == song.id &&
            _queue.value.getOrNull(_index.value)?.id == song.id &&
            onlineDetailSongId == song.id
        ) {
            _onlineDetail.value = r
            if (r.fromNetwork && r.note.isNotBlank()) record("在线补全: ${r.note}")
            if (jsFilled.note.isNotBlank()) record("MusicFree 插件补全: ${jsFilled.note}")
            if (autoCover && finalCover != null) {
                // 封面文件已在本地时 ensureCover 直接返回，不发请求
                com.mucar.player.data.online.OnlineStore.ensureCover(app, song.id, finalCover)
                applyCoverToCurrentItem(song)
            }
        }

        _scrapeStatus.value = when {
            !Prefs.onlineEnabled -> "已关闭"
            r == null -> "无需补全"
            !needs.any -> "已满足，本次未联网"
            !r.fromNetwork -> "已缓存，本次未联网"
            r.hasAny -> "补全完成 · " + when (r.storefront) {
                "163" -> "网易云"
                "QQ" -> "QQ音乐"
                null -> "国内源"
                else -> r.storefront ?: "国内源"
            }
            else -> "本次没有查到新内容"
        }
        // 5) 下一首预热：纳入 prewarmJob 管理，切歌即取消；
        // 先等 1.5s 确认用户没在快速连切，再按缺口查（缓存已满足直接跳过）。
        if (wantsOnline) {
            val next = _queue.value.getOrNull(_index.value + 1)
            if (next != null && next.id != song.id) {
                prewarmJob = viewModelScope.launch {
                    delay(1_500L)
                    if (lyricsForId != song.id) return@launch
                    val nextCached = runCatching {
                        com.mucar.player.data.online.OnlineStore.cached(app, next.id)
                    }.getOrNull()
                    // 预热前先读下一首本地歌词：内嵌质量足够就不联网，
                    // 否则每首带内嵌歌词的歌都会被预热白搜一轮四源。
                    val nextLocal = try {
                        LyricsProvider.loadLocal(app, next)
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                        null
                    }
                    val nextNeeds = com.mucar.player.data.online.FillNeeds.decide(
                        autoLyrics = autoLyrics,
                        autoCover = autoCover,
                        wantMeta = true,
                        hasLocalLyrics = nextLocal != null &&
                            com.mucar.player.data.online.FillNeeds.localLyricsGoodEnough(
                                nextLocal.lines.size, nextLocal.synced, nextLocal.wordLevel,
                            ),
                        hasLocalCover = com.mucar.player.data.online.OnlineStore
                            .hasCachedCoverFile(app, next.id) || nextCached?.coverUrl != null ||
                            next.coverUrl != null,
                        cached = nextCached?.let {
                            com.mucar.player.data.online.FillNeeds.Cached(
                                hasLyrics = it.hasLyrics,
                                hasCoverUrl = it.coverUrl != null,
                                hasStaleCoverUrl = it.hasStaleCoverUrl,
                                metaChecked = it.metaChecked || it.checkedAt > 0L,
                                invalidYear = it.invalidYear,
                                lyricsCheckedAt = it.lyricsCheckedAt,
                                metaCheckedAt = it.metaCheckedAt,
                            )
                        },
                        now = System.currentTimeMillis(),
                    )
                    if (!nextNeeds.any) return@launch
                    try {
                        com.mucar.player.data.online.OnlineStore.lookup(
                            context = app, song = next,
                            wantLyrics = nextNeeds.lyrics,
                            wantCover = nextNeeds.cover,
                            wantMeta = nextNeeds.meta,
                        )
                    } catch (t: Throwable) {
                        if (t is kotlinx.coroutines.CancellationException) throw t
                        // 预热失败静默，切过去时主链路会再查
                    }
                }
            }
        }
        val cost = android.os.SystemClock.elapsedRealtime() - started
        record(
            if (result == null) "歌词: 未找到(补全流程总耗时 ${cost}ms)"
            else "歌词: ${result.lines.size} 行 / ${result.source}(补全流程总耗时 ${cost}ms；本地歌词已提前显示)"
        )
    }
}

/**
 * 设置页刚打开「自动补封面」时单独补一次。
 * 主链路已经在 [loadLyrics] 里一次查全，这里只服务于开关切换的即时反馈。
 */

fun MainViewModel.nudgeLyricOffset(deltaMs: Long) {
    val id = _queue.value.getOrNull(_index.value)?.id ?: return
    val next = (_lyricOffset.value + deltaMs).coerceIn(-10_000L, 10_000L)
    Prefs.setLyricOffset(id, next)
    _lyricOffset.value = next
}

fun MainViewModel.resetLyricOffset() {
    val id = _queue.value.getOrNull(_index.value)?.id ?: return
    Prefs.clearLyricOffset(id)
    _lyricOffset.value = 0L
}

/** 歌词文件/权限诊断：设置页「歌词」区块用 */
fun MainViewModel.lyricsStatus(): String = buildString {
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

/** 手动关联/编辑歌词保存后重新加载当前歌词（绕过同曲缓存标记）。 */
fun MainViewModel.reloadLyricsForCurrent() {
    val song = _queue.value.getOrNull(_index.value) ?: return
    lyricsForId = -1L
    loadLyrics(song)
}
