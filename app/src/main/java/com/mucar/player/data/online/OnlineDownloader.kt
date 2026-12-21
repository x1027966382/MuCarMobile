package com.mucar.player.data.online

import android.content.Context
import com.mucar.player.data.AppLog
import com.mucar.player.data.Song
import java.io.File
import java.io.FileOutputStream

/**
 * 在线歌曲下载到本地曲库（1.4.6 重做）。
 *
 * 旧版下到 cacheDir 且清单无人消费，等于下完就消失。现在：
 * 1. 竞速解析直链（与在线播放同一链路）流式下载到 filesDir/downloads（持久，不被清缓存）；
 * 2. 清单 downloads_manifest.json 记录元数据，MusicRepository 扫描时并入曲库；
 * 3. 封面落 OnlineStore 封面缓存，歌词走 OnlineStore/JS 兜底补全并写同名 .lrc；
 * 4. 同曲目重复下载直接复用已有文件；下载中途失败删临时文件不留半成品。
 * 不写 MediaStore 全局库，避免分区存储权限负担；App 私有目录自扫自播。
 */
object OnlineDownloader {

    private const val TAG = "在线下载"
    private val manifestLock = Any()
    const val DL_DIR = "downloads"
    const val MANIFEST_FILE = "downloads_manifest.json"

    data class DownloadJob(
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
        val sourceLabel: String,
        val coverUrl: String?,
        val source: OnlineSearch.Result,
    )

    data class DownloadedSong(
        val song: Song,
        val file: File,
        val alreadyExisted: Boolean,
    )

    fun downloadDir(context: Context): File =
        File(context.filesDir, DL_DIR).apply { mkdirs() }

    /** 已下载曲目（清单 + 文件存在性校验），供 MusicRepository 并入曲库。 */
    fun downloadedSongs(context: Context): List<Song> {
        migrateLegacyCacheDownloads(context)
        return manifest(context).mapNotNull { o ->
            val path = o.optString("path")
            val file = File(path)
            if (!file.isFile || file.length() <= 0L) return@mapNotNull null
            val ref = OnlineTrack.decode(o.optString("onlineUri"))
            Song(
                id = o.optLong("localId").takeIf { it != 0L }
                    ?: downloadedId(path),
                uri = android.net.Uri.fromFile(file).toString(),
                title = o.optString("title").ifBlank { file.nameWithoutExtension },
                artist = o.optString("artist").ifBlank { "未知艺术家" },
                album = o.optString("album").ifBlank { "未知专辑" },
                albumId = downloadedId("album|" + o.optString("album") + "|" + o.optString("artist")),
                durationMs = o.optLong("durationMs"),
                path = path,
                dateAdded = file.lastModified() / 1000L,
            ).also { song ->
                // 封面缓存键用下载曲目 id；清单里有封面 URL 时后台补齐由 UI 触发
                if (ref?.coverUrl != null) {
                    // 不在这里发网络请求（扫描路径），仅保留引用
                }
                song
            }
        }.distinctBy { it.id }
    }

    /** 下载曲目稳定 id：独立负区段，避免与在线/Subsonic 冲突。 */
    fun downloadedId(path: String): Long {
        var hash = -3750763034362895579L
        for (b in path.toByteArray(Charsets.UTF_8)) {
            hash = hash xor (b.toLong() and 0xff)
            hash *= 1099511628211L
        }
        return -(5_000_000_000_001L + (hash and Long.MAX_VALUE) % 1_000_000_000_000L)
    }

