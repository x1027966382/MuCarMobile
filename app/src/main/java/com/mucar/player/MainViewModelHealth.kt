package com.mucar.player

import android.app.Application
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.mucar.player.data.BatchFillUi
import com.mucar.player.data.EmbeddedLyrics
import com.mucar.player.data.LibraryHealth
import com.mucar.player.data.LibraryHealthUi
import com.mucar.player.data.Prefs
import com.mucar.player.data.Song
import com.mucar.player.data.SongTagOverrides
import com.mucar.player.data.online.OnlineStore
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// MainViewModel 拆分：曲库健康扫描 + 批量补全（设置 · 媒体库）

/**
 * 扫描曲库健康：逐首探测封面/歌词/详情有无，后台 IO 执行、进度可见、可取消。
 * 判定口径（与播放时实际取用一致）：
 * - 封面：在线缓存封面文件 / 用户手选封面 / 音频内嵌图，任一存在；
 * - 歌词：同目录 .lrc / 在线缓存歌词 / 内嵌歌词，任一存在
 *   （无「所有文件访问」权限时同目录 .lrc 可能探不到，会多报缺失，UI 已注明）；
 * - 详情：年份或流派（本地标签或在线详情）任一存在。
 */
fun MainViewModel.scanLibraryHealth() {
    if (healthScanJob?.isActive == true) return
    val songs = _rawSongs.value
    if (songs.isEmpty()) {
        _libraryHealth.value = LibraryHealthUi(note = "曲库为空，先扫描音乐或授权读取")
        return
    }
    _libraryHealth.value = LibraryHealthUi(scanning = true, scanned = 0, total = songs.size)
    healthScanJob = viewModelScope.launch {
        val app = getApplication<Application>()
        val items = ArrayList<LibraryHealth.SongHealth>(songs.size)
        try {
            withContext(Dispatchers.IO) {
                songs.forEachIndexed { index, song ->
                    if (!isActive) throw CancellationException()
                    items += probeSongHealth(app, song)
                    if (index % 10 == 9 || index == songs.lastIndex) {
                        _libraryHealth.value = LibraryHealthUi(
                            scanning = true, scanned = index + 1, total = songs.size,
                        )
                    }
                }
            }
            val report = LibraryHealth.count(items)
            _libraryHealth.value = LibraryHealthUi(
                scanning = false,
                scanned = songs.size,
                total = songs.size,
                report = report,
                note = "扫描完成：${report.healthy}/${report.total} 首齐全",
            )
        } catch (_: CancellationException) {
            _libraryHealth.value = _libraryHealth.value.copy(
                scanning = false,
                note = "扫描已取消（已扫 ${items.size}/${songs.size} 首）",
            )
        }
    }
}

fun MainViewModel.cancelLibraryHealthScan() {
    healthScanJob?.cancel()
}

private suspend fun probeSongHealth(app: Application, song: Song): LibraryHealth.SongHealth {
    val online = runCatching { OnlineStore.cached(app, song.id) }.getOrNull()
    var hasCover = OnlineStore.coverFile(app, song.id)
        .let { it.isFile && it.length() > 1024L } ||
        SongTagOverrides.coverFileOrNull(app, song) != null
    var hasDetail = !online?.year.isNullOrBlank() || !online?.genre.isNullOrBlank()
    if (!hasCover || !hasDetail) {
        // 一次 retriever 同时探内嵌图与年份/流派，避免反复打开文件
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(app, Uri.parse(song.uri))
            if (!hasCover) hasCover = retriever.embeddedPicture != null
            if (!hasDetail) {
                hasDetail = !retriever
                    .extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)
                    .isNullOrBlank() ||
                    !retriever
                        .extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)
                        .isNullOrBlank()
            }
        } catch (_: Throwable) {
            // 文件读不到就按缺失计，批量补全也补不了本地标签，如实呈现
        } finally {
            runCatching { retriever.release() }
        }
    }
    val hasLyrics = (online?.hasLyrics == true) ||
        siblingLrcExists(song) ||
        runCatching { EmbeddedLyrics.load(app, song) }.getOrNull() != null
    return LibraryHealth.SongHealth(song.id, hasCover, hasLyrics, hasDetail)
}

