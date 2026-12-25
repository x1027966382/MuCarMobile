package com.mucar.player.data

import com.mucar.player.data.online.PluginCatalog
import com.mucar.player.data.online.PluginStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** MusicFree 目录能力宽容解析：榜单/推荐/详情/评论/导入。 */
class PluginCatalogTest {

    private val meta = PluginStore.Meta(
        id = "p1", name = "测试插件", version = "1", author = "",
        description = "", content = "x", sources = listOf("mf:测试插件"),
    )

    @Test
    fun topListsGrouped() {
        val groups = PluginCatalog.parseTopLists(
            meta,
            """[{"title":"官方榜","data":[{"id":"1","title":"热歌榜","coverImg":"http://a/x.jpg"}]},
                {"title":"特色榜","data":[{"id":"2","title":"新歌榜"}]}]""",
        )
        assertEquals(2, groups.size)
        assertEquals("官方榜", groups[0].title)
        assertEquals("热歌榜", groups[0].entries[0].title)
        assertEquals("https://a/x.jpg", groups[0].entries[0].coverUrl)
        assertEquals(PluginCatalog.Kind.TOPLIST, groups[0].entries[0].kind)
        assertEquals("p1", groups[0].entries[0].pluginId)
    }

    @Test
    fun topListsFlatAndGarbage() {
        val groups = PluginCatalog.parseTopLists(
            meta, """[{"id":"1","title":"榜A"},{"id":"2"}]""",
        )
        assertEquals(1, groups.size)
        assertEquals(1, groups[0].entries.size)
        assertTrue(PluginCatalog.parseTopLists(meta, "not json").isEmpty())
        assertTrue(PluginCatalog.parseTopLists(meta, "null").isEmpty())
    }

    @Test
    fun recommendTagsPinnedAndGroups() {
        val groups = PluginCatalog.parseRecommendTags(
            """{"pinned":[{"id":"hot","title":"热门"}],
                "data":[{"title":"语种","data":[{"id":"cn","title":"华语"}]}]}""",
        )
        assertEquals(2, groups.size)
        assertEquals("热门", groups[0].tags[0].title)
        assertEquals("华语", groups[1].tags[0].title)
        assertTrue(groups[1].tags[0].itemJson.contains("cn"))
    }

    @Test
    fun entriesWithIsEnd() {
        val (entries, isEnd) = PluginCatalog.parseEntries(
            meta, PluginCatalog.Kind.PLAYLIST,
            """{"isEnd":false,"data":[{"id":"9","title":"歌单A","author":"某人",
                "artwork":"https://a/c.jpg"}]}""",
        )
        assertEquals(1, entries.size)
        assertEquals("某人", entries[0].subtitle)
        assertFalse(isEnd)
    }

    @Test
    fun detailSongsAndInfo() {
        val detail = PluginCatalog.parseDetail(
            meta, PluginCatalog.Kind.ALBUM,
            """{"isEnd":true,
                "albumItem":{"title":"专辑A","artist":"歌手A","description":"简介"},
                "musicList":[{"id":"s1","title":"歌一","artist":"歌手A",
                    "album":"专辑A","duration":200,"artwork":"https://a/1.jpg"},
                    {"id":"s2","title":"歌二","artist":"歌手A","duration":180000}]}""",
        )
        assertEquals("专辑A", detail.title)
        assertEquals("歌手A", detail.subtitle)
        assertEquals("简介", detail.description)
        assertEquals(2, detail.songs.size)
        assertEquals(200_000L, detail.songs[0].durationMs)
        assertEquals(180_000L, detail.songs[1].durationMs)
        assertEquals("p1", detail.songs[0].mfScriptId)
        assertTrue(detail.songs[0].mfItemJson.contains("s1"))
        assertTrue(detail.isEnd)
    }

    @Test
    fun detailArtistAlbumList() {
        val detail = PluginCatalog.parseDetail(
            meta, PluginCatalog.Kind.ARTIST,
            """{"isEnd":false,"albumList":[{"id":"a1","title":"专辑一"}]}""",
        )
        assertEquals(1, detail.entries.size)
        assertEquals(PluginCatalog.Kind.ALBUM, detail.entries[0].kind)
        assertFalse(detail.isEnd)
    }

