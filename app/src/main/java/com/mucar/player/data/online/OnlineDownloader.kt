package com.mucar.player.data.online

import android.content.Context
import com.mucar.player.data.AppLog
import java.io.File
import java.io.FileOutputStream

/**
 * 在线歌曲下载（借鉴弥音「歌曲下载」插件思路，落地为纯本地实现）。
 *
 * 把搜索到的网络歌曲：
 * 1. 走 LX 脚本 musicUrl 解析出直链 + headers（与在线播放同一条解析链）；
 * 2. 用直链把音频文件流式下载到应用缓存目录（不依赖 MediaStore 全局媒体库权限）；
 * 3. 落一份下载清单 JSON，供「刷新本地库」时扫描为可播放歌曲。
 *
 * 不写 MediaStore 全局媒体库，避免分区存储下申请存储权限的负担；
 * 下载产物只存在于 App 私有目录，个人自用足够，也能被 App 自己扫到。
 */
object OnlineDownloader {

    private const val TAG = "在线下载"
    private const val DL_DIR = "downloads"
    private const val MANIFEST_FILE = "downloads_manifest.json"

    data class DownloadJob(
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
        val sourceLabel: String,
        val coverUrl: String?,
        val source: OnlineSearch.Result,
    )

    /**
     * 下载一首歌。返回存盘文件路径，失败抛异常由调用方记日志。
     * [result] 搜索结果，内部自行解析直链 + headers。
     */
    suspend fun download(context: Context, job: DownloadJob): String {
        // 1) 解析直链（复用在线播放同一套解析，保证能播的都能下）
        val resolved = OnlineSearch.resolveUrl(job.source)
            ?: throw IllegalStateException("无法解析该歌曲的在线直链（脚本未命中或音源关闭）")
        val url = resolved.first
        val headers = OnlineHeaders.get(url)

        // 2) 流式下载
        val dir = File(context.cacheDir, DL_DIR)
        if (!dir.exists()) dir.mkdirs()
        val safeName = job.title.replace(Regex("""[\\/:*?"<>|]"""), "_").take(80) +
            ".${guessExt(url, job.source.source)}"
        val outFile = File(dir, "$safeName-${System.currentTimeMillis() % 100000}.tmp")
        val fOut = FileOutputStream(outFile)
        try {
            val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            conn.setRequestProperty("User-Agent", headers["User-Agent"] ?: "MuCarMobile/1.0")
            conn.useCaches = false
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            conn.inputStream.use { it.copyTo(fOut) }
        } finally {
            fOut.close()
        }
        // 3) 原子改名为正式文件
        val finalFile = File(dir, safeName)
        outFile.renameTo(finalFile)

        // 4) 记下载清单
        recordManifest(context, job, finalFile.absolutePath, url)
        AppLog.i(TAG, "下载完成 ${job.title} -> ${finalFile.name} (${finalFile.length()}B)")
        return finalFile.absolutePath
    }

    private fun guessExt(url: String, source: String): String = when {
        url.contains(".flac") -> "flac"
        url.contains(".aac") || url.contains(".m4a") -> "m4a"
        url.contains(".ogg") -> "ogg"
        source == "ne" -> "mp3"
        else -> "mp3"
    }

    /** 下载清单：JSON 数组，刷新本地库时按文件存在性扫入歌曲库 */
    private fun recordManifest(context: Context, job: DownloadJob, path: String, url: String) {
        val file = File(context.cacheDir, MANIFEST_FILE)
        try {
            val arr = if (file.exists()) org.json.JSONArray(file.readText()) else org.json.JSONArray()
            arr.put(
                org.json.JSONObject()
                    .put("title", job.title)
                    .put("artist", job.artist)
                    .put("album", job.album)
                    .put("durationMs", job.durationMs)
                    .put("source", job.sourceLabel)
                    .put("url", url)
                    .put("path", path)
            )
            file.writeText(arr.toString())
        } catch (e: Exception) {
            AppLog.w(TAG, "下载清单写入失败: ${e.javaClass.simpleName}")
        }
    }

    /** 读取下载清单（刷新本地库时用） */
    fun manifest(context: Context): List<org.json.JSONObject> {
        val file = File(context.cacheDir, MANIFEST_FILE)
        return runCatching {
            if (!file.exists()) return emptyList()
            val arr = org.json.JSONArray(file.readText())
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        }.getOrDefault(emptyList())
    }
}