private fun siblingLrcExists(song: Song): Boolean {
    if (song.path.isBlank()) return false
    val base = song.path.substringBeforeLast('.')
    return listOf("$base.lrc", "$base.LRC").any {
        runCatching { File(it).isFile }.getOrDefault(false)
    }
}

/**
 * 批量补全：对健康扫描判定的缺失歌曲，逐首复用在线补全管线
 * （OnlineStore.lookup 按缺口查 + ensureCover 下载封面，与单曲「重新匹配」同源）。
 * 限速：每首间隔 [BATCH_FILL_INTERVAL_MS]，不并发轰四平台；进度可见、可取消；
 * 取消后已补的保留。完成后自动重扫一次更新计数。
 */
fun MainViewModel.batchFillMissing() {
    if (batchFillJob?.isActive == true) return
    val report = _libraryHealth.value.report
    if (report == null) {
        _batchFill.value = BatchFillUi(note = "先点「扫描曲库健康」，再批量补全")
        return
    }
    if (!Prefs.onlineEnabled) {
        _batchFill.value = BatchFillUi(note = "在线补全已关闭，请先到「在线补全」开启")
        return
    }
    val byId = _rawSongs.value.associateBy { it.id }
    val targets = report.missingAnyIds.mapNotNull { byId[it] }
    if (targets.isEmpty()) {
        _batchFill.value = BatchFillUi(note = "没有缺失项，曲库已齐全")
        return
    }
    val missingCover = report.missingCoverIds.toSet()
    val missingLyrics = report.missingLyricsIds.toSet()
    val missingDetail = report.missingDetailIds.toSet()
    _batchFill.value = BatchFillUi(running = true, total = targets.size)
    batchFillJob = viewModelScope.launch {
        val app = getApplication<Application>()
        var done = 0
        var filled = 0
        var failed = 0
        try {
            for (song in targets) {
                if (!isActive) throw CancellationException()
                _batchFill.value = BatchFillUi(
                    running = true, done = done, total = targets.size,
                    filled = filled, failed = failed, currentTitle = song.title,
                )
                val ok = runCatching {
                    val r = OnlineStore.lookup(
                        context = app,
                        song = song,
                        wantLyrics = song.id in missingLyrics,
                        wantCover = song.id in missingCover,
                        wantMeta = song.id in missingDetail,
                        // 用户显式批量补全：忽略 6h 负缓存，否则刚查过没查到的永远补不上；
                        // 限速间隔负责不把平台打爆。
                        force = true,
                    )
                    var got = false
                    if (song.id in missingLyrics && r.hasLyrics) got = true
                    if (song.id in missingDetail && (r.year != null || r.genre != null)) got = true
                    if (song.id in missingCover && r.coverUrl != null) {
                        val file = OnlineStore.ensureCover(app, song.id, r.coverUrl)
                        if (file != null && file.isFile && file.length() > 1024L) got = true
                    }
                    got
                }.getOrElse { t ->
                    if (t is CancellationException) throw t
                    false
                }
                done++
                if (ok) filled++ else failed++
                _batchFill.value = BatchFillUi(
                    running = true, done = done, total = targets.size,
                    filled = filled, failed = failed, currentTitle = song.title,
                )
                if (done < targets.size) delay(BATCH_FILL_INTERVAL_MS)
            }
            _batchFill.value = BatchFillUi(
                running = false, done = done, total = targets.size,
                filled = filled, failed = failed,
                note = "批量补全完成：补上 $filled 首，仍缺 $failed 首（平台无结果或网络问题），正在重扫计数",
            )
            scanLibraryHealth()
        } catch (_: CancellationException) {
            _batchFill.value = BatchFillUi(
                running = false, done = done, total = targets.size,
                filled = filled, failed = failed,
                note = "已取消：已处理 $done/${targets.size} 首，补上 $filled 首",
            )
            if (done > 0) scanLibraryHealth()
        }
    }
}

fun MainViewModel.cancelBatchFill() {
    batchFillJob?.cancel()
}

/** 批量补全限速间隔：逐首串行 + 1.2s 间隔，对四平台保持克制。 */
private const val BATCH_FILL_INTERVAL_MS = 1_200L
