package com.mucar.player.data.subsonic

import com.mucar.player.data.AppLog
import com.mucar.player.data.Prefs
import com.mucar.player.data.SecretBox
import com.mucar.player.data.Song
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

private const val TAG = "Subsonic"
private const val API_VERSION = "1.16.1"
private const val CLIENT_NAME = "MuCar"

private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

private fun md5(s: String): String {
    val bytes = MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
    val sb = StringBuilder()
    for (b in bytes) sb.append(String.format("%02x", b))
    return sb.toString()
}

private fun randomSalt(): String {
    val chars = "abcdefghijklmnopqrstuvwxyz0123456789"
    val rnd = java.security.SecureRandom()
    val sb = StringBuilder()
    repeat(16) { sb.append(chars[rnd.nextInt(chars.length)]) }
    return sb.toString()
}

/**
 * Navidrome / Subsonic API 直连（零额外依赖，org.json + HttpURLConnection）。
 *
 * 为什么换掉 WebDAV：WebDAV 依赖 NAS 端开启 WebDAV 服务、Basic 认证、PROPFIND，
 * 群晖/威联通/Alist 的实现差异大、经常连不上。Navidrome 是专为音乐设计的 Docker 服务，
 * 提供标准 Subsonic API：JSON 响应、token 鉴权、stream 直链天生支持 HTTP Range → seek 稳。
 *
 * 鉴权：Subsonic token = MD5(password + salt)，salt 随机。密码不出现在 URL。
 * stream URL 生成时固化一组 salt/token（Subsonic 只校验 token 与 salt 匹配，与请求次数无关），
 * Media3 直接拿它发带 Range 的 GET，无需注入请求头。
 *
 * 浏览层级（path 自包含，便于面包屑与返回）：
 *   "" / "/"                  根：全部歌曲分页（顶部有分类入口）
 *   "albums"                  所有专辑
 *   "artists"                 所有艺术家
 *   "artist/{id}/{name}"      某艺术家的专辑
 *   "album/{id}/{name}"       某专辑的曲目（点曲目=整专辑队列从该首播放）
 *   "playlists"               服务端歌单列表（含 Navidrome 智能歌单）
 *   "playlist/{id}/{name}"    某歌单的曲目
 *   "starred"                 服务端收藏（getStarred2 的歌曲）
 *   "random"                  随机歌曲（getRandomSongs，每次进入重新抽）
 */
data class SubsonicServer(
    val id: Long,
    val name: String,
    val baseUrl: String,       // 形如 http://192.168.1.5:4533
    val username: String,
    val password: String,
    val enabled: Boolean = true,
    /** true=直接取原始无损文件（不转码）；false=回退 320k MP3 省流量 */
    val lossless: Boolean = true,
) {
    /** 每次请求生成新 salt/token，密码不落 URL */
    fun authQuery(): String {
        val salt = randomSalt()
        val token = md5(password + salt)
        return "u=${enc(username)}&t=$token&s=$salt&v=$API_VERSION&c=$CLIENT_NAME&f=json"
    }

    /** 密码绝不进日志：toString 只露非敏感字段。 */
    override fun toString(): String =
        "SubsonicServer(id=$id, name=$name, baseUrl=$baseUrl, username=$username, " +
            "enabled=$enabled, lossless=$lossless)"
}

/** 浏览条目：artist / album / song / allartists（入口） */
data class SubsonicEntry(
    val name: String,
    val id: String,
    val kind: String,          // allartists | artist | album | song
    val isDir: Boolean,
    val subTitle: String = "", // 歌曲=歌手；专辑=艺术家；艺术家=专辑数
    val durationMs: Long = 0,
    val songCount: Int = 0,
    /** getCoverArt 的 id（服务端 coverArt 字段），空=无封面 */
    val coverArt: String = "",
)

/** 连接测试结果：是否连通 + 延迟(ms) + 可读说明 */
data class SubsonicPing(val ok: Boolean, val latencyMs: Long, val message: String)

/**
 * 分页浏览结果。用绝对 offset 定位（不是页号），这样自适应每页大小变化时也不会跳曲/漏曲：
 * 下一页 = offset + 实际返回的 pageSize，上一页 = offset - 上次 pageSize。
 */
data class SubsonicBrowsePage(
    val entries: List<SubsonicEntry>,
    val offset: Int,
    val pageSize: Int,
    val hasMore: Boolean,
    val error: String,
)

/**
 * 服务器列表的落盘序列化（纯逻辑，加解密注入，可单测）。
 *
 * 密码只以 [SecretBox] 密文存 `passwordEnc` 字段，`password` 明文字段不再写入；
 * 读到旧版明文 `password` 时照常可用，并标记 [Decoded.hasLegacyPlaintext]，
 * 由 [SubsonicStore.load] 立即回写一次完成迁移、明文消失。
 * 备份导出不带任何密码字段（见 BackupCore），恢复出的 `password:""` 在此读为空密码。
 */
internal object SubsonicServerJson {

