package com.mucar.player.data

import android.content.ContentUris
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata

/**
 * Song → MediaItem。
 *
 * 以前这份构建逻辑藏在 MainViewModel 里，只有「点歌播放」一条路会用到。
 * 加了「退出后恢复上次播放」和「系统媒体恢复（蓝牙/耳机按键）」之后，
 * 有三条路要造 MediaItem，必须共用同一份，否则恢复出来的元数据（专辑、封面）
 * 会和正常播放时不一致，通知栏/锁屏看起来就像「换了首歌」。
 */
fun Song.toMediaItem(onlineCover: java.io.File? = null): MediaItem = MediaItem.Builder()
    .setUri(uri)
    .setMediaId(id.toString())
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(album)
            .setAlbumArtist(artist)
            // URI 仅为备选；当前播放项另由异步任务附上限尺寸 artworkData。
            .setArtworkUri(
                onlineCover?.takeIf { it.isFile && it.length() > 1024L }
                    ?.let { Uri.fromFile(it) }
                    ?: coverUrl?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                    ?: albumArtUri(albumId)
            )
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .build()
    )
    .build()

/**
 * 通知栏 / 锁屏封面：MediaStore 的专辑封面 URI。
 * 拿不到时只影响图片，不影响文字与按钮。
 */
fun albumArtUri(albumId: Long): Uri? {
    if (albumId <= 0L) return null
    return runCatching {
        ContentUris.withAppendedId(
            Uri.parse("content://media/external/audio/albumart"),
            albumId,
        )
    }.getOrNull()
}
