package com.mucar.player.data.online

import com.mucar.player.data.Song

/**
 * 3.4.7：把 3.4.6 之前的 QQ音乐 / 网易云两套 Store 适配成 [OnlineSource]。
 *
 * 旧 Store 的搜索打分、主备端点熔断、限速、评论解析都保持原样，这里只做数据模型转换，
 * 不改动任何网络行为，避免回归。新增平台见 [KugouStore] / [KuwoStore]。
 */
object QqSource : OnlineSource {

    override val id: String = SourceIds.QQ
    override val label: String = "QQ音乐"
    override val priority: Int = 0

    override suspend fun search(
        song: Song,
        queryTitle: String?,
        queryArtist: String?,
    ): SourceOutcome {
        val out = runCatching {
            QqStore.search(song, queryTitle = queryTitle, queryArtist = queryArtist)
        }.getOrElse {
            return SourceOutcome(note = "QQ音乐请求异常", failed = true)
        }
        val failed = out.note.contains("网络不可达") ||
            out.note.contains("超时") ||
            out.note.contains("请求异常") ||
            out.note.contains("端点暂不可用")
        val h = out.hit ?: return SourceOutcome(note = out.note, failed = failed)
        return SourceOutcome(
            SourceHit(
                source = id,
                label = label,
                id = h.id.toString(),
                title = h.title,
                artist = h.artist,
                album = h.album,
                durationMs = h.durationMs,
                publishTime = if (h.publishTime > 0L) h.publishTime * 1000L else 0L,
                extra = h.mid,
                extra2 = h.albumMid.orEmpty(),
                artistId = h.singerMid,
                albumId = h.albumMid.orEmpty(),
                score = out.score,
            ),
            out.note,
            out.score,
            failed,
        )
    }

    override suspend fun lyric(hit: SourceHit): String? =
        QqStore.lyric(hit.id.toLongOrNull() ?: 0L, hit.extra)?.lrc

    override suspend fun cover(hit: SourceHit): String? = QqStore.coverUrl(hit.extra2)

    override suspend fun comments(hit: SourceHit, page: Int, pageSize: Int): QqStore.CommentPage? =
        QqStore.comments(hit.id.toLongOrNull() ?: 0L, page, pageSize)

    override suspend fun keywordSearch(keyword: String, page: Int, limit: Int): List<SourceHit> =
        runCatching { QqStore.keywordSearch(keyword, page, limit) }.getOrDefault(emptyList())

    override suspend fun artistInfo(artistId: String, name: String): ArtistInfo? =
        runCatching { QqStore.artistInfo(artistId, name) }.getOrNull()

    override suspend fun albumInfo(albumId: String, name: String, artist: String): AlbumInfo? =
        runCatching { QqStore.albumInfo(albumId, name, artist) }.getOrNull()

    override suspend fun albumSongs(albumId: String, name: String, artist: String): List<AlbumSong> =
        runCatching { QqStore.albumSongs(albumId, name, artist) }.getOrDefault(emptyList())
}

object NeteaseSource : OnlineSource {

    override val id: String = SourceIds.NETEASE
    override val label: String = "网易云"
    override val priority: Int = 1

    override suspend fun search(
        song: Song,
        queryTitle: String?,
        queryArtist: String?,
    ): SourceOutcome {
        val out = runCatching {
            NeteaseStore.search(song, queryTitle = queryTitle, queryArtist = queryArtist)
        }.getOrElse {
            return SourceOutcome(note = "网易云请求异常", failed = true)
        }
        val failed = out.note.contains("网络不可达") ||
            out.note.contains("超时") ||
            out.note.contains("请求异常")
        val h = out.hit ?: return SourceOutcome(note = out.note, failed = failed)
        return SourceOutcome(
            SourceHit(
                source = id,
                label = label,
                id = h.id.toString(),
                title = h.title,
                artist = h.artist,
                album = h.album,
                durationMs = h.durationMs,
                publishTime = h.publishTime,
                artistId = h.artistId,
                albumId = h.albumId,
                score = out.score,
            ),
            out.note,
            out.score,
            failed,
        )
    }

    override suspend fun lyric(hit: SourceHit): String? =
        NeteaseStore.lyric(hit.id.toLongOrNull() ?: 0L)?.lrc

    override suspend fun cover(hit: SourceHit): String? =
        NeteaseStore.coverUrl(hit.id.toLongOrNull() ?: 0L)

    override suspend fun comments(hit: SourceHit, page: Int, pageSize: Int): QqStore.CommentPage? =
        NeteaseStore.comments(hit.id.toLongOrNull() ?: 0L, page, pageSize)

    override suspend fun keywordSearch(keyword: String, page: Int, limit: Int): List<SourceHit> =
        runCatching { NeteaseStore.keywordSearch(keyword, page, limit) }.getOrDefault(emptyList())

    override suspend fun artistInfo(artistId: String, name: String): ArtistInfo? =
        runCatching { NeteaseStore.artistInfo(artistId, name) }.getOrNull()

    override suspend fun albumInfo(albumId: String, name: String, artist: String): AlbumInfo? =
        runCatching { NeteaseStore.albumInfo(albumId, name, artist) }.getOrNull()

    override suspend fun albumSongs(albumId: String, name: String, artist: String): List<AlbumSong> =
        runCatching { NeteaseStore.albumSongs(albumId, name, artist) }.getOrDefault(emptyList())
}