    data class Decoded(
        val servers: List<SubsonicServer>,
        /** 任一服务器仍带旧明文 password 字段（非空），需要回写迁移。 */
        val hasLegacyPlaintext: Boolean,
    )

    /**
     * 序列化；任一非空密码加密失败（encrypt 返回空串）时返回 null，
     * 调用方不得落盘——宁可保留旧数据，也不能把密码抹掉或退回明文。
     */
    fun encode(
        list: List<SubsonicServer>,
        encrypt: (String) -> String,
    ): String? {
        val arr = JSONArray()
        for (s in list) {
            val enc = encrypt(s.password)
            if (s.password.isNotEmpty() && enc.isEmpty()) return null
            arr.put(JSONObject().apply {
                put("id", s.id); put("name", s.name); put("baseUrl", s.baseUrl)
                put("username", s.username); put("passwordEnc", enc)
                put("enabled", s.enabled); put("lossless", s.lossless)
            })
        }
        return arr.toString()
    }

    fun decode(raw: String, decrypt: (String) -> String): Decoded {
        val arr = JSONArray(raw)
        var legacy = false
        val servers = (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val plain = o.optString("password")
            if (plain.isNotEmpty()) legacy = true
            // 密文优先；密文解不出（密钥丢失等）时退回旧明文，避免无谓丢密码
            val password = decrypt(o.optString("passwordEnc")).ifEmpty { plain }
            SubsonicServer(
                id = o.getLong("id"),
                name = o.getString("name"),
                baseUrl = o.getString("baseUrl"),
                username = o.optString("username"),
                password = password,
                enabled = o.optBoolean("enabled", true),
                lossless = o.optBoolean("lossless", true),
            )
        }
        return Decoded(servers, legacy)
    }
}

object SubsonicStore {
    private const val PREF = "subsonic_servers"

    fun load(): List<SubsonicServer> {
        val raw = Prefs.rawString(PREF) ?: return emptyList()
        val decoded = runCatching {
            SubsonicServerJson.decode(raw, SecretBox::decrypt)
        }.getOrNull() ?: return emptyList()
        if (decoded.hasLegacyPlaintext) {
            // 一次性迁移回写：save 不回调 load，无递归；迁移成功后明文消失，
            // 后续 load 不再回写。加密失败时 save 拒绝落盘（保留旧明文待下次重试，
            // 每次 load 只多一次廉价的加密尝试，不写盘）。
            save(decoded.servers)
        }
        return decoded.servers
    }

    fun save(list: List<SubsonicServer>) {
        val encoded = SubsonicServerJson.encode(list, SecretBox::encrypt)
        if (encoded == null) {
            AppLog.w(TAG, "服务器密码加密失败，未落盘（保留原数据）")
            return
        }
        Prefs.setRawString(PREF, encoded)
    }

    fun upsert(server: SubsonicServer) {
        val list = load().toMutableList()
        val idx = list.indexOfFirst { it.id == server.id }
        if (idx >= 0) list[idx] = server else list.add(server)
        save(list)
    }

    fun remove(id: Long) = save(load().filterNot { it.id == id })

    fun enabledServers(): List<SubsonicServer> = load().filter { it.enabled }

    fun byId(id: Long): SubsonicServer? = load().firstOrNull { it.id == id }
}

object SubsonicClient {

    // 域名→IPv6 字面量的短 TTL 缓存：避免每首歌重复 DNS 解析，动态 IPv6 变化后最多 30s 自动生效
    private data class CachedBase(val value: String, val at: Long)
    private val baseCache = java.util.concurrent.ConcurrentHashMap<String, CachedBase>()
    private const val BASE_TTL = 30_000L

    // 全库曲目缓存：browse 与播放共用，避免公网重复请求；TTL 5 分钟
    private var songsCache: Pair<Long, Pair<Long, List<Song>>>? = null

    /**
     * 根目录「全部歌曲」分页的自适应页大小：网络快就往 200 涨、慢就往 50 缩，
     * 按上一次请求耗时调参。放在服务端维度，换服务器互不影响。
     */
    @Volatile
    private var adaptivePageSize = 100

    /** 根据单次 search3 往返耗时调整页大小（50~200，步进 25）。手动固定页大小时不调整。 */
    private fun tunePageSize(latencyMs: Long, gotCount: Int, requested: Int) {
        if (Prefs.subsonicPageSize > 0) return
        val next = when {
            latencyMs > 4_000L -> adaptivePageSize - 25
            latencyMs > 2_000L -> adaptivePageSize - 10
            latencyMs < 600L && gotCount >= requested -> adaptivePageSize + 25
            latencyMs < 1_200L && gotCount >= requested -> adaptivePageSize + 10
            else -> adaptivePageSize
        }
        adaptivePageSize = next.coerceIn(50, 200)
    }

