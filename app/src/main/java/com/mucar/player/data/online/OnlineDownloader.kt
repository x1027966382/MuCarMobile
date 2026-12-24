package com.mucar.player.data.online

import android.content.Context
import com.mucar.player.data.AppLog
import com.mucar.player.data.Song
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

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
        /** 所选音质档位（MuMusic 档位 key）；解析失败自动降档 */
        val quality: String = DownloadQuality.DEFAULT,
    )

    data class DownloadedSong(
        val song: Song,
        val file: File,
        val alreadyExisted: Boolean,
    )

    fun downloadDir(context: Context): File =
        File(context.filesDir, DL_DIR).apply { mkdirs() }

    /** .part 残片名带曲目哈希：并发下载同名歌曲不互相踩；暂停保留、继续 Range 续传。 */
    internal fun partBase(job: DownloadJob): String {
        val safe = sanitize("${job.artist} - ${job.title}").take(70).ifBlank { "online" }
        val hash = (job.source.source + "|" + job.source.songId + "|" + job.source.songmid)
            .hashCode().toUInt().toString(16)
        return "$safe-$hash"
    }

    fun partFile(context: Context, job: DownloadJob): File =
        File(downloadDir(context), partBase(job) + ".part")

    /** 删除某任务的 .part 残片与音质边车文件（队列移除/取消清理用）。 */
    fun deletePart(context: Context, job: DownloadJob) {
        runCatching { partFile(context, job).delete() }
        runCatching { File(downloadDir(context), partBase(job) + ".part.meta").delete() }
    }

    /** 已下载曲目（清单 + 文件存在性校验），供 MusicRepository 并入曲库。 */
    fun downloadedSongs(context: Context): List<Song> {
        migrateLegacyCacheDownloads(context)
        return manifest(context).mapNotNull { o ->
            val path = o.optString("path")
            if (path.isBlank() || !pathExists(context, path)) return@mapNotNull null
            val isContent = path.startsWith("content://")
            val file = if (isContent) null else File(path)
            Song(
                id = o.optLong("localId").takeIf { it != 0L }
                    ?: downloadedId(path),
                uri = if (isContent) path
                else android.net.Uri.fromFile(file!!).toString(),
                title = o.optString("title").ifBlank {
                    file?.nameWithoutExtension ?: "未知歌曲"
                },
                artist = o.optString("artist").ifBlank { "未知艺术家" },
                album = o.optString("album").ifBlank { "未知专辑" },
                albumId = downloadedId("album|" + o.optString("album") + "|" + o.optString("artist")),
                durationMs = o.optLong("durationMs"),
                path = path,
                dateAdded = (file?.lastModified() ?: o.optLong("downloadedAt")) / 1000L,
            )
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
        val wantedQuality = DownloadQuality.normalize(job.quality)

        // 已下载过：同档或更高档直接复用；选了更高档则重新下载升级。
        manifest(context).firstOrNull { it.optString("onlineUri") == onlineUri }?.let { o ->
            val path = o.optString("path")
            val haveQuality = DownloadQuality.normalize(o.optString("quality"))
            val haveRank = DownloadQuality.TIERS.indexOf(haveQuality)
            val wantRank = DownloadQuality.TIERS.indexOf(wantedQuality)
            if (pathExists(context, path) && haveRank <= wantRank) {
                onProgress(1f)
                val song = downloadedSongs(context).first { it.path == path }
                return DownloadedSong(
                    song = song,
                    file = if (path.startsWith("content://")) File("") else File(path),
                    alreadyExisted = true,
                )
            }
        }

        // 音质降档：所选档解析失败（插件不支持/平台无此档）依次降一档重试，
        // 保证选 FLAC 也能下下来；实际档位记入清单并打日志。
        var resolved: ResolvedOnline? = null
        var lastFailure = ""
        for (tier in DownloadQuality.fallbackChain(wantedQuality)) {
            resolved = OnlineSearch.resolveDetailed(job.source, quality = tier)
            if (resolved != null) {
                if (tier != wantedQuality) {
                    AppLog.w(TAG, "音质降档 ${job.title}: $wantedQuality -> $tier")
                }
                break
            }
            lastFailure = OnlineSearch.lastResolveFailure
            AppLog.w(TAG, "音质 $tier 解析失败 ${job.title}: $lastFailure")
        }
        val res = resolved
            ?: throw IllegalStateException(
                "无法解析该歌曲的在线直链（未导入 MusicFree 插件或全部源失败）$lastFailure"
            )
        val url = res.url
        val headers = res.headers.ifEmpty { OnlineHeaders.get(url) }

        val dir = downloadDir(context)
        val safeBase = sanitize("${job.artist} - ${job.title}").take(90)
            .ifBlank { "online-${System.currentTimeMillis()}" }
        val tmpFile = partFile(context, job)
        val metaFile = File(dir, partBase(job) + ".part.meta")
        var ext = "mp3"
        try {
            val partBytes = if (tmpFile.isFile) tmpFile.length() else 0L
            val partQuality = runCatching {
                if (metaFile.isFile) metaFile.readText().trim() else null
            }.getOrNull()
            // 残片音质与本次解析音质不同：先丢残片，避免把两种码率拼成坏文件
            val stalePart = partBytes > 0 && !partQuality.isNullOrBlank() &&
                partQuality != res.quality
            if (stalePart) {
                tmpFile.delete()
                AppLog.w(TAG, "残片音质 $partQuality 与本次 ${res.quality} 不同，整首重下 ${job.title}")
            }
            val resumeFrom = if (stalePart) 0L else partBytes
            val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            if (headers.keys.none { it.equals("User-Agent", true) }) {
                conn.setRequestProperty("User-Agent", "MuMusic/1.4.6")
            }
            if (resumeFrom > 0) conn.setRequestProperty("Range", "bytes=$resumeFrom-")
            conn.useCaches = false
            val code = conn.responseCode
            if (code == 416 && resumeFrom > 0) {
                // 残片已不小于远端文件：清掉让用户重试整首下
                tmpFile.delete(); metaFile.delete()
                throw IllegalStateException("断点残片已失效，已清除，请重试")
            }
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val mode = DownloadQueueLogic.resumeMode(
                resumeFrom, partQuality, res.quality, code,
            )
            val append = mode == DownloadQueueLogic.ResumeMode.Append
            val already = if (append) resumeFrom else 0L
            val total = if (conn.contentLengthLong > 0) already + conn.contentLengthLong else -1L
            ext = guessExt(url, conn.contentType)
            metaFile.writeText(res.quality)
            if (append) AppLog.i(TAG, "断点续传 ${job.title}: 从 ${already}B 继续")
            conn.inputStream.use { input ->
                FileOutputStream(tmpFile, append).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var done = already
                    while (true) {
                        // 暂停/取消：协程取消在此抛出，.part 保留供继续续传
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        done += read
                        if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            if (tmpFile.length() < 50_000L) {
                val len = tmpFile.length()
                tmpFile.delete(); metaFile.delete()
                throw IllegalStateException("下载文件异常过小（${len}B），可能直链已失效")
            }
        } catch (t: Throwable) {
            // 取消（暂停）与网络失败都保留 .part：继续/重试时 Range 续传；
            // 残片在下载管理页移除任务或清理未登记文件时删掉。
            throw t
        }
        runCatching { metaFile.delete() }

        // 落盘：用户选了 SAF 目录就写那里（新下载进新目录，已下载不迁移），
        // 否则 App 私有 downloads。SAF 写失败回退私有目录，不让歌下不下来。
        val treeUri = com.mucar.player.data.Prefs.downloadTreeUri
        var finalPath: String? = null
        var finalFile: File? = null
        if (treeUri.isNotBlank()) {
            finalPath = runCatching {
                writeToTree(context, treeUri, "$safeBase.$ext", mimeOf(ext), tmpFile)
            }.onFailure {
                AppLog.w(TAG, "SAF 目录写入失败，回退私有目录: ${it.javaClass.simpleName} ${it.message}")
            }.getOrNull()
        }
        if (finalPath == null) {
            val dest = uniqueFile(dir, safeBase, ext)
            if (!tmpFile.renameTo(dest)) {
                tmpFile.copyTo(dest, overwrite = true)
                tmpFile.delete()
            }
            finalFile = dest
            finalPath = dest.absolutePath
        } else {
            tmpFile.delete()
        }
        val path = finalPath
        val localId = downloadedId(path)
        recordManifest(context, job, path, onlineUri, localId, res.quality)

        // 封面 + 歌词补齐（失败不影响下载本身）
        runCatching {
            val coverUrl = job.coverUrl ?: ref.coverUrl
            if (!coverUrl.isNullOrBlank()) {
                OnlineStore.ensureCover(context, localId, coverUrl)
            }
            val probe = Song(
                id = localId,
                uri = if (path.startsWith("content://")) path
                else android.net.Uri.fromFile(File(path)).toString(),
                title = job.title, artist = job.artist, album = job.album,
                albumId = 0L, durationMs = job.durationMs, path = path,
            )
            val filled = OnlineStore.lookup(
                context = context, song = probe,
                wantLyrics = true, wantCover = true, wantMeta = true,
            )
            var lrc = filled.lyricsLrc
            if (lrc.isNullOrBlank() && PluginFiller.isAvailable()) {
                lrc = PluginFiller.fill(
                    context, probe,
                    needLyrics = true,
                    needCover = filled.coverUrl.isNullOrBlank() && job.coverUrl.isNullOrBlank(),
                ).lyricsLrc
            }
            if (!lrc.isNullOrBlank()) {
                val lrcPath = if (path.startsWith("content://") && treeUri.isNotBlank()) {
                    runCatching {
                        writeTextToTree(context, treeUri, "$safeBase.lrc", lrc)
                    }.getOrNull()
                } else {
                    File(dir, "$safeBase.lrc").apply { writeText(lrc) }.absolutePath
                }
                if (lrcPath != null) updateManifestLrc(context, path, lrcPath)
            }
            val finalCover = filled.coverUrl ?: job.coverUrl
            if (!finalCover.isNullOrBlank()) {
                OnlineStore.ensureCover(context, localId, finalCover)
            }
        }.onFailure {
            AppLog.w(TAG, "下载后封面/歌词补齐失败: ${it.javaClass.simpleName}")
        }

        onProgress(1f)
        AppLog.i(
            TAG,
            "下载完成 ${job.title} 音质=${res.quality} -> $path",
        )
        val song = downloadedSongs(context).firstOrNull { it.path == path }
            ?: Song(
                id = localId,
                uri = if (path.startsWith("content://")) path
                else android.net.Uri.fromFile(File(path)).toString(),
                title = job.title, artist = job.artist, album = job.album,
                albumId = 0L, durationMs = job.durationMs, path = path,
                dateAdded = System.currentTimeMillis() / 1000L,
            )
        return DownloadedSong(song, finalFile ?: File(""), alreadyExisted = false)
    }

    // ---------- SAF 下载目录 ----------

    private fun mimeOf(ext: String): String = when (ext) {
        "flac" -> "audio/flac"
        "m4a" -> "audio/mp4"
        "ogg" -> "audio/ogg"
        "wav" -> "audio/wav"
        else -> "audio/mpeg"
    }

    /** 清单 path 是否仍存在（私有文件或 SAF 文档） */
    fun pathExists(context: Context, path: String): Boolean {
        if (path.isBlank()) return false
        if (!path.startsWith("content://")) {
            val f = File(path)
            return f.isFile && f.length() > 0L
        }
        return runCatching {
            context.contentResolver.openAssetFileDescriptor(
                android.net.Uri.parse(path), "r",
            )?.use { it.length > 0L } ?: false
        }.getOrDefault(false)
    }

    private fun pathSize(context: Context, path: String): Long {
        if (!path.startsWith("content://")) return File(path).length()
        return runCatching {
            context.contentResolver.query(
                android.net.Uri.parse(path),
                arrayOf(android.provider.OpenableColumns.SIZE), null, null, null,
            )?.use { c -> if (c.moveToFirst()) c.getLong(0) else 0L } ?: 0L
        }.getOrDefault(0L)
    }

    private fun writeToTree(
        context: Context,
        treeUri: String,
        displayName: String,
        mime: String,
        src: File,
    ): String {
        val tree = android.net.Uri.parse(treeUri)
        val parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(
            tree, android.provider.DocumentsContract.getTreeDocumentId(tree),
        )
        val doc = android.provider.DocumentsContract.createDocument(
            context.contentResolver, parent, mime, displayName,
        ) ?: throw IllegalStateException("无法在所选目录创建文件")
        context.contentResolver.openOutputStream(doc)?.use { out ->
            src.inputStream().use { it.copyTo(out) }
        } ?: throw IllegalStateException("无法打开所选目录文件写入")
        return doc.toString()
    }

    private fun writeTextToTree(
        context: Context,
        treeUri: String,
        displayName: String,
        text: String,
    ): String {
        val tree = android.net.Uri.parse(treeUri)
        val parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(
            tree, android.provider.DocumentsContract.getTreeDocumentId(tree),
        )
        val doc = android.provider.DocumentsContract.createDocument(
            context.contentResolver, parent, "text/plain", displayName,
        ) ?: throw IllegalStateException("无法创建歌词文件")
        context.contentResolver.openOutputStream(doc)?.use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
        } ?: throw IllegalStateException("无法写入歌词文件")
        return doc.toString()
    }

    private fun deletePath(context: Context, path: String) {
        if (path.isBlank()) return
        runCatching {
            if (path.startsWith("content://")) {
                android.provider.DocumentsContract.deleteDocument(
                    context.contentResolver, android.net.Uri.parse(path),
                )
            } else {
                File(path).delete()
            }
        }
    }

    private fun updateManifestLrc(context: Context, path: String, lrcPath: String) {
        synchronized(manifestLock) {
            val entries = manifest(context).map { o ->
                if (o.optString("path") == path) {
                    org.json.JSONObject(o.toString()).put("lrcPath", lrcPath)
                } else o
            }
            writeManifest(context, entries)
        }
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
        deletePath(context, target.optString("path"))
        val lrcPath = target.optString("lrcPath")
        if (lrcPath.isNotBlank()) deletePath(context, lrcPath)
        else if (!song.path.startsWith("content://")) {
            val file = File(song.path)
            runCatching {
                File(file.parentFile, file.nameWithoutExtension + ".lrc").delete()
            }
        }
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
            if (path.isBlank() || !pathExists(context, path)) return@mapNotNull null
            val lrcPath = o.optString("lrcPath").ifBlank {
                if (path.startsWith("content://")) ""
                else File(File(path).parentFile, File(path).nameWithoutExtension + ".lrc")
                    .absolutePath
            }
            DownloadedEntry(
                title = o.optString("title").ifBlank {
                    if (path.startsWith("content://")) "未知歌曲"
                    else File(path).nameWithoutExtension
                },
                artist = o.optString("artist").ifBlank { "未知艺术家" },
                album = o.optString("album"),
                path = path,
                bytes = pathSize(context, path) +
                    if (lrcPath.isNotBlank()) pathSize(context, lrcPath) else 0L,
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
                deletePath(context, o.optString("path"))
                val lrcPath = o.optString("lrcPath")
                if (lrcPath.isNotBlank()) deletePath(context, lrcPath)
                else if (!o.optString("path").startsWith("content://")) {
                    val file = File(o.optString("path"))
                    runCatching {
                        File(file.parentFile, file.nameWithoutExtension + ".lrc").delete()
                    }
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
        path: String,
        onlineUri: String,
        localId: Long,
        quality: String,
    ) {
        synchronized(manifestLock) {
        runCatching {
            val kept = manifest(context).filter {
                it.optString("onlineUri") != onlineUri && it.optString("path") != path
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
                    .put("path", path)
                    .put("quality", quality)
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