    suspend fun download(
        context: Context,
        job: DownloadJob,
        onProgress: (Float) -> Unit = {},
    ): DownloadedSong {
        val ref = OnlineTrackRef.fromResult(job.source)
        val onlineUri = OnlineTrack.encode(ref)

        // 已下载过：直接复用（清单命中 + 文件还在）
        manifest(context).firstOrNull { it.optString("onlineUri") == onlineUri }?.let { o ->
            val file = File(o.optString("path"))
            if (file.isFile && file.length() > 0L) {
                onProgress(1f)
                return DownloadedSong(
                    song = downloadedSongs(context).first { it.path == file.absolutePath },
                    file = file,
                    alreadyExisted = true,
                )
            }
        }

        val resolved = OnlineSearch.resolveDetailed(job.source)
            ?: throw IllegalStateException("无法解析该歌曲的在线直链（未导入 JS 音源或全部源失败）")
        val url = resolved.url
        val headers = resolved.headers.ifEmpty { OnlineHeaders.get(url) }

        val dir = downloadDir(context)
        val safeBase = sanitize("${job.artist} - ${job.title}").take(90)
            .ifBlank { "online-${System.currentTimeMillis()}" }
        val tmpFile = File(dir, "$safeBase.part")
        var finalFile: File? = null
        try {
            val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (headers.keys.none { it.equals("User-Agent", true) }) {
                conn.setRequestProperty("User-Agent", "MuMusic/1.4.6")
            }
            conn.useCaches = false
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val total = conn.contentLengthLong
            val ext = guessExt(url, conn.contentType)
            finalFile = uniqueFile(dir, safeBase, ext)
            conn.inputStream.use { input ->
                FileOutputStream(tmpFile).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            if (tmpFile.length() < 50_000L) {
                throw IllegalStateException("下载文件异常过小（${tmpFile.length()}B），可能直链已失效")
            }
            if (!tmpFile.renameTo(finalFile)) {
                tmpFile.copyTo(finalFile, overwrite = true)
                tmpFile.delete()
            }
        } catch (t: Throwable) {
            tmpFile.delete()
            finalFile?.takeIf { it.length() == 0L }?.delete()
            throw t
        }
        val file = finalFile ?: throw IllegalStateException("下载失败")
        val localId = downloadedId(file.absolutePath)
        recordManifest(context, job, file, onlineUri, localId)

        // 封面 + 歌词补齐（失败不影响下载本身）
        runCatching {
            val coverUrl = job.coverUrl ?: ref.coverUrl
            if (!coverUrl.isNullOrBlank()) {
                OnlineStore.ensureCover(context, localId, coverUrl)
            }
            val probe = Song(
                id = localId, uri = android.net.Uri.fromFile(file).toString(),
                title = job.title, artist = job.artist, album = job.album,
                albumId = 0L, durationMs = job.durationMs, path = file.absolutePath,
            )
            val filled = OnlineStore.lookup(
                context = context, song = probe,
                wantLyrics = true, wantCover = true, wantMeta = true,
            )
            var lrc = filled.lyricsLrc
            if (lrc.isNullOrBlank() && JsSourceFiller.isAvailable()) {
                lrc = JsSourceFiller.fill(
                    context, probe,
                    needLyrics = true,
                    needCover = filled.coverUrl.isNullOrBlank() && job.coverUrl.isNullOrBlank(),
                ).lyricsLrc
            }
            if (!lrc.isNullOrBlank()) {
                File(dir, file.nameWithoutExtension + ".lrc").writeText(lrc)
            }
            val finalCover = filled.coverUrl ?: job.coverUrl
            if (!finalCover.isNullOrBlank()) {
                OnlineStore.ensureCover(context, localId, finalCover)
            }
        }.onFailure {
            AppLog.w(TAG, "下载后封面/歌词补齐失败: ${it.javaClass.simpleName}")
        }

        onProgress(1f)
        AppLog.i(TAG, "下载完成 ${job.title} -> ${file.name} (${file.length()}B)")
        val song = downloadedSongs(context).firstOrNull { it.path == file.absolutePath }
            ?: Song(
                id = localId, uri = android.net.Uri.fromFile(file).toString(),
                title = job.title, artist = job.artist, album = job.album,
                albumId = 0L, durationMs = job.durationMs, path = file.absolutePath,
                dateAdded = file.lastModified() / 1000L,
            )
        return DownloadedSong(song, file, alreadyExisted = false)
    }

    internal fun sanitize(name: String): String =
        name.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().trim('.')

    internal fun guessExt(url: String, contentType: String?): String {
        val path = url.substringBefore('?').lowercase()
        return when {
            path.endsWith(".flac") || contentType?.contains("flac") == true -> "flac"
            path.endsWith(".m4a") || path.endsWith(".aac") ||
                contentType?.contains("mp4") == true || contentType?.contains("aac") == true -> "m4a"
            path.endsWith(".ogg") || contentType?.contains("ogg") == true -> "ogg"
            path.endsWith(".wav") -> "wav"
            else -> "mp3"
        }
    }

    private fun uniqueFile(dir: File, base: String, ext: String): File {
        var candidate = File(dir, "$base.$ext")
        var n = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base (${++n}).$ext")
        }
        return candidate
    }

