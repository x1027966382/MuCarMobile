package com.mucar.player.data.online

import com.mucar.player.data.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * MusicFree 插件目录类能力：榜单 / 推荐歌单 / 专辑·歌手·歌单详情 /
 * 评论 / 导入单曲·歌单 / 搜索专辑·歌手·歌单。
 *
 * 协议形状按 MusicFree 插件约定宽容解析（字段名多别名、数组或
 * {isEnd,data/musicList} 两种包裹都认），单个插件失败只返回空，
 * 不影响其它插件与播放主路径。解析器均为纯函数，可单测；
 * item 原始 JSON 全程保留，详情/取链时原样回传插件。
 */
object PluginCatalog {

    private const val TAG = "插件目录"
    private const val CALL_TIMEOUT_MS = 20_000L

    enum class Kind { TOPLIST, PLAYLIST, ALBUM, ARTIST }

    /** 目录条目（榜单/歌单/专辑/歌手），itemJson 回传插件取详情。 */
    data class Entry(
        val kind: Kind,
        val pluginId: String,
        val pluginName: String,
        val id: String,
        val title: String,
        val subtitle: String = "",
        val coverUrl: String? = null,
        val description: String = "",
        val itemJson: String = "",
    )

    data class Group(val title: String, val entries: List<Entry>)

    /** 推荐歌单标签，itemJson 回传 getRecommendPlaylistsByTag。 */
    data class Tag(val id: String, val title: String, val itemJson: String = "")

    data class TagGroup(val title: String, val tags: List<Tag>)

    /**
     * 详情页数据：歌曲列表（榜单/歌单/专辑/歌手作品）与子条目
     * （歌手专辑列表等）二选一或并存，isEnd 表示没有下一页。
     */
    data class Detail(
        val title: String = "",
        val subtitle: String = "",
        val coverUrl: String? = null,
        val description: String = "",
        val songs: List<OnlineSearch.Result> = emptyList(),
        val entries: List<Entry> = emptyList(),
        val isEnd: Boolean = true,
    )

    data class CommentPage(
        val comments: List<QqStore.CommentItem> = emptyList(),
        val isEnd: Boolean = true,
    )

    /**
     * 官方旧名别名（新名 -> 旧名）：hebijunge 等插件只导出旧名，
     * 宿主 bootstrap 调用时回退旧名（见 MusicFreeHost）。
     */
    private val ACTION_ALIASES = mapOf(
        "importPlaylist" to "importMusicSheet",
        "getPlaylistInfo" to "getMusicSheetInfo",
        "getRecommendPlaylistTags" to "getRecommendSheetTags",
        "getRecommendPlaylistsByTag" to "getRecommendSheetsByTag",
    )

    // 存量插件 actions 是别名支持前导入时记录的，新旧名都不在里面；
    // 导出键名在插件源码里是字面量（混淆也不改导出键），按内容
    // 兜底识别，免得用户重导入全部插件。结果按 id+sha 缓存。
    private val aliasScanCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    internal fun hasAction(meta: PluginStore.Meta, action: String): Boolean {
        if (action in meta.actions) return true
        val alias = ACTION_ALIASES[action] ?: return false
        val key = meta.id + "|" + meta.sha256 + "|" + action
        return aliasScanCache.getOrPut(key) {
            alias in meta.content || action in meta.content
        }
    }

    /** 启用且声明了 [action] 的插件（按优先级）。 */
    fun pluginsWith(action: String): List<PluginStore.Meta> =
        if (!com.mucar.player.data.Prefs.pluginEnabled) emptyList()
        else PluginStore.usablePlugins().filter {
            hasAction(it, action) &&
                it.sources.any { key -> key !in it.disabledPlatforms }
        }

    fun pluginById(id: String): PluginStore.Meta? =
        PluginStore.usablePlugins().firstOrNull { it.id == id }

    // ---------- 纯解析 ----------

    private fun JSONObject.str(vararg keys: String): String =
        keys.firstNotNullOfOrNull { k ->
            opt(k)?.takeIf { it !== JSONObject.NULL }?.toString()
                ?.takeIf { it.isNotBlank() }
        }.orEmpty()

    private fun coverOf(o: JSONObject): String? =
        o.str("artwork", "coverImg", "cover", "picUrl", "avatar", "img")
            .replace("http://", "https://")
            .takeIf { it.startsWith("http") }

