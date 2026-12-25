package com.mucar.player.player

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaLibraryService
import com.google.common.collect.ImmutableList
import com.mucar.player.data.albumArtUri

/**
 * Android Auto / 系统媒体浏览器看到的曲库结构。
 *
 * 媒体 ID 编码（稳定、可逆、不存额外映射表）：
 *
 * ```
 * ""                        → 根目录（歌曲 / 专辑 / 歌手 三个文件夹）
 * "songs"                   → 全部歌曲（按标题排序）
 * "songs/{mediaStoreId}"    → 单首歌曲（playable）
 * "albums"                  → 全部专辑文件夹
 * "albums/{albumId}"        → 某张专辑下的歌曲
 * "artists"                 → 全部歌手文件夹
 * "artists/{artistName}"    → 某位歌手下的歌曲
 * ```
 *
 * 歌曲的 mediaId 就是 MediaStore.Audio.Media._ID 的字符串形式，
 * 与 [com.mucar.player.data.Song.toMediaItem] 保持一致，
 * 这样 Android Auto 里点一首歌 → MediaSession.Callback.onAddMediaItems
 * 收到的 mediaId 能直接被现有播放链路消费。
 */
@UnstableApi
object MusicLibraryProvider {

    private const val PAGE_SIZE = 50

    // ---- 根目录 ----

    private val ROOT_ITEMS = ImmutableList.of(
        browsableItem("songs", "全部歌曲", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED),
        browsableItem("albums", "专辑", MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS),
        browsableItem("artists", "歌手", MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS),
    )

    // ---- 公开查询入口 ----

    /**
     * 根据 parentId 返回子列表（分页）。
     *
     * @param page 从 0 开始的页码
     * @return 该页的 MediaItem 列表（browse 节点或 playable 歌曲）
     */
    fun getChildren(context: Context, parentId: String, page: Int): ImmutableList<MediaItem> {
        val offset = page * PAGE_SIZE
        return when {
            parentId.isEmpty() -> {
                if (page == 0) ROOT_ITEMS else ImmutableList.of()
            }
            parentId == "songs" -> {
                querySongs(context, null, null, offset, PAGE_SIZE)
            }
            parentId == "albums" -> {
                queryAlbums(context, offset, PAGE_SIZE)
            }
            parentId == "artists" -> {
                queryArtists(context, offset, PAGE_SIZE)
            }
            parentId.startsWith("albums/") -> {
                val albumId = parentId.removePrefix("albums/").toLongOrNull()
                    ?: return ImmutableList.of()
                querySongs(context, "${MediaStore.Audio.Media.ALBUM_ID} = ?", arrayOf(albumId.toString()), offset, PAGE_SIZE)
            }
            parentId.startsWith("artists/") -> {
                val artistName = parentId.removePrefix("artists/")
                if (artistName.isEmpty()) return ImmutableList.of()
                querySongs(context, "${MediaStore.Audio.Media.ARTIST} = ?", arrayOf(artistName), offset, PAGE_SIZE)
            }
            else -> ImmutableList.of()
        }
    }

    /**
     * 按 mediaId 取单条 MediaItem（playable）。
     * Android Auto 浏览时点开某首歌会先调 onGetItem 确认它存在。
     */
    fun getItem(context: Context, mediaId: String): MediaItem? {
        if (mediaId.isEmpty()) return rootItem()
        // 纯数字 → 歌曲
        val songId = mediaId.toLongOrNull()
        if (songId != null) {
            return querySingleSong(context, songId)
        }
        // browse 节点
        return when (mediaId) {
            "songs", "albums", "artists" -> rootItem(mediaId)
            else -> null
        }
    }

    /**
     * 搜索：在歌曲标题 / 艺术家 / 专辑名中匹配。
     * Android Auto 的语音搜索和手动搜索都会走这里。
     */
    fun search(context: Context, query: String, page: Int): ImmutableList<MediaItem> {
        if (query.isBlank()) return ImmutableList.of()
        val offset = page * PAGE_SIZE
        val like = "%${query.replace("%", "\\%").replace("_", "\\_")}%"
        val selection = (
            "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND " +
                "${MediaStore.Audio.Media.DURATION} > 20000 AND (" +
                "${MediaStore.Audio.Media.TITLE} LIKE ? ESCAPE '\\' OR " +
                "${MediaStore.Audio.Media.ARTIST} LIKE ? ESCAPE '\\' OR " +
                "${MediaStore.Audio.Media.ALBUM} LIKE ? ESCAPE '\\')"
        )
        val args = arrayOf(like, like, like)
        return querySongs(context, selection, args, offset, PAGE_SIZE)
    }

    // ---- MediaStore 查询 ----

    private val collection: Uri =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