    /**
     * 把 baseUrl 归一化成可直连形式：
     * - 域名且有 AAAA -> http://[IPv6]:port （绕开不通的 IPv4；HttpURLConnection 默认先试 IPv4 会超时）
     * - IPv6 字面量   -> 原样（规范化括号/端口）
     * - 纯 IPv4 / 无 AAAA -> 原样（兼容局域网 IPv4）
     * 不写死 IPv6，TTL 到期后重新解析，适配动态 IPv6。
     */
    private fun connectBase(base: String): String {
        val trimmed = base.trim().trimEnd('/')
        val now = System.currentTimeMillis()
        val cached = baseCache[trimmed]
        if (cached != null && now - cached.at < BASE_TTL) return cached.value
        val result = runCatching {
            val uri = URI(trimmed)
            val scheme = uri.scheme ?: return@runCatching trimmed
            val rawHost = uri.host ?: return@runCatching trimmed
            val port = if (uri.port > 0) uri.port else if (scheme.equals("https", true)) 443 else 80
            val host = rawHost.removePrefix("[").removeSuffix("]")
            if (host.contains(':')) return@runCatching "$scheme://[$host]:$port"
            val v6 = InetAddress.getAllByName(host)
                .firstOrNull { it is Inet6Address }?.hostAddress?.substringBefore('%')
                ?: return@runCatching trimmed
            AppLog.i(TAG, "AAAA $host -> [$v6]:$port")
            "$scheme://[$v6]:$port"
        }
        // 解析失败时不写缓存，下次请求立即重试（避免把一次 DNS/AAAA 抖动固化成 30s 不可用）
        if (result.isSuccess) {
            baseCache[trimmed] = CachedBase(result.getOrThrow(), now)
            return result.getOrThrow()
        }
        // 失败时清掉旧缓存，避免下一请求仍命中过期的不可用字面量
        baseCache.remove(trimmed)
        return trimmed
    }

    /** 连接测试：ping，测量往返延迟并写入诊断日志 */
    fun testConnection(server: SubsonicServer): SubsonicPing {
        val t0 = System.currentTimeMillis()
        return runCatching {
            request(server, "ping")
            val ms = System.currentTimeMillis() - t0
            AppLog.i(TAG, "连接测试 ${server.name}: 成功 延迟 ${ms}ms")
            SubsonicPing(true, ms, "连接成功 · 延迟 ${ms}ms")
        }.getOrElse {
            val ms = System.currentTimeMillis() - t0
            val reason = friendlyError(it)
            AppLog.w(TAG, "连接测试 ${server.name}: 失败 延迟 ${ms}ms $reason")
            SubsonicPing(false, ms, reason)
        }
    }

    /**
     * 浏览某层级。根目录按 page/pageSize 分页；其它层级维持原逻辑。
     * 网络失败返回带错误文案的空页（AppLog 记录原因）。
     */
    fun browse(
        server: SubsonicServer,
        path: String,
        offset: Int = 0,
        pageSize: Int = 0, // 0 = 用自适应页大小
    ): SubsonicBrowsePage = runCatching {
        val p = path.trim()
        val isRoot = p.isBlank() || p == "/"
        // 手动设了固定页大小就用固定值；否则用自适应页大小
        val manual = Prefs.subsonicPageSize
        val useSize = when {
            pageSize > 0 -> pageSize
            manual > 0 -> manual
            else -> adaptivePageSize
        }
        val rootPage = if (isRoot) browseSongPage(server, offset, useSize) else null
        val entries: List<SubsonicEntry> = when {
            isRoot -> rootPage?.entries.orEmpty()
            p == "albums" -> listAlbums(server)
            p == "artists" -> listArtists(server)
            p == "playlists" -> listPlaylists(server)
            p.startsWith("playlist/") -> {
                val id = p.split("/", limit = 3).getOrNull(1).orEmpty()
                listPlaylistSongs(server, id)
            }
            p == "starred" -> listStarred(server)
            p == "random" -> listRandom(server)
            p.startsWith("artist/") -> {
                val id = p.split("/", limit = 3).getOrNull(1).orEmpty()
                listArtistAlbums(server, id)
            }
            p.startsWith("album/") -> {
                val id = p.split("/", limit = 3).getOrNull(1).orEmpty()
                listAlbumSongs(server, id)
            }
            else -> emptyList()
        }
        SubsonicBrowsePage(
            entries = entries,
            offset = (rootPage?.offset ?: offset.coerceAtLeast(0)),
            pageSize = rootPage?.pageSize ?: entries.size,
            hasMore = if (isRoot) rootPage?.hasMore == true else false,
            error = if (isRoot) rootPage?.error.orEmpty() else "",
        )
    }.getOrElse {
        AppLog.w(TAG, "browse $path 失败: ${it.javaClass.simpleName} ${it.message}")
        SubsonicBrowsePage(emptyList(), offset.coerceAtLeast(0), adaptivePageSize, false, friendlyError(it))
    }

