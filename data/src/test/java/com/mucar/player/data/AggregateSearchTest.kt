package com.mucar.player.data

import com.mucar.player.data.online.OnlineSearch
import com.mucar.player.data.online.SourceHit
import org.junit.Assert.assertEquals
import org.junit.Test

/** 1.4.11 聚合搜索：分组防误合并 + 平台标签聚合。 */
class AggregateSearchTest {

    private fun result(
        alternates: List<OnlineSearch.Candidate> = emptyList(),
    ) = OnlineSearch.Result(
        source = "qq", sourceLabel = "QQ音乐", songId = "123", songmid = "mid-123",
        title = "晴天", artist = "周杰伦", album = "叶惠美", durationMs = 269_000,
        coverUrl = null, alternates = alternates,
    )

    private fun hit(
        source: String, id: String, durationMs: Long,
        title: String = "晴天", artist: String = "周杰伦",
    ) = SourceHit(
        source = source, label = source, id = id, title = title,
        artist = artist, durationMs = durationMs,
    )

    @Test
    fun groupHitsMergesSameVersionAcrossPlatforms() {
        val groups = OnlineSearch.groupHits(
            listOf(
                hit("qq", "1", 269_000),
                hit("ne", "2", 270_000),
                hit("kg", "3", 265_000),
                hit("kw", "4", 269_500),
            ),
        )
        assertEquals(1, groups.size)
        assertEquals(listOf("qq", "ne", "kg", "kw"), groups[0].map { it.source })
    }

    @Test
    fun groupHitsSplitsDifferentVersionsByDuration() {
        // Live 版时长差 31s：另起一组，不能和录音室版合并竞速
        val groups = OnlineSearch.groupHits(
            listOf(
                hit("qq", "1", 269_000),
                hit("ne", "2", 300_000),
                hit("kg", "3", 268_000),
                hit("kw", "4", 301_000),
            ),
        )
        assertEquals(2, groups.size)
        assertEquals(listOf("qq", "kg"), groups[0].map { it.source })
        assertEquals(listOf("ne", "kw"), groups[1].map { it.source })
    }

    @Test
    fun groupHitsUnknownDurationJoinsFirstGroup() {
        val groups = OnlineSearch.groupHits(
            listOf(
                hit("qq", "1", 269_000),
                hit("ne", "2", 320_000),
                hit("kg", "3", 0),
            ),
        )
        assertEquals(2, groups.size)
        assertEquals(listOf("qq", "kg"), groups[0].map { it.source })
        assertEquals(listOf("ne"), groups[1].map { it.source })
        // 主候选未知时长时，后续已知时长候选并入该组（无从比较）
        val unknownPrimary = OnlineSearch.groupHits(
            listOf(hit("qq", "1", 0), hit("ne", "2", 269_000)),
        )
        assertEquals(1, unknownPrimary.size)
    }

    @Test
    fun groupHitsKeepsDifferentSongsApart() {
        val groups = OnlineSearch.groupHits(
            listOf(
                hit("qq", "1", 269_000),
                hit("ne", "2", 269_000, title = "稻香"),
                hit("kg", "3", 269_000, artist = "翻唱歌手"),
            ),
        )
        assertEquals(3, groups.size)
    }

    @Test
    fun groupHitsMergesArtistSeparatorVariants() {
        // 各平台歌手写法差异：顿号/斜杠/feat. 都取第一位歌手后合并
        val groups = OnlineSearch.groupHits(
            listOf(
                hit("qq", "1", 269_000, artist = "周杰伦、费玉清"),
                hit("ne", "2", 270_000, artist = "周杰伦/费玉清"),
                hit("kg", "3", 268_000, artist = "周杰伦 feat. 费玉清"),
                hit("kw", "4", 269_500, artist = "周杰伦 & 费玉清"),
            ),
        )
        assertEquals(1, groups.size)
        assertEquals(4, groups[0].size)
    }

    @Test
    fun groupHitsMergesTitleBracketSuffixVariants() {
        val groups = OnlineSearch.groupHits(
            listOf(
                hit("qq", "1", 269_000, title = "晴天"),
                hit("ne", "2", 270_000, title = "晴天 (Live)"),
                hit("kg", "3", 268_000, title = "晴天【Hi-Res】"),
            ),
        )
        assertEquals(1, groups.size)
        assertEquals(3, groups[0].size)
    }

    @Test
    fun groupHitsKeepsDifferentArtistsApart() {
        // 第一位歌手不同不合并，哪怕歌名相同、时长接近
        val groups = OnlineSearch.groupHits(
            listOf(
                hit("qq", "1", 269_000, artist = "周杰伦、费玉清"),
                hit("ne", "2", 269_000, artist = "费玉清、周杰伦"),
                hit("kg", "3", 269_000, artist = "翻唱歌手 feat. 周杰伦"),
            ),
        )
        assertEquals(3, groups.size)
    }

    @Test
    fun platformLabelsDedupesAndKeepsOrder() {
        val r = result(
            alternates = listOf(
                OnlineSearch.Candidate("ne", "a", "", 269_000),
                OnlineSearch.Candidate("kg", "b", "h", 269_000),
                OnlineSearch.Candidate("ne", "c", "", 269_000),
            ),
        )
        assertEquals(
            listOf("QQ音乐", "网易云", "酷狗音乐"),
            r.platformLabels(),
        )
        assertEquals(listOf("QQ音乐"), result().platformLabels())
    }
}