    /** 删除一首已下载歌曲：音频 + 同名 .lrc + 清单条目。 */
    fun deleteDownloaded(context: Context, song: Song): Boolean = synchronized(manifestLock) {
        val entries = manifest(context)
        val target = entries.firstOrNull { it.optString("path") == song.path } ?: return false
        val file = File(target.optString("path"))
        val lrc = File(file.parentFile, file.nameWithoutExtension + ".lrc")
        runCatching { file.delete() }
        runCatching { lrc.delete() }
        writeManifest(context, entries.filterNot { it.optString("path") == song.path })
        true
    }


    /** 已下载条目（设置 · 存储占用列表用）：bytes 含同名 .lrc。 */
    data class DownloadedEntry(
        val title: String,
        val artist: String,
        val album: String,
        val path: String,
        val bytes: Long,
        val downloadedAt: Long,
    )

    /** 清单里仍存在的已下载条目，按下载时间倒序、path 去重（文件 IO，调用方放 IO 线程）。 */
    fun downloadedEntries(context: Context): List<DownloadedEntry> =
        manifest(context).mapNotNull { o ->
            val path = o.optString("path")
            val file = File(path)
            if (path.isBlank() || !file.isFile) return@mapNotNull null
            val lrc = File(file.parentFile, file.nameWithoutExtension + ".lrc")
            DownloadedEntry(
                title = o.optString("title").ifBlank { file.nameWithoutExtension },
                artist = o.optString("artist").ifBlank { "未知艺术家" },
                album = o.optString("album"),
                path = path,
                bytes = file.length() + if (lrc.isFile) lrc.length() else 0L,
                downloadedAt = o.optLong("downloadedAt"),
            )
        }.distinctBy { it.path }
            .sortedByDescending { it.downloadedAt }

    /** 下载目录全部文件占用（字节, 文件数），含未登记文件与 .part 残留。 */
    fun downloadsDirUsage(context: Context): Pair<Long, Int> {
        val files = downloadDir(context).listFiles()?.filter { it.isFile } ?: emptyList()
        return files.sumOf { it.length() } to files.size
    }

    /**
     * 未登记文件：下载目录里既不在清单、也不是清单条目同名 .lrc 的文件
     * （多为下载中断的 .part 或旧版本残留），可单独清理，不影响曲库。
     */
    fun orphanDownloadFiles(context: Context): List<File> {
        val registered = manifest(context).map { it.optString("path") }
            .filter { it.isNotBlank() }.toSet()
        val registeredLrc = registered.map { path ->
            val f = File(path)
            File(f.parentFile, f.nameWithoutExtension + ".lrc").absolutePath
        }.toSet()
        return downloadDir(context).listFiles()
            ?.filter { it.isFile && it.absolutePath !in registered && it.absolutePath !in registeredLrc }
            ?: emptyList()
    }