    @Test
    fun commentsParse() {
        val page = PluginCatalog.parseComments(
            meta,
            """{"isEnd":false,"data":[
                {"id":"c1","nickName":"小明","avatar":"http://a/u.jpg",
                 "comment":"好听","like":42,"createAt":1700000000},
                {"id":"c2","nickname":"小红","content":"顶","likeCount":3,
                 "createAt":1700000000000},
                {"id":"c3","nickName":"路人","comment":""}]}""",
        )
        assertEquals(2, page.comments.size)
        assertEquals("小明", page.comments[0].nick)
        assertEquals(42, page.comments[0].likeCount)
        assertEquals(1700000000L, page.comments[0].timeSec)
        assertEquals(1700000000L, page.comments[1].timeSec)
        assertEquals("测试插件", page.comments[0].platform)
        assertFalse(page.isEnd)
    }

    @Test
    fun importMusicAndPlaylist() {
        val one = PluginCatalog.parseImportedMusic(
            meta,
            """{"id":"m1","title":"导入歌","artist":"歌手","duration":210}""",
        )
        assertNotNull(one)
        assertEquals("导入歌", one!!.title)
        assertEquals("p1", one.mfScriptId)
        assertNull(PluginCatalog.parseImportedMusic(meta, "{}"))
        assertNull(PluginCatalog.parseImportedMusic(meta, "junk"))

        val list = PluginCatalog.parseImportedPlaylist(
            meta,
            """[{"id":"m1","title":"一","artist":"A"},
                {"id":"m2","title":"二","artist":"B"}]""",
        )
        assertEquals(2, list.size)
        val wrapped = PluginCatalog.parseImportedPlaylist(
            meta, """{"musicList":[{"id":"m3","title":"三","artist":"C"}]}""",
        )
        assertEquals(1, wrapped.size)
    }

    @Test
    fun legacyAliasActionsFromContent() {
        // hebijunge 等插件只导出官方旧名，存量 actions 新旧名都没有
        val legacy = meta.copy(
            id = "legacy1", sha256 = "s1",
            content = "module.exports={importMusicSheet:async()=>[]," +
                "getMusicSheetInfo:async()=>({})," +
                "getRecommendSheetTags:async()=>({})," +
                "getRecommendSheetsByTag:async()=>({})}",
            actions = listOf("search", "musicUrl"),
        )
        assertTrue(PluginCatalog.hasAction(legacy, "importPlaylist"))
        assertTrue(PluginCatalog.hasAction(legacy, "getPlaylistInfo"))
        assertTrue(PluginCatalog.hasAction(legacy, "getRecommendPlaylistTags"))
        assertTrue(PluginCatalog.hasAction(legacy, "getRecommendPlaylistsByTag"))
        assertFalse(PluginCatalog.hasAction(meta, "importPlaylist"))
        assertTrue(PluginCatalog.hasAction(legacy, "search"))
    }

    @Test
    fun qqDissPageParseAndId() {
        // QQ 插件分页某页被过滤不足 100 就停（929 首只回 298），
        // 宿主补拉解析须产出插件同格式条目供原插件取链
        val url = "https://i2.y.qq.com/n3/other/pages/details/playlist.html" +
            "?platform=11&id=1238406065&ADTAG=wxfshare"
        assertEquals("1238406065", PluginCatalog.qqDissId(url))
        assertNull(PluginCatalog.qqDissId("https://music.163.com/playlist?id=1"))
        val (total, items) = PluginCatalog.parseQqDissPage(
            """{"req":{"data":{"dirinfo":{"songnum":929},"songlist":[
                {"mid":"m1","name":"歌一","interval":200,
                 "singer":[{"name":"甲"},{"name":"乙"}],
                 "album":{"mid":"alb1","name":"专辑"},
                 "file":{"media_mid":"mm1","size_128mp3":100,"size_flac":900},
                 "pay":{"pay_play":0},"mv":{"vid":""}},
                {"mid":"","name":"无mid跳过"}]}}}""",
        )
        assertEquals(929, total)
        assertEquals(1, items.length())
        val item = items.getJSONObject(0)
        assertEquals("qq_m1", item.getString("id"))
        assertEquals("甲、乙", item.getString("artist"))
        assertEquals("mm1", item.getJSONObject("_src")
            .getJSONObject("qq").getString("mediaMid"))
        assertEquals(900L, item.getJSONObject("qualities")
            .getJSONObject("flac").getLong("size"))
        // 补拉条目可走 resultOf 成为可播放结果
        val songs = PluginCatalog.parseImportedPlaylist(meta, items.toString())
        assertEquals(1, songs.size)
        assertEquals("歌一", songs[0].title)
    }
}
