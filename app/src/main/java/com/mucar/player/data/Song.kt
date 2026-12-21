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
