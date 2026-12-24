package com.mucar.player.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 通过 MediaStore 读取本机音频。不需要任何第三方库，也不做全盘扫描，
 * 只查系统媒体库（小米 15 上一般是 /storage/emulated/0/Music 等目录）。
 */
class MusicRepository(private val context: Context) {

    @Suppress("DEPRECATION")
    suspend fun loadSongs(): List<Song> = withContext(Dispatchers.IO) {
        val collection: Uri =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            } else {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            }

        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.DATE_ADDED,
        )
        // IS_MUSIC 过滤掉铃声/提示音；时长下限过滤掉零碎音频
        val selection =
            "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > 20000"
        val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"

        val result = ArrayList<Song>()
        runCatching {
            context.contentResolver.query(collection, projection, selection, null, sortOrder)
                ?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                    val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                    val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                    val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                    val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                    val dataCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
                    val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)

                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(idCol)
                        result += Song(
                            id = id,
                            uri = ContentUris.withAppendedId(collection, id).toString(),
                            title = clean(cursor.getString(titleCol)) ?: "未知歌曲",
                            artist = clean(cursor.getString(artistCol)) ?: "未知艺术家",
                            album = clean(cursor.getString(albumCol)) ?: "未知专辑",
                            albumId = cursor.getLong(albumIdCol),
                            durationMs = cursor.getLong(durationCol),
                            path = cursor.getString(dataCol) ?: "",
                            dateAdded = cursor.getLong(dateCol),
                        )
                    }
                }
        }
        // 扫描目录黑白名单：只过滤系统媒体库结果，下载歌曲不受影响
        val scanMode = Prefs.scanMode
        val scanDirs = Prefs.scanDirs
        val filtered = if (scanMode == ScanFilter.MODE_ALL || scanDirs.isEmpty()) {
            result
        } else {
            result.filter { ScanFilter.shouldInclude(it.path, scanMode, scanDirs) }
        }
        // 在线下载到本地的歌曲并入曲库（filesDir/downloads + 清单）
        val downloaded = runCatching {
            com.mucar.player.data.online.OnlineDownloader.downloadedSongs(context)
        }.getOrDefault(emptyList())
        (filtered + downloaded).distinctBy { it.id }
    }

    private fun clean(raw: String?): String? {
        val v = raw?.trim()
        if (v.isNullOrEmpty() || v == "<unknown>") return null
        return v
    }
}