    private fun entryOf(meta: PluginStore.Meta, kind: Kind, o: JSONObject): Entry? {
        val title = o.str("title", "name")
        if (title.isBlank()) return null
        val subtitle = o.str("artist", "singer", "author", "creator", "description")
        return Entry(
            kind = kind,
            pluginId = meta.id,
            pluginName = meta.name,
            id = o.str("id"),
            title = title,
            subtitle = subtitle,
            coverUrl = coverOf(o),
            description = o.str("description", "desc"),
            itemJson = o.toString(),
        )
    }

    private fun dataArray(text: String, vararg keys: String): JSONArray {
        val t = text.trim()
        if (t.startsWith("[")) return runCatching { JSONArray(t) }.getOrDefault(JSONArray())
        val o = runCatching { JSONObject(t) }.getOrNull() ?: return JSONArray()
        for (k in keys) o.optJSONArray(k)?.let { return it }
        return JSONArray()
    }

    private fun isEndOf(text: String, itemCount: Int): Boolean {
        val o = runCatching { JSONObject(text.trim()) }.getOrNull() ?: return true
        if (o.has("isEnd")) return o.optBoolean("isEnd", true)
        return itemCount == 0
    }

    /** getTopLists：分组数组 [{title,data:[榜单...]}]，也兼容平铺数组。 */
    fun parseTopLists(meta: PluginStore.Meta, text: String): List<Group> {
        val arr = dataArray(text, "data")
        val groups = mutableListOf<Group>()
        val flat = mutableListOf<Entry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val inner = o.optJSONArray("data")
            if (inner != null) {
                val entries = (0 until inner.length()).mapNotNull { j ->
                    inner.optJSONObject(j)?.let { entryOf(meta, Kind.TOPLIST, it) }
                }
                if (entries.isNotEmpty()) {
                    groups += Group(o.str("title", "name").ifBlank { meta.name }, entries)
                }
            } else {
                entryOf(meta, Kind.TOPLIST, o)?.let { flat += it }
            }
        }
        if (flat.isNotEmpty()) groups.add(0, Group(meta.name, flat))
        return groups
    }

    /** getRecommendPlaylistTags：{pinned:[标签], data:[{title,data:[标签]}]}。 */
    fun parseRecommendTags(text: String): List<TagGroup> {
        val o = runCatching { JSONObject(text.trim()) }.getOrNull()
            ?: return emptyList()
        fun tagsOf(arr: JSONArray?): List<Tag> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val t = arr.optJSONObject(i) ?: return@mapNotNull null
                val title = t.str("title", "name")
                if (title.isBlank()) null
                else Tag(t.str("id"), title, t.toString())
            }
        }
        val groups = mutableListOf<TagGroup>()
        tagsOf(o.optJSONArray("pinned")).takeIf { it.isNotEmpty() }
            ?.let { groups += TagGroup("常用", it) }
        val data = o.optJSONArray("data")
        if (data != null) {
            for (i in 0 until data.length()) {
                val g = data.optJSONObject(i) ?: continue
                val tags = tagsOf(g.optJSONArray("data"))
                if (tags.isNotEmpty()) {
                    groups += TagGroup(g.str("title", "name").ifBlank { "分类" }, tags)
                }
            }
        }
        return groups
    }

    /** 推荐歌单 / 搜索专辑·歌手·歌单：{isEnd,data:[条目]} 或数组。 */
    fun parseEntries(
        meta: PluginStore.Meta,
        kind: Kind,
        text: String,
    ): Pair<List<Entry>, Boolean> {
        val arr = dataArray(text, "data", "musicList")
        val entries = (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { entryOf(meta, kind, it) }
        }
        return entries to isEndOf(text, entries.size)
    }

    /** 单个 musicItem → 可播放的搜索结果（原始 item JSON 保留）。 */
    fun resultOf(meta: PluginStore.Meta, item: JSONObject): OnlineSearch.Result? {
        val hit = MusicFreeHost.parseHits(JSONArray().put(item).toString())
            .firstOrNull() ?: return null
        return OnlineSearch.Result(
            source = "mf:" + meta.id,
            sourceLabel = meta.name,
            songId = hit.id,
            songmid = "",
            title = hit.title,
            artist = hit.artist,
            album = hit.album,
            durationMs = hit.durationMs,
            coverUrl = hit.coverUrl,
            artistId = item.str("artistId"),
            albumId = item.str("albumId"),
            mfScriptId = meta.id,
            mfItemJson = hit.itemJson,
        )
    }

    private fun songsOf(meta: PluginStore.Meta, arr: JSONArray?): List<OnlineSearch.Result> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { resultOf(meta, it) }
        }
    }

    /**
     * 详情解析（榜单/歌单/专辑/歌手作品共用）：
     * {isEnd, musicList, albumList?, sheetList?, albumItem/artistItem/
     * sheetItem/topListItem}，也兼容直接数组（按歌曲列表）。
     */
    fun parseDetail(meta: PluginStore.Meta, kind: Kind, text: String): Detail {
        val t = text.trim()
        if (t.startsWith("[")) {
            val songs = songsOf(meta, runCatching { JSONArray(t) }.getOrNull())
            return Detail(songs = songs, isEnd = true)
        }
        val o = runCatching { JSONObject(t) }.getOrNull() ?: return Detail()
        val info = o.optJSONObject("albumItem") ?: o.optJSONObject("artistItem")
            ?: o.optJSONObject("sheetItem") ?: o.optJSONObject("topListItem")
            ?: o.optJSONObject("playlistItem")
        val songs = songsOf(meta, o.optJSONArray("musicList") ?: o.optJSONArray("data"))
        val entries = mutableListOf<Entry>()
        o.optJSONArray("albumList")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { entryOf(meta, Kind.ALBUM, it) }
                    ?.let { entries += it }
            }
        }
        o.optJSONArray("sheetList")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { entryOf(meta, Kind.PLAYLIST, it) }
                    ?.let { entries += it }
            }
        }
        return Detail(
            title = info?.str("title", "name").orEmpty(),
            subtitle = info?.str("artist", "singer", "author", "creator").orEmpty(),
            coverUrl = info?.let { coverOf(it) },
            description = info?.str("description", "desc").orEmpty(),
            songs = songs,
            entries = entries,
            isEnd = isEndOf(text, songs.size + entries.size),
        )
    }

    /** getMusicComments：{isEnd,data:[{id,nickName,avatar,comment,like,createAt}]}。 */
    fun parseComments(meta: PluginStore.Meta, text: String): CommentPage {
        val arr = dataArray(text, "data", "comments")
        val out = mutableListOf<QqStore.CommentItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val content = o.str("comment", "content", "text")
            if (content.isBlank()) continue
            val rawTime = o.optLong("createAt", o.optLong("time", 0L))
            val timeSec = when {
                rawTime <= 0 -> 0L
                rawTime > 10_000_000_000L -> rawTime / 1000
                else -> rawTime
            }
            val reply = o.optJSONObject("reply") ?: o.optJSONObject("replied")
            out += QqStore.CommentItem(
                id = o.str("id").ifBlank { "mf-$i" },
                nick = o.str("nickName", "nickname", "name", "userName")
                    .ifBlank { "匿名" },
                avatarUrl = coverOf(o),
                content = content,
                likeCount = o.optInt("like", o.optInt("likeCount", 0)),
                timeSec = timeSec,
                isHot = o.optBoolean("isHot", false),
                replyTo = reply?.str("nickName", "nickname", "name")
                    ?.takeIf { it.isNotBlank() },
                platform = meta.name,
            )
        }
        return CommentPage(out, isEndOf(text, out.size))
    }

    /** importMusicItem 返回单个 musicItem 对象。 */
    fun parseImportedMusic(meta: PluginStore.Meta, text: String): OnlineSearch.Result? {
        val o = runCatching { JSONObject(text.trim()) }.getOrNull() ?: return null
        // 个别插件包一层 {data:{...}}
        val item = o.optJSONObject("data") ?: o
        return resultOf(meta, item)
    }

    /** importPlaylist 返回 musicItem 数组（或 {musicList:[...]}）。 */
    fun parseImportedPlaylist(
        meta: PluginStore.Meta,
        text: String,
    ): List<OnlineSearch.Result> {
        val arr = dataArray(text, "musicList", "data")
        return songsOf(meta, arr)
    }

    // ---------- 插件调用 ----------

    private suspend fun call(
        meta: PluginStore.Meta,
        method: String,
        args: JSONArray,
    ): String? {
        val raw = withTimeoutOrNull(CALL_TIMEOUT_MS) {
            runCatching { MusicFreeHost.callPlugin(meta, method, args) }.getOrNull()
        }
        val text = raw?.text
        if (text == null) {
            AppLog.w(TAG, "$method 失败 ${meta.name}: ${raw?.note ?: "超时"}")
        }
        return text
    }

    private fun itemArg(itemJson: String): JSONObject =
        runCatching { JSONObject(itemJson) }.getOrDefault(JSONObject())

    suspend fun topLists(meta: PluginStore.Meta): List<Group> =
        call(meta, "getTopLists", JSONArray())
            ?.let { parseTopLists(meta, it) } ?: emptyList()

    suspend fun topListDetail(
        meta: PluginStore.Meta,
        entry: Entry,
        page: Int = 1,
    ): Detail = call(
        meta, "getTopListDetail",
        JSONArray().put(itemArg(entry.itemJson)).put(page),
    )?.let { parseDetail(meta, Kind.TOPLIST, it) } ?: Detail()

    suspend fun recommendTags(meta: PluginStore.Meta): List<TagGroup> =
        call(meta, "getRecommendPlaylistTags", JSONArray())
            ?.let { parseRecommendTags(it) } ?: emptyList()

    suspend fun recommendPlaylists(
        meta: PluginStore.Meta,
        tag: Tag,
        page: Int = 1,
    ): Pair<List<Entry>, Boolean> = call(
        meta, "getRecommendPlaylistsByTag",
        JSONArray().put(itemArg(tag.itemJson)).put(page),
    )?.let { parseEntries(meta, Kind.PLAYLIST, it) } ?: (emptyList<Entry>() to true)

    suspend fun albumInfo(
        meta: PluginStore.Meta,
        entry: Entry,
        page: Int = 1,
    ): Detail = call(
        meta, "getAlbumInfo",
        JSONArray().put(itemArg(entry.itemJson)).put(page),
    )?.let { parseDetail(meta, Kind.ALBUM, it) } ?: Detail()

    /** 歌手作品：type=music 歌曲 / album 专辑。 */
    suspend fun artistWorks(
        meta: PluginStore.Meta,
        entry: Entry,
        page: Int = 1,
        type: String = "music",
    ): Detail = call(
        meta, "getArtistWorks",
        JSONArray().put(itemArg(entry.itemJson)).put(page).put(type),
    )?.let { parseDetail(meta, Kind.ARTIST, it) } ?: Detail()

    suspend fun playlistInfo(
        meta: PluginStore.Meta,
        entry: Entry,
        page: Int = 1,
    ): Detail = call(
        meta, "getPlaylistInfo",
        JSONArray().put(itemArg(entry.itemJson)).put(page),
    )?.let { parseDetail(meta, Kind.PLAYLIST, it) } ?: Detail()

    /** 按条目类型分发详情调用。 */
    suspend fun detail(meta: PluginStore.Meta, entry: Entry, page: Int = 1): Detail =
        when (entry.kind) {
            Kind.TOPLIST -> topListDetail(meta, entry, page)
            Kind.PLAYLIST -> playlistInfo(meta, entry, page)
            Kind.ALBUM -> albumInfo(meta, entry, page)
            Kind.ARTIST -> artistWorks(meta, entry, page)
        }

    /**
     * 搜索专辑/歌手/歌单（type=album/artist/sheet）：所有声明 search
     * 的插件并发，结果合并（条目自带插件归属，详情回原插件）。
     */
    suspend fun searchEntries(
        keyword: String,
        type: String,
        page: Int = 1,
    ): List<Entry> {
        if (keyword.isBlank()) return emptyList()
        val kind = when (type) {
            "album" -> Kind.ALBUM
            "artist" -> Kind.ARTIST
            else -> Kind.PLAYLIST
        }
        val plugins = pluginsWith("search")
        if (plugins.isEmpty()) return emptyList()
        return coroutineScope {
            plugins.map { meta ->
                async {
                    call(
                        meta, "search",
                        JSONArray().put(keyword).put(page).put(type),
                    )?.let { parseEntries(meta, kind, it).first }
                        ?: emptyList()
                }
            }.awaitAll().flatten()
        }
    }

    /** 插件评论：musicItem 原样回传，page 从 1 起。 */
    suspend fun comments(
        meta: PluginStore.Meta,
        itemJson: String,
        page: Int = 1,
    ): CommentPage = call(
        meta, "getMusicComments",
        JSONArray().put(itemArg(itemJson)).put(page),
    )?.let { parseComments(meta, it) } ?: CommentPage()

    /**
     * 导入候选插件排序：先按分享链接识别平台，对应平台插件优先，
     * 其余插件随后兜底（聚合插件常能跨平台解析）。
     */
    private fun importCandidates(
        action: String,
        recognized: PlaylistImportLink.Recognized?,
    ): List<PluginStore.Meta> =
        pluginsWith(action).sortedByDescending { meta ->
            PlaylistImportLink.pluginScore(
                meta.name, meta.sources, recognized?.pluginKeywords ?: emptyList(),
            )
        }

    /** 导入单曲：分享文本先抽链接/识别平台，再依次试插件，首个成功返回。 */
    suspend fun importMusic(text: String): OnlineSearch.Result? {
        val recognized = PlaylistImportLink.recognize(text)
        val url = recognized?.url ?: text.trim()
        for (meta in importCandidates("importMusicItem", recognized)) {
            val raw = call(meta, "importMusicItem", JSONArray().put(url))
                ?: continue
            parseImportedMusic(meta, raw)?.let { return it }
        }
        return null
    }

    /**
     * 导入收藏歌单：粘贴各平台分享链接/整段分享文本，抽链接并识别平台，
     * 对应平台插件优先调用 importPlaylist，首个非空返回。
     * QQ 歌单插件内部按 100 首/页拉取、某页被平台过滤不足 100 就误判
     * 末页停下（929 首实测只回 298），宿主再按官方接口分页补拉全量合并。
     */
    suspend fun importPlaylist(text: String): List<OnlineSearch.Result> {
        val recognized = PlaylistImportLink.recognize(text)
        val url = recognized?.url ?: text.trim()
        val candidates = importCandidates("importPlaylist", recognized)
        for (meta in candidates) {
            val raw = call(meta, "importPlaylist", JSONArray().put(url))
                ?: continue
            val songs = parseImportedPlaylist(meta, raw)
            if (songs.isNotEmpty()) return supplementQqPlaylist(meta, url, songs)
        }
        // 插件全失败时 QQ 链接仍可由宿主直拉（归属排第一的候选插件取链）
        val meta = candidates.firstOrNull() ?: return emptyList()
        return supplementQqPlaylist(meta, url, emptyList())
    }

    /** QQ 分享链接里的歌单 id（id=1238406065）；非 QQ 链接返回 null。 */
    internal fun qqDissId(url: String): String? {
        if ("y.qq.com" !in url.lowercase()) return null
        return Regex("""[?&]id=(\d+)""").find(url)?.groupValues?.get(1)
    }

    /**
     * 解析 QQ CgiGetDiss 一页响应：返回 (歌单总首数, 插件格式 musicItem 数组)。
     * 条目字段与 hebijunge QQ 插件返回一致（id=qq_<mid>、_src.qq.mid/
     * mediaMid 等），补拉的歌曲后续仍由原插件 getMediaSource 取链。
     */
    internal fun parseQqDissPage(text: String): Pair<Int, JSONArray> {
        val data = runCatching { JSONObject(text) }.getOrNull()
            ?.optJSONObject("req")?.optJSONObject("data")
            ?: return 0 to JSONArray()
        val total = data.optJSONObject("dirinfo")?.optInt("songnum", 0) ?: 0
        val list = data.optJSONArray("songlist") ?: return total to JSONArray()
        val out = JSONArray()
        for (i in 0 until list.length()) {
            val s = list.optJSONObject(i) ?: continue
            val mid = s.optString("mid")
            val title = s.optString("name").ifBlank { s.optString("title") }
            if (mid.isBlank() || title.isBlank()) continue
            val singers = s.optJSONArray("singer")
            val artist = (0 until (singers?.length() ?: 0)).mapNotNull { j ->
                singers?.optJSONObject(j)?.optString("name")?.takeIf { it.isNotBlank() }
            }.joinToString("、")
            val album = s.optJSONObject("album")
            val albumMid = album?.optString("mid").orEmpty()
            val file = s.optJSONObject("file")
            val item = JSONObject()
                .put("id", "qq_$mid")
                .put("platform", "qq")
                .put("title", title)
                .put("artist", artist)
                .put("album", album?.optString("name").orEmpty())
                .put("duration", s.optInt("interval", 0))
                .put(
                    "artwork",
                    if (albumMid.isBlank()) "" else
                        "https://y.gtimg.cn/music/photo_new/" +
                            "T002R800x800M000$albumMid.jpg",
                )
                .put(
                    "_src",
                    JSONObject().put(
                        "qq",
                        JSONObject()
                            .put("mid", mid)
                            .put("mediaMid", file?.optString("media_mid").orEmpty())
                            .put("vid", s.optJSONObject("mv")?.optString("vid").orEmpty())
                            .put("vip", s.optJSONObject("pay")?.optInt("pay_play", 0) ?: 0),
                    ),
                )
                .put("_srcOrder", JSONArray().put("qq"))
                .put("songmid", mid)
                .put("primaryKey", mid)
            val qualities = JSONObject()
            fun quality(key: String, size: Long) {
                if (size > 0) qualities.put(key, JSONObject().put("size", size))
            }
            quality("128k", file?.optLong("size_128mp3", 0L) ?: 0L)
            quality("320k", file?.optLong("size_320mp3", 0L) ?: 0L)
            quality("flac", file?.optLong("size_flac", 0L) ?: 0L)
            if (qualities.length() > 0) item.put("qualities", qualities)
            out.put(item)
        }
        return total to out
    }

    /**
     * QQ 歌单补拉全量：按 song_begin 每 100 首分页直到总首数（上限
     * 5000 首防失控），与插件结果按 mid 合并——插件条目优先保留
     * （字段更全），顺序以接口全量顺序为准。补拉失败/无增量时
     * 原样返回插件结果，不影响导入主路径。
     */
    private suspend fun supplementQqPlaylist(
        meta: PluginStore.Meta,
        url: String,
        pluginSongs: List<OnlineSearch.Result>,
    ): List<OnlineSearch.Result> {
        val dissId = qqDissId(url) ?: return pluginSongs
        val full = withContext(Dispatchers.IO) {
            val items = JSONArray()
            var total = Int.MAX_VALUE
            var begin = 0
            while (begin < total && begin < 5_000) {
                val body = JSONObject()
                    .put("comm", JSONObject().put("ct", "24").put("cv", "0"))
                    .put(
                        "req",
                        JSONObject()
                            .put("module", "music.srfDissInfo.DissInfo")
                            .put("method", "CgiGetDiss")
                            .put(
                                "param",
                                JSONObject()
                                    .put("disstid", dissId.toLongOrNull() ?: 0L)
                                    .put("dirid", 0)
                                    .put("tag", false)
                                    .put("song_begin", begin)
                                    .put("song_num", 100)
                                    .put("userinfo", false)
                                    .put("orderlist", false)
                                    .put("onlysonglist", true),
                            ),
                    )
                    .toString()
                val reqJson = JSONObject()
                    .put("url", "https://u.y.qq.com/cgi-bin/musicu.fcg")
                    .put(
                        "options",
                        JSONObject()
                            .put("method", "POST")
                            .put(
                                "headers",
                                JSONObject()
                                    .put("Content-Type", "application/json")
                                    .put("Referer", "https://y.qq.com/")
                                    .put(
                                        "User-Agent",
                                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64)",
                                    ),
                            )
                            .put("body", body)
                            .put("timeout", 10_000),
                    )
                    .toString()
                val resp = PluginStore.httpRequest(reqJson)
                if (resp.statusCode != 200) break
                val (pageTotal, pageItems) = parseQqDissPage(resp.body)
                if (pageTotal > 0) total = pageTotal
                if (pageItems.length() == 0) break
                for (i in 0 until pageItems.length()) items.put(pageItems.opt(i))
                begin += 100
            }
            items
        }
        if (full.length() <= pluginSongs.size) return pluginSongs
        val byMid = pluginSongs.associateBy { song ->
            song.mfItemJson.let { json ->
                runCatching { JSONObject(json).optString("songmid") }
                    .getOrDefault("")
                    .ifBlank { song.songId.removePrefix("qq_") }
            }
        }
        val merged = songsOf(meta, full).map { hostSong ->
            byMid[hostSong.songId.removePrefix("qq_")] ?: hostSong
        }
        AppLog.i(
            TAG,
            "QQ 歌单补拉：插件 ${pluginSongs.size} 首 -> 全量 ${merged.size} 首",
        )
        return merged.ifEmpty { pluginSongs }
    }
}
