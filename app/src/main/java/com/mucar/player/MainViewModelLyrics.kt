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
        // 1.4.4 下一首预热：当前补全结束后，后台把队列下一首的歌词/封面/详情
        // 提前补进缓存，切过去零等待。只查缓存未命中时才联网（lookup 内部判断），
        // 失败静默；随机模式下下一首不确定，预热队列顺序的下一首仍大概率命中。
        if (wantsOnline) {
            val next = _queue.value.getOrNull(_index.value + 1)
            if (next != null && next.id != song.id) {
                viewModelScope.launch {
                    runCatching {
                        com.mucar.player.data.online.OnlineStore.lookup(
                            context = app, song = next,
                            wantLyrics = autoLyrics, wantCover = autoCover, wantMeta = true,
                        )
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
 * 给当前歌词补译文。本地双语 LRC 自带译文、纯中文歌词、开关关闭时都不联网。
 * 对齐率不足时 TranslationStore 会整份丢弃，所以不会出现「译文贴错句」。
 */

fun MainViewModel.confirmModelDownload() {
    val language = pendingLanguage ?: return
    val song = _queue.value.getOrNull(_index.value) ?: return
    val base = _lyrics.value ?: return
    pendingLanguage = null
    Prefs.approveModel(language)
    attachTranslation(song, base)
}

fun MainViewModel.declineModelDownload() {
    pendingLanguage = null
    _translationStatus.value = "已取消模型下载；可在下次切歌或重新匹配时再试"
}

fun MainViewModel.retryTranslation() {
    val song = _queue.value.getOrNull(_index.value) ?: return
    val base = _lyrics.value ?: return
    attachTranslation(song, base, force = true)
}

// ---------- 本地账号（借鉴多用户，纯端侧） ----------


internal fun MainViewModel.attachTranslation(song: Song, base: Lyrics, force: Boolean = false) {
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
