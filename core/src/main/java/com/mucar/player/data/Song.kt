package com.mucar.player.data

data class Song(
    val id: Long,
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumId: Long,
    val durationMs: Long,
    val path: String = "",
    val dateAdded: Long = 0L,
    /** 服务端封面直链（Navidrome getCoverArt，带鉴权参数；禁止进日志）。本地/在线曲目为空。 */
    val coverUrl: String? = null,
)

data class AlbumGroup(
    val albumId: Long,
    val name: String,
    val artist: String,
    val songs: List<Song>,
) {
    val coverSong: Song get() = songs.first()
}

data class ArtistGroup(
    val name: String,
    val songs: List<Song>,
    val albumCount: Int,
)