    /**
     * 批量删除已下载歌曲：只删清单里登记过的 path（音频 + 同名 .lrc + 清单条目），
     * 传入的任意路径不会被删。返回实际删除条数（文件 IO，调用方放 IO 线程）。
     */
    fun deleteDownloadedPaths(context: Context, paths: Set<String>): Int =
        synchronized(manifestLock) {
            if (paths.isEmpty()) return 0
            val entries = manifest(context)
            val targets = entries.filter { it.optString("path") in paths }
                .distinctBy { it.optString("path") }
            targets.forEach { o ->
                val file = File(o.optString("path"))
                runCatching { file.delete() }
                runCatching {
                    File(file.parentFile, file.nameWithoutExtension + ".lrc").delete()
                }
            }
            if (targets.isNotEmpty()) {
                val removed = targets.map { it.optString("path") }.toSet()
                writeManifest(context, entries.filterNot { it.optString("path") in removed })
                AppLog.i(TAG, "批量删除下载 ${targets.size} 首")
            }
            targets.size
        }

    /** 清理未登记文件，返回删除文件数（文件 IO，调用方放 IO 线程）。 */
    fun clearOrphanDownloads(context: Context): Int {
        val orphans = orphanDownloadFiles(context)
        return orphans.count { runCatching { it.delete() }.getOrDefault(false) }
    }

    /** 旧版 cacheDir 下载迁移到 filesDir，避免清缓存丢歌。 */
    private fun migrateLegacyCacheDownloads(context: Context) {
        val legacyDir = File(context.cacheDir, DL_DIR)
        if (!legacyDir.isDirectory) return
        val files = legacyDir.listFiles()?.filter { it.isFile } ?: return
        if (files.isEmpty()) return
        synchronized(manifestLock) {
            val dir = downloadDir(context)
            val entries = manifest(context).toMutableList()
            var changed = false
            files.forEach { legacy ->
                val dest = File(dir, legacy.name)
                if (!dest.exists()) {
                    runCatching {
                        legacy.copyTo(dest)
                        legacy.delete()
                    }
                }
                entries.replaceAll { entry ->
                    if (entry.optString("path") == legacy.absolutePath && dest.isFile) {
                        changed = true
                        org.json.JSONObject(entry.toString()).put("path", dest.absolutePath)
                    } else entry
                }
            }
            if (changed) writeManifest(context, entries)
        }
    }

    private fun writeManifest(context: Context, entries: List<org.json.JSONObject>) {
        val manifestFile = File(context.filesDir, MANIFEST_FILE)
        val arr = org.json.JSONArray()
        entries.forEach { arr.put(it) }
        val tmp = File(context.filesDir, "$MANIFEST_FILE.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(manifestFile)) {
            manifestFile.writeText(arr.toString())
            tmp.delete()
        }
    }

    private fun recordManifest(
        context: Context,
        job: DownloadJob,
        file: File,
        onlineUri: String,
        localId: Long,
    ) {
        synchronized(manifestLock) {
        runCatching {
            val kept = manifest(context).filter {
                it.optString("onlineUri") != onlineUri && it.optString("path") != file.absolutePath
            }.toMutableList()
            kept.add(
                org.json.JSONObject()
                    .put("title", job.title)
                    .put("artist", job.artist)
                    .put("album", job.album)
                    .put("durationMs", job.durationMs)
                    .put("source", job.sourceLabel)
                    .put("coverUrl", job.coverUrl ?: "")
                    .put("onlineUri", onlineUri)
                    .put("localId", localId)
                    .put("path", file.absolutePath)
                    .put("downloadedAt", System.currentTimeMillis())
            )
            writeManifest(context, kept)
        }.onFailure {
            AppLog.w(TAG, "下载清单写入失败: ${it.javaClass.simpleName}")
        }
        }
    }

    fun manifest(context: Context): List<org.json.JSONObject> {
        // 新清单在 filesDir；旧版 cacheDir 清单兼容读取（文件还在就并入）
        val files = listOf(
            File(context.filesDir, MANIFEST_FILE),
            File(context.cacheDir, MANIFEST_FILE),
        )
        return files.flatMap { file ->
            runCatching {
                if (!file.exists()) return@runCatching emptyList()
                val arr = org.json.JSONArray(file.readText())
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            }.getOrDefault(emptyList())
        }
    }
}