    private fun querySongs(
        context: Context,
        selection: String?,
        selectionArgs: Array<String>?,
        offset: Int,
        limit: Int,
    ): ImmutableList<MediaItem> {
        val baseSelection = buildString {
            append("${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > 20000")
            if (selection != null) append(" AND ($selection)")
        }
        val baseArgs = if (selectionArgs != null) {
            arrayOf(*selectionArgs)
        } else {
            emptyArray()
        }
        val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC LIMIT $limit OFFSET $offset"

        val result = ArrayList<MediaItem>(limit)
        runCatching {
            context.contentResolver.query(
                collection,
                arrayOf(
                    MediaStore.Audio.Media._ID,
                    MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.ARTIST,
                    MediaStore.Audio.Media.ALBUM,
                    MediaStore.Audio.Media.ALBUM_ID,
                    MediaStore.Audio.Media.DURATION,
                ),
                baseSelection,
                baseArgs,
                sortOrder,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val title = clean(cursor.getString(titleCol)) ?: "未知歌曲"
                    val artist = clean(cursor.getString(artistCol)) ?: "未知艺术家"
                    val album = clean(cursor.getString(albumCol)) ?: "未知专辑"
                    val albumId = cursor.getLong(albumIdCol)
                    result += songMediaItem(id, title, artist, album, albumId)
                }
            }
        }
        return ImmutableList.copyOf(result)
    }

    private fun querySingleSong(context: Context, songId: Long): MediaItem? {
        val selection = "${MediaStore.Audio.Media._ID} = ?"
        val args = arrayOf(songId.toString())
        val result = ArrayList<MediaItem>(1)
        runCatching {
            context.contentResolver.query(
                collection,
                arrayOf(
                    MediaStore.Audio.Media._ID,
                    MediaStore.Audio.Media.TITLE,
                    MediaStore.Audio.Media.ARTIST,
                    MediaStore.Audio.Media.ALBUM,
                    MediaStore.Audio.Media.ALBUM_ID,
                    MediaStore.Audio.Media.DURATION,
                ),
                selection,
                args,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                    val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                    val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                    val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                    val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
                    val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)

                    val title = clean(cursor.getString(titleCol)) ?: "未知歌曲"
                    val artist = clean(cursor.getString(artistCol)) ?: "未知艺术家"
                    val album = clean(cursor.getString(albumCol)) ?: "未知专辑"
                    val albumId = cursor.getLong(albumIdCol)
                    result += songMediaItem(cursor.getLong(idCol), title, artist, album, albumId)
                }
            }
        }
        return result.firstOrNull()
    }

    private fun queryAlbums(
        context: Context,
        offset: Int,
        limit: Int,
    ): ImmutableList<MediaItem> {
        val sortOrder = "${MediaStore.Audio.Albums.ALBUM} COLLATE NOCASE ASC LIMIT $limit OFFSET $offset"
        val result = ArrayList<MediaItem>(limit)
        runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI,
                arrayOf(
                    MediaStore.Audio.Albums._ID,
                    MediaStore.Audio.Albums.ALBUM,
                    MediaStore.Audio.Albums.ARTIST,
                ),
                null,
                null,
                sortOrder,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Albums._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Albums.ALBUM)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Albums.ARTIST)

                while (cursor.moveToNext()) {
                    val albumId = cursor.getLong(idCol)
                    val name = clean(cursor.getString(nameCol)) ?: "未知专辑"
                    val artist = clean(cursor.getString(artistCol)) ?: "未知艺术家"
                    result += albumFolderItem(albumId, name, artist)
                }
            }
        }
        return ImmutableList.copyOf(result)
    }

    private fun queryArtists(
        context: Context,
        offset: Int,
        limit: Int,
    ): ImmutableList<MediaItem> {
        // MediaStore.Audio.Artists 在 API 29+ 有独立 URI，但为了兼容 API 26
        // 从 Audio.Media 查 distinct artist 更稳妥
        val sortOrder = "${MediaStore.Audio.Media.ARTIST} COLLATE NOCASE ASC LIMIT $limit OFFSET $offset"
        val result = ArrayList<MediaItem>(limit)
        runCatching {
            // DISTINCT 查询：用 URI 后缀 distinct=1（API 29+）或 selection group by
            val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL).buildUpon()
                    .appendQueryParameter("distinct", "true")
                    .build()
            } else {
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            }
            val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > 20000"
            // GROUP BY 1 在 ContentResolver 里不支持，用 distinct=true 去重
            val projection = arrayOf(MediaStore.Audio.Media.ARTIST)
            context.contentResolver.query(
                uri,
                projection,
                selection,
                null,
                sortOrder,
            )?.use { cursor ->
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                while (cursor.moveToNext()) {
                    val name = clean(cursor.getString(artistCol)) ?: "未知艺术家"
                    result += artistFolderItem(name)
                }
            }
        }
        return ImmutableList.copyOf(result)
    }

    // ---- MediaItem 构造 ----

    private fun songMediaItem(
        id: Long,
        title: String,
        artist: String,
        album: String,
        albumId: Long,
    ): MediaItem {
        val uri = ContentUris.withAppendedId(collection, id).toString()
        return MediaItem.Builder()
            .setMediaId(id.toString())
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setAlbumTitle(album)
                    .setAlbumArtist(artist)
                    .setArtworkUri(albumArtUri(albumId))
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
                    .build()
            )
            .build()
    }

    private fun browsableItem(id: String, title: String, mediaType: Int): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(mediaType)
                    .build()
            )
            .build()

    private fun albumFolderItem(albumId: Long, name: String, artist: String): MediaItem =
        MediaItem.Builder()
            .setMediaId("albums/$albumId")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(name)
                    .setArtist(artist)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_ALBUM)
                    .build()
            )
            .build()

    private fun artistFolderItem(name: String): MediaItem =
        MediaItem.Builder()
            .setMediaId("artists/$name")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(name)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_ARTIST)
                    .build()
            )
            .build()

    /** 根目录自身也是一条 browsable MediaItem */
    private fun rootItem(id: String = ""): MediaItem =
        if (id.isEmpty()) {
            MediaItem.Builder()
                .setMediaId("")
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle("MuMusic 曲库")
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                        .build()
                )
                .build()
        } else {
            ROOT_ITEMS.first { it.mediaId == id }
        }

    private fun clean(raw: String?): String? {
        val v = raw?.trim()
        if (v.isNullOrEmpty() || v == "<unknown>") return null
        return v
    }

    /** 获取根目录 children（给 onGetLibraryRoot 用） */
    fun getRoot(): ImmutableList<MediaItem> = ROOT_ITEMS
}
