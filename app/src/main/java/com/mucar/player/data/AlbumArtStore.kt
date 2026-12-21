package com.mucar.player.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 专辑封面加载：先走系统缩略图（MediaProvider 会从音频里抽内嵌封面），
 * 失败再退回 MediaMetadataRetriever 读内嵌图片。结果放内存 LRU，避免列表滚动时反复解码。
 */
object AlbumArtStore {

    private const val MAX_SIDE = 512

    private val cache = object : LruCache<String, Bitmap>(32 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    /** 清内存封面 LRU（清封面缓存时一并调用，否则界面还显示旧图）。 */
    fun clearMemory() = cache.evictAll()

    suspend fun load(context: Context, song: Song): Bitmap? = withContext(Dispatchers.IO) {
        val key = "${song.albumId}-${song.id}"
        cache.get(key)?.let { return@withContext it }

        // 在线曲目：搜索结果封面 URL 先落到封面缓存，再统一读取
        com.mucar.player.data.online.OnlineTrack.refOf(song)?.coverUrl?.let { url ->
            runCatching {
                com.mucar.player.data.online.OnlineStore.ensureCover(context, song.id, url)
            }
        }
        val bitmap = runCatching { fromThumbnail(context, song) }.getOrNull()
            ?: runCatching { fromEmbedded(context, song) }.getOrNull()
            // 3：在线补全下载到本地的封面（已经下好才用，渲染路径上不发请求）
            ?: runCatching {
                com.mucar.player.data.online.OnlineStore.cachedCover(context, song.id)
            }.getOrNull()

        if (bitmap != null) cache.put(key, bitmap)
        bitmap
    }

    private fun fromThumbnail(context: Context, song: Song): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val uri = Uri.parse(song.uri)
        return context.contentResolver.loadThumbnail(uri, Size(MAX_SIDE, MAX_SIDE), null)
    }

    private fun fromEmbedded(context: Context, song: Song): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, Uri.parse(song.uri))
            val bytes = retriever.embeddedPicture ?: return null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.scaled(MAX_SIDE)
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun Bitmap.scaled(max: Int): Bitmap {
        if (width <= max && height <= max) return this
        val ratio = max.toFloat() / maxOf(width, height)
        val w = (width * ratio).toInt().coerceAtLeast(1)
        val h = (height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(this, w, h, true)
    }
}