    /** 取某层级全部曲目，供整队列播放（专辑/歌单/收藏/随机）。 */
    fun songsForPath(server: SubsonicServer, path: String): List<Song> = runCatching {
        val p = path.trim()
        if (p.isBlank() || p == "/") return allSongs(server)
        when {
            p.startsWith("album/") -> {
                val id = p.split("/", limit = 3).getOrNull(1).orEmpty()
                val album = request(server, "getAlbum", "id=${enc(id)}").optJSONObject("album")
                    ?: return emptyList()
                songsFromArray(server, album.optJSONArray("song"), album.optString("name", ""))
            }
            p.startsWith("playlist/") -> {
                val id = p.split("/", limit = 3).getOrNull(1).orEmpty()
                val pl = request(server, "getPlaylist", "id=${enc(id)}").optJSONObject("playlist")
                    ?: return emptyList()
                // getPlaylist 的条目数组名是 entry（不是 song）
                songsFromArray(server, pl.optJSONArray("entry"), "")
            }
            p == "starred" -> songsFromArray(
                server,
                request(server, "getStarred2").optJSONObject("starred2")?.optJSONArray("song"),
                "",
            )
            // 随机页点歌走当前页条目秒开；走到这里说明条目缺失，重新抽一批兜底
            p == "random" -> songsFromArray(
                server,
                request(server, "getRandomSongs", "size=100").optJSONObject("randomSongs")?.optJSONArray("song"),
                "",
            )
            else -> emptyList()
        }
    }.getOrElse {
        AppLog.w(TAG, "songsForPath $path 失败: ${it.javaClass.simpleName}")
        emptyList()
    }

