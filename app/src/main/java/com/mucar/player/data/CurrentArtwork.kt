package com.mucar.player.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.media3.common.MediaMetadata
import com.mucar.player.data.online.OnlineStore
import java.io.ByteArrayOutputStream
import java.io.File

/** 仅为当前曲目生成可跨进程传递的小图；绝不将原图字节直接写入会话。 */
object CurrentArtwork {
    data class Result(val bytes: ByteArray?, val uri: Uri?, val source: String, val detail: String)

    fun load(context: Context, song: Song): Result {
        val privateCover = runCatching { SongTagOverrides.extras(context, song).cover }.getOrNull()
        val online = OnlineStore.coverFile(context, song.id).takeIf { it.isFile && it.length() > 1024L }
        val choices = listOfNotNull(
            privateCover?.let { "私有覆盖" to Uri.fromFile(it) },
            online?.let { "在线缓存" to Uri.fromFile(it) },
            // Navidrome 服务端封面（http 直链，通知/锁屏靠 artworkData 字节，不依赖系统拉 URL）
            song.coverUrl?.takeIf { it.isNotBlank() }?.let { "Navidrome" to Uri.parse(it) },
            albumArtUri(song.albumId)?.let { "MediaStore" to it },
        )
        var failure = "无封面来源"
        for ((source, uri) in choices) {
            val outcome = runCatching {
                // http 封面只拉一次字节，bounds 与采样解码共用，避免两次请求
                val httpBytes = if (uri.scheme == "http" || uri.scheme == "https") {
                    (java.net.URL(uri.toString()).openConnection() as java.net.HttpURLConnection).apply {
                        connectTimeout = 8_000; readTimeout = 15_000
                    }.inputStream.use { it.readBytes() }
                } else null
                fun decode(options: BitmapFactory.Options): Bitmap? =
                    if (httpBytes != null) BitmapFactory.decodeByteArray(httpBytes, 0, httpBytes.size, options)
                    else context.contentResolver.openInputStream(uri)?.use {
                        BitmapFactory.decodeStream(it, null, options)
                    }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                decode(bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("无有效图像尺寸")
                val sample = BitmapFactory.Options().apply {
                    inSampleSize = 1
                    while (bounds.outWidth / inSampleSize > 512 || bounds.outHeight / inSampleSize > 512) inSampleSize *= 2
                }
                val decoded = decode(sample) ?: error("位图解码为空")
                try {
                    val scaled = if (decoded.width > 512 || decoded.height > 512) {
                        val factor = minOf(512f / decoded.width, 512f / decoded.height)
                        Bitmap.createScaledBitmap(decoded, (decoded.width * factor).toInt().coerceAtLeast(1), (decoded.height * factor).toInt().coerceAtLeast(1), true)
                    } else decoded
                    try {
                        val out = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.JPEG, 78, out)
                        val bytes = out.toByteArray()
                        if (bytes.isEmpty() || bytes.size > 256 * 1024) error("压缩结果超限")
                        Result(bytes, uri, source, "${scaled.width}x${scaled.height}, ${bytes.size}B")
                    } finally {
                        if (scaled !== decoded) scaled.recycle()
                    }
                } finally { decoded.recycle() }
            }
            outcome.getOrNull()?.let { return it }
            failure = "$source: ${outcome.exceptionOrNull()?.javaClass?.simpleName}"
        }
        return Result(null, choices.firstOrNull()?.second, "无", failure)
    }

    fun apply(metadata: MediaMetadata, result: Result): MediaMetadata = metadata.buildUpon()
        .setArtworkUri(result.uri)
        .setArtworkData(result.bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
        .build()
}
