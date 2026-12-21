package com.mucar.player.data.online

import com.mucar.player.data.Song

/**
 * 3.4.18：歌手 / 专辑 信息模型。
 *
 * 星海等第三方音源脚本只声明 musicUrl/lyric/pic，不提供歌手/专辑能力，
 * 因此歌手信息、专辑信息、专辑歌曲列表由宿主直接请求各平台公开接口实现，
 * 走与在线补全一致的「可插拔来源 + 并发 + 熔断 + 缓存」链路。
 */

/** 歌手信息 */
data class ArtistInfo(
    /** 平台来源 id（qq / ne / kg / kw） */
    val source: String,
    /** 平台歌手 id（QQ singermid / 网易 artistId 等） */
    val artistId: String,
    /** 歌手名 */
    val name: String,
    /** 歌手头像 URL */
    val picUrl: String? = null,
    /** 简介 */
    val description: String? = null,
    /** 歌曲数（平台返回，0 表示未提供） */
    val songCount: Int = 0,
    /** 专辑数（平台返回，0 表示未提供） */
    val albumCount: Int = 0,
    /** 命中的曲目 id（用于关联，0 表示无） */
    val songId: Long = 0L,
)

/** 专辑信息 */
data class AlbumInfo(
    /** 平台来源 id */
    val source: String,
    /** 平台专辑 id（QQ albummid / 网易 albumId 等） */
    val albumId: String,
    /** 专辑名 */
    val name: String,
    /** 专辑歌手 */
    val artist: String,
    /** 专辑封面 URL */
    val picUrl: String? = null,
    /** 发行时间（毫秒时间戳，0 表示未提供） */
    val publishTime: Long = 0L,
    /** 简介 */
    val description: String? = null,
    /** 专辑歌曲数（平台返回，0 表示未提供） */
    val songCount: Int = 0,
)

/** 专辑中的一首歌曲（用于补全专辑缺失歌曲） */
data class AlbumSong(
    /** 平台歌曲 id（QQ songid / 网易 songId），0 表示无 */
    val songId: Long = 0L,
    /** 平台歌曲 mid（QQ songmid），用于 musicUrl 解析 */
    val songmid: String = "",
    /** 歌名 */
    val title: String,
    /** 歌手 */
    val artist: String,
    /** 所属专辑 */
    val album: String = "",
    /** 时长（毫秒，0 表示未提供） */
    val durationMs: Long = 0L,
    /** 封面 URL */
    val picUrl: String? = null,
) {
    /** 转成本地 Song 形态（仅元数据，无本地文件 uri，供在线播放/补全用） */
    fun toSong(localId: Long = 0L): Song = Song(
        id = localId,
        uri = "",
        title = title,
        artist = artist,
        album = album,
        albumId = 0L,
        durationMs = durationMs,
    )
}