    /** browse 根：全部曲目扁平列表的一页（绝对 offset 定位，每页大小自适应） */
    private fun browseSongPage(server: SubsonicServer, offset: Int, pageSize: Int): SubsonicBrowsePage {
        val safeOffset = offset.coerceAtLeast(0)
        val safeSize = pageSize.coerceIn(20, 1000)
        val t0 = System.currentTimeMillis()
        val arr = fetchSongPage(server, safeOffset, safeSize)
        val latency = System.currentTimeMillis() - t0
        if (arr == null) {
            // 失败也收紧页大小，下次更容易成功
            tunePageSize(latency, 0, safeSize)
            return SubsonicBrowsePage(emptyList(), safeOffset, safeSize, false, "读取失败（offset=$safeOffset），请重试")
        }
        val entries = ArrayList<SubsonicEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val sid = o.optString("id")
            if (sid.isBlank()) continue
            entries += SubsonicEntry(
                name = o.optString("title", "未命名曲目"),
                id = sid,
                kind = "song",
                isDir = false,
                subTitle = o.optString("artist"),
                durationMs = o.optLong("duration", 0) * 1000L,
                coverArt = o.optString("coverArt"),
            )
        }
        tunePageSize(latency, entries.size, safeSize)
        return SubsonicBrowsePage(entries, safeOffset, safeSize, entries.size >= safeSize, "")
    }

    /**
     * 从 search3 响应取歌曲数组：Navidrome 返回 searchResult3，部分服务端/旧协议返回 searchResult2。
     * 两者都没有时返回 null（触发重试）。空数组是非 null（表示真的没有更多歌曲，不重试）。
     */
    private fun songArray(resp: JSONObject): JSONArray? =
        resp.optJSONObject("searchResult3")?.optJSONArray("song")
            ?: resp.optJSONObject("searchResult2")?.optJSONArray("song")

    /** 拉一页歌曲；Navidrome 冷缓存首轮会慢，失败自动重试一次（第二次通常秒回） */
    private fun fetchSongPage(server: SubsonicServer, offset: Int, pageSize: Int): JSONArray? {
        val extra = "query=&songCount=$pageSize&songOffset=$offset&albumCount=0&artistCount=0"
        for (attempt in 0 until 2) {
            val arr = runCatching { songArray(request(server, "search3", extra)) }.getOrNull()
            if (arr != null) return arr
            if (attempt == 0) AppLog.w(TAG, "分页 offset=$offset 首次失败，重试")
        }
        AppLog.w(TAG, "分页 offset=$offset 两次均失败")
        return null
    }

    /** 全库曲目：search3 空 query 并分页并发拉全部，失败降级逐专辑扫描 */
    fun allSongs(server: SubsonicServer, maxSongs: Int = 10_000, forceRefresh: Boolean = false): List<Song> = runCatching {
        val now = System.currentTimeMillis()
        val cache = songsCache
        if (!forceRefresh && cache != null && cache.first == server.id && now - cache.second.first < 300_000L) {
            return@runCatching cache.second.second
        }
        val pageSize = 500
        val batchSize = 4
        val pool = java.util.concurrent.Executors.newFixedThreadPool(batchSize)
        val songs = ArrayList<Song>()
        var failedPages = 0
        try {
            var offset = 0
            while (songs.size < maxSongs) {
                val batch = (0 until batchSize).map { offset + it * pageSize }.filter { it < maxSongs }
                if (batch.isEmpty()) break
                val futures = batch.map { off -> pool.submit<JSONArray?> { fetchSongPage(server, off, pageSize) } }
                var reachedEnd = false
                futures.forEach { f ->
                    // 已确认到底（某页不足 pageSize），取消同批剩余请求，避免空页冷缓存白等
                    if (reachedEnd) { f.cancel(true); return@forEach }
                    val arr = try { f.get() } catch (e: Exception) { null }
                    if (arr == null) { failedPages++; return@forEach }
                    if (arr.length() < pageSize) reachedEnd = true
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        if (o.optString("id").isBlank()) continue
                        songs.add(toSong(server, o, o.optString("album", "")))
                    }
                }
                if (reachedEnd || batch.size < batchSize) break
                offset += batchSize * pageSize
            }
        } finally {
            pool.shutdownNow()
        }
        val uniqueSongs = songs.distinctBy { it.id }
        // search3 网络失败（failedPages>0）时不再串行降级逐专辑扫描：几百次 getAlbum 串行会拖几十秒，
        // 且网络本来就不可用时大概率也会继续超时。直接返回已取到的结果（可能为空）。
        // 仅当 search3 返回了合法空结果（failedPages==0 且 songs 为空）时才保留逐专辑兜底（罕见且可接受）。
        if (uniqueSongs.isEmpty() && failedPages == 0) return@runCatching collectAllSongsLegacy(server, 200, maxSongs)
        if (failedPages > 0) AppLog.w(TAG, "全库拉取：$failedPages 页失败（已取到 ${uniqueSongs.size} 首，跳过逐专辑降级）")
        songsCache = server.id to (System.currentTimeMillis() to uniqueSongs)
        AppLog.i(TAG, "全库曲目 ${uniqueSongs.size} 首（search3 并发，已去重）")
        uniqueSongs
    }.getOrElse {
        AppLog.w(TAG, "allSongs 失败: ${it.javaClass.simpleName} ${it.message}")
        emptyList()
    }

    /**
     * search3 真查询：歌曲 + 专辑 + 艺术家条目（浏览器内搜索用）。
     * query 走 enc 编码；日志只记长度不记原文，避免把用户搜索词落盘。
     */
    fun searchEntries(server: SubsonicServer, query: String): List<SubsonicEntry> = runCatching {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val extra = "query=${enc(q)}&songCount=100&songOffset=0&albumCount=20&albumOffset=0&artistCount=20&artistOffset=0"
        val resp = request(server, "search3", extra)
        val root = resp.optJSONObject("searchResult3") ?: resp.optJSONObject("searchResult2")
            ?: return emptyList()
        val out = ArrayList<SubsonicEntry>()
        out += songEntries(root.optJSONArray("song"))
        val albums = root.optJSONArray("album")
        if (albums != null) for (i in 0 until albums.length()) {
            val o = albums.optJSONObject(i) ?: continue
            val id = o.optString("id"); if (id.isBlank()) continue
            out += SubsonicEntry(
                name = o.optString("name", "未命名专辑"), id = id, kind = "album", isDir = true,
                subTitle = listOf(o.optString("artist").takeIf { it.isNotBlank() }, "专辑")
                    .filterNotNull().joinToString(" · "),
                songCount = o.optInt("songCount", 0), coverArt = o.optString("coverArt"),
            )
        }
        val artists = root.optJSONArray("artist")
        if (artists != null) for (i in 0 until artists.length()) {
            val o = artists.optJSONObject(i) ?: continue
            val id = o.optString("id"); if (id.isBlank()) continue
            out += SubsonicEntry(
                name = o.optString("name", "未命名艺术家"), id = id, kind = "artist", isDir = true,
                subTitle = "艺术家", coverArt = o.optString("coverArt"),
            )
        }
        AppLog.i(TAG, "search3 qLen=${q.length} 结果=${out.size}")
        out
    }.getOrElse {
        AppLog.w(TAG, "searchEntries 失败: ${it.javaClass.simpleName}")
        throw it
    }

    /** search3 只取歌曲（全局搜索并入用），失败返回空不抛。 */
    fun searchSongs(server: SubsonicServer, query: String, limit: Int = 50): List<Song> = runCatching {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val extra = "query=${enc(q)}&songCount=$limit&songOffset=0&albumCount=0&artistCount=0"
        val resp = request(server, "search3", extra)
        songsFromArray(server, songArray(resp), "")
    }.getOrElse {
        AppLog.w(TAG, "searchSongs 失败: ${it.javaClass.simpleName}")
        emptyList()
    }

    /** 全库曲目（并入曲库用）：优先 search3 一次拉全，失败降级逐专辑扫描 */
    fun collectAllSongs(server: SubsonicServer, maxAlbums: Int = 200, maxSongs: Int = 10_000): List<Song> =
        allSongs(server, maxSongs)

    /** 降级：分页拉所有专辑，再取每张专辑的曲目 */
    private fun collectAllSongsLegacy(server: SubsonicServer, maxAlbums: Int, maxSongs: Int): List<Song> = runCatching {
        val songs = ArrayList<Song>()
        val size = 500
        var offset = 0
        while (songs.size < maxSongs && offset < maxAlbums) {
            val resp = request(server, "getAlbumList2", "type=alphabeticalByName&size=$size&offset=$offset")
            val arr = resp.optJSONObject("albumList2")?.optJSONArray("album") ?: break
            if (arr.length() == 0) break
            for (i in 0 until arr.length()) {
                val alb = arr.getJSONObject(i)
                val albId = alb.optString("id")
                if (albId.isBlank()) continue
                val detail = request(server, "getAlbum", "id=${enc(albId)}").optJSONObject("album")
                    ?: continue
                val tracks = detail.optJSONArray("song") ?: continue
                val albName = detail.optString("name", alb.optString("name", ""))
                for (j in 0 until tracks.length()) {
                    songs.add(toSong(server, tracks.getJSONObject(j), albName))
                    if (songs.size >= maxSongs) break
                }
                if (songs.size >= maxSongs) break
            }
            offset += arr.length()
        }
        songs.distinctBy { it.id }
    }.getOrElse {
        AppLog.w(TAG, "collectAllSongsLegacy 失败: ${it.javaClass.simpleName} ${it.message}")
        emptyList()
    }

    /** 按 Subsonic 原始歌曲 id 找播放队列位置，避免分页局部 index 错位 */
    fun findSongIndex(songs: List<Song>, songId: String): Int =
        songs.indexOfFirst { it.path.substringAfterLast('/') == songId }

    /**
     * 把浏览页的 song 条目转成可播放 Song（秒开用）。
     * path 里带 Subsonic 原始 songId，findSongIndex 才能在全库里定位到同一首。
     */
    fun songFromEntry(server: SubsonicServer, e: SubsonicEntry): Song = Song(
        id = stableId(server.id, e.id),
        uri = streamUrl(server, e.id),
        title = e.name,
        artist = e.subTitle,
        album = "",
        albumId = server.id,
        durationMs = e.durationMs,
        path = "subsonic://${server.id}/${e.id}",
        coverUrl = e.coverArt.takeIf { it.isNotBlank() }?.let { coverUrl(server, it) },
    )

    /**
     * 音频流直链（带鉴权参数，Media3 原生 Range seek）。
     *
     * Navidrome 的 stream.view 在不带 format/maxBitRate 时返回**原始无损文件**
     * （FLAC/APE/WAV 原样），因此 lossless=true 直接用它即无损。
     * lossless=false 才显式请求 320k MP3，用于省流量/兼容不支持的设备。
     */
    fun streamUrl(server: SubsonicServer, songId: String): String {
        val q = if (server.lossless) "" else "&format=mp3&maxBitRate=320"
        return "${connectBase(server.baseUrl)}/rest/stream.view?${server.authQuery()}&id=${enc(songId)}$q"
    }

    /**
     * 播放回写 scrobble：submission=false 报「正在播」，true 报「已播完/过半」计入播放计数
     * （驱动 Navidrome 智能歌单与 Last.fm/ListenBrainz）。time 为开始播放的 epoch 毫秒。
     * 失败只记日志不抛，绝不影响播放。日志不带 token/URL。
     */
    fun scrobble(server: SubsonicServer, songId: String, submission: Boolean, timeMs: Long) {
        runCatching {
            request(server, "scrobble", "id=${enc(songId)}&submission=$submission&time=$timeMs")
            AppLog.i(TAG, "scrobble submission=$submission ok")
        }.onFailure {
            AppLog.w(TAG, "scrobble submission=$submission 失败: ${it.javaClass.simpleName}")
        }
    }

    fun coverUrl(server: SubsonicServer, coverId: String): String =
        "${connectBase(server.baseUrl)}/rest/getCoverArt.view?${server.authQuery()}&id=${enc(coverId)}&size=300"

    // ---------- 内部 ----------

    private fun songsFromArray(server: SubsonicServer, arr: JSONArray?, albumName: String): List<Song> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            if (o.optString("id").isBlank()) null else toSong(server, o, albumName)
        }
    }

    private fun songEntries(arr: JSONArray?): List<SubsonicEntry> {
        if (arr == null) return emptyList()
        val out = ArrayList<SubsonicEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            out += SubsonicEntry(
                name = o.optString("title", "未命名曲目"),
                id = id,
                kind = "song",
                isDir = false,
                subTitle = o.optString("artist", ""),
                durationMs = o.optLong("duration", 0) * 1000L,
                coverArt = o.optString("coverArt"),
            )
        }
        return out
    }

    private fun listAlbums(server: SubsonicServer): List<SubsonicEntry> {
        val out = ArrayList<SubsonicEntry>()
        var offset = 0
        while (offset < 2000) {
            val resp = request(server, "getAlbumList2", "type=alphabeticalByName&size=500&offset=$offset")
            val arr = resp.optJSONObject("albumList2")?.optJSONArray("album") ?: break
            if (arr.length() == 0) break
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isBlank()) continue
                out += SubsonicEntry(
                    name = o.optString("name", "未命名专辑"),
                    id = id,
                    kind = "album",
                    isDir = true,
                    subTitle = listOf(
                        o.optString("artist").takeIf { it.isNotBlank() },
                        "${o.optInt("songCount", 0)} 首",
                    ).filterNotNull().joinToString(" · "),
                    songCount = o.optInt("songCount", 0),
                    coverArt = o.optString("coverArt"),
                )
            }
            offset += arr.length()
            if (arr.length() < 500) break
        }
        return out
    }

    private fun listPlaylists(server: SubsonicServer): List<SubsonicEntry> {
        val arr = request(server, "getPlaylists").optJSONObject("playlists")?.optJSONArray("playlist")
            ?: return emptyList()
        val out = ArrayList<SubsonicEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            out += SubsonicEntry(
                name = o.optString("name", "未命名歌单"),
                id = id,
                kind = "playlist",
                isDir = true,
                subTitle = "${o.optInt("songCount", 0)} 首",
                songCount = o.optInt("songCount", 0),
                coverArt = o.optString("coverArt"),
            )
        }
        return out
    }

    private fun listPlaylistSongs(server: SubsonicServer, playlistId: String): List<SubsonicEntry> {
        val pl = request(server, "getPlaylist", "id=${enc(playlistId)}").optJSONObject("playlist")
            ?: return emptyList()
        return songEntries(pl.optJSONArray("entry"))
    }

    private fun listStarred(server: SubsonicServer): List<SubsonicEntry> =
        songEntries(request(server, "getStarred2").optJSONObject("starred2")?.optJSONArray("song"))

    private fun listRandom(server: SubsonicServer): List<SubsonicEntry> =
        songEntries(request(server, "getRandomSongs", "size=100").optJSONObject("randomSongs")?.optJSONArray("song"))

    private fun browseRoot(server: SubsonicServer): List<SubsonicEntry> {
        val out = ArrayList<SubsonicEntry>()
        out += SubsonicEntry("所有艺术家", "", "allartists", true, "按艺术家浏览专辑")
        val resp = request(server, "getAlbumList2", "type=alphabeticalByName&size=120&offset=0")
        val arr = resp.optJSONObject("albumList2")?.optJSONArray("album") ?: return out
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.optString("id")
            if (id.isBlank()) continue
            out += SubsonicEntry(
                name = o.optString("name", "未命名专辑"),
                id = id,
                kind = "album",
                isDir = true,
                subTitle = o.optString("artist", ""),
                songCount = o.optInt("songCount", 0),
                coverArt = o.optString("coverArt"),
            )
        }
        return out
    }

    private fun listArtists(server: SubsonicServer): List<SubsonicEntry> {
        val resp = request(server, "getArtists")
        val indexes = resp.optJSONObject("artists")?.optJSONArray("index") ?: return emptyList()
        val out = ArrayList<SubsonicEntry>()
        for (i in 0 until indexes.length()) {
            val artists = indexes.optJSONObject(i)?.optJSONArray("artist") ?: continue
            for (j in 0 until artists.length()) {
                val o = artists.getJSONObject(j)
                val id = o.optString("id")
                if (id.isBlank()) continue
                out += SubsonicEntry(
                    name = o.optString("name", "未命名艺术家"),
                    id = id,
                    kind = "artist",
                    isDir = true,
                    subTitle = "${o.optInt("albumCount", 0)} 张专辑",
                    coverArt = o.optString("coverArt"),
                )
            }
        }
        return out.sortedBy { it.name.lowercase() }
    }

    private fun listArtistAlbums(server: SubsonicServer, artistId: String): List<SubsonicEntry> {
        val resp = request(server, "getArtist", "id=${enc(artistId)}")
        val arr = resp.optJSONObject("artist")?.optJSONArray("album") ?: return emptyList()
        val out = ArrayList<SubsonicEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.optString("id")
            if (id.isBlank()) continue
            out += SubsonicEntry(
                name = o.optString("name", "未命名专辑"),
                id = id,
                kind = "album",
                isDir = true,
                subTitle = listOf(o.optString("year").takeIf { it.isNotBlank() }, "${o.optInt("songCount", 0)} 首")
                    .filterNotNull().joinToString(" · "),
                songCount = o.optInt("songCount", 0),
                coverArt = o.optString("coverArt"),
            )
        }
        return out
    }

    private fun listAlbumSongs(server: SubsonicServer, albumId: String): List<SubsonicEntry> {
        val resp = request(server, "getAlbum", "id=${enc(albumId)}")
        val album = resp.optJSONObject("album") ?: return emptyList()
        val arr = album.optJSONArray("song") ?: return emptyList()
        val out = ArrayList<SubsonicEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.optString("id")
            if (id.isBlank()) continue
            out += SubsonicEntry(
                name = o.optString("title", "未命名曲目"),
                id = id,
                kind = "song",
                isDir = false,
                subTitle = o.optString("artist", ""),
                durationMs = o.optLong("duration", 0) * 1000L,
                coverArt = o.optString("coverArt"),
            )
        }
        return out
    }

    private fun toSong(server: SubsonicServer, o: JSONObject, albumName: String): Song = Song(
        id = stableId(server.id, o.optString("id")),
        uri = streamUrl(server, o.optString("id")),
        title = o.optString("title", "未命名曲目"),
        artist = o.optString("artist").ifBlank { o.optString("albumArtist").ifBlank { server.name } },
        album = albumName.ifBlank { o.optString("album", "") },
        albumId = server.id,
        durationMs = o.optLong("duration", 0) * 1000L,
        path = "subsonic://${server.id}/${o.optString("id")}",
        coverUrl = o.optString("coverArt").takeIf { it.isNotBlank() }?.let { coverUrl(server, it) },
    )

    /** 稳定负数 id，避开 MediaStore 正 id（Subsonic 与 WebDAV 用不同区段） */
    fun stableId(serverId: Long, sid: String): Long {
        val h = ("sub::$serverId::" + sid).hashCode().toLong()
        return -(2_000_000_000L + (h * 31L + serverId).let { if (it < 0) -it else it } % 2_000_000_000L)
    }

    private fun request(server: SubsonicServer, method: String, extra: String = ""): JSONObject {
        val primary = connectBase(server.baseUrl)
        // 归一化地址（IPv6 字面量等）连不上时，回退到用户原始输入再试一次
        val original = server.baseUrl.trim().trimEnd('/')
        val fallback = if (primary != original) original else null
        val candidates = listOfNotNull(primary, fallback)
        var lastCode = -1
        var lastText = ""
        for ((i, base) in candidates.withIndex()) {
            val q = server.authQuery()
            val url = "$base/rest/$method.view?$q${if (extra.isNotBlank()) "&$extra" else ""}"
            val conn = runCatching { URL(url).openConnection() as HttpURLConnection }.getOrNull() ?: continue
            try {
                conn.requestMethod = "GET"
                conn.connectTimeout = 20_000
                conn.readTimeout = 45_000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("Accept", "application/json")
                conn.setRequestProperty("User-Agent", "$CLIENT_NAME/1.4")
                val started = System.currentTimeMillis()
                val code = conn.responseCode
                lastCode = code
                lastText = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                AppLog.i(TAG, "$method base=${i + 1} ${System.currentTimeMillis() - started}ms HTTP $code")
                if (code in 200..299) {
                    conn.disconnect()
                    val resp = JSONObject(lastText).optJSONObject("subsonic-response")
                        ?: throw IllegalStateException("响应格式错误（可能不是 Navidrome/Subsonic）")
                    if (resp.optString("status") != "ok") {
                        val msg = resp.optJSONObject("error")?.optString("message").takeUnless { it.isNullOrBlank() }
                            ?: "服务器返回失败"
                        throw IllegalStateException(msg)
                    }
                    return resp
                }
            } catch (e: Throwable) {
                if (i == candidates.lastIndex) throw e
                AppLog.w(TAG, "$method base=${i + 1} 失败: ${e.javaClass.simpleName} ${e.message}，尝试回退")
            } finally {
                runCatching { conn.disconnect() }
            }
        }
        throw IllegalStateException("HTTP $lastCode")
    }

    private fun friendlyError(t: Throwable): String = when (t) {
        is java.net.UnknownHostException -> "无法解析地址，检查服务器 IP/域名"
        is java.net.ConnectException -> "连接被拒绝，检查端口（Navidrome 默认 4533）与防火墙"
        is java.net.SocketTimeoutException -> {
            val m = t.message.orEmpty()
            if (m.contains("Read", ignoreCase = true)) "读取超时（服务器响应慢）：$m"
            else "连接超时（网络/端口/路由）：$m"
        }
        is javax.net.ssl.SSLException -> "HTTPS 证书问题，建议先用 http 测试"
        is IllegalStateException -> t.message ?: "服务器返回错误"
        else -> "${t.javaClass.simpleName}: ${t.message ?: ""}"
    }

}

/** scrobble 上报判定（纯逻辑可单测）：过半或播完才计一次播放。 */
object ScrobbleLogic {
    fun shouldSubmit(positionMs: Long, durationMs: Long, ended: Boolean): Boolean {
        if (durationMs <= 0L) return false
        if (ended) return positionMs >= durationMs / 2 || positionMs >= durationMs - 5_000L
        return positionMs * 2 >= durationMs
    }

    /** 解析 subsonic://{serverId}/{songId}，非 Navidrome 曲目返回 null。 */
    fun parsePath(path: String): Pair<Long, String>? {
        if (!path.startsWith("subsonic://")) return null
        val rest = path.removePrefix("subsonic://")
        val serverId = rest.substringBefore('/').toLongOrNull() ?: return null
        val songId = rest.substringAfter('/', "")
        if (songId.isBlank()) return null
        return serverId to songId
    }
}
