package com.mucar.player.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * 备份核心纯逻辑（无 Android 依赖，可单测）：
 * 分类勾选导出、恢复预览、追加/替换合并。
 *
 * 安全红线：备份文件永不包含密钥/密码——
 * - 键名含 Enc/password/token/secret/auth 的设置键直接剔除；
 * - 插件 userVars 只保留变量名、值清空（里面可能填了音源密钥）；
 * - Navidrome 服务器只备份名称/地址/用户名，明文 password 与密文 passwordEnc
 *   都剥掉，恢复后需重填（追加恢复时当前已存密码保留，见 mergeServers）。
 *
 * 服务器实际存储在 mucar 文件的 subsonic_servers 键（SubsonicStore 经 Prefs 读写）；
 * 旧备份里也可能出现在同名独立文件下，恢复时统一折叠到 mucar 键。
 */
object BackupCore {

    const val VERSION = 2

    enum class Category(val id: String, val label: String, val detail: String) {
        Settings("settings", "设置与音效", "播放/歌词/外观/音效等设置（不含密钥）"),
        Playlists("playlists", "歌单", "自建歌单及曲目顺序"),
        FavoritesHistory("favorites", "收藏与播放记录", "收藏、播放次数、最近播放、搜索历史"),
        Plugins("plugins", "插件与订阅源", "MusicFree 插件与订阅源（变量值不备份）"),
        Servers("servers", "Navidrome 服务器", "名称/地址/用户名（密码不备份）"),
        OnlineCache("onlineCache", "在线匹配记录", "歌词/封面匹配缓存与手动关联歌词"),
    }

    enum class RestoreMode { Append, Replace }

    data class CategoryPreview(
        val category: Category,
        val itemCount: Int,
        val detail: String,
    )

    data class Preview(
        val version: Int,
        val exportedAt: String,
        val categories: List<CategoryPreview>,
    )

    /** 备份涉及的 SharedPreferences 文件名。 */
    val PREF_FILES = listOf(
        "mucar", "mucar_playlists", "mucar_artist_album_v1",
        "mucar_online_verified_v2", "subsonic_servers", "mumusic_manual_lyrics",
    )

    private val secretKeyRegex = Regex(
        "(?i)(enc$|password|passwd|token|secret|auth|api[_-]?key)",
    )

    /** 某文件某键归哪一类；null = 不备份（会话/设备相关/密钥）。 */
    fun categoryOf(file: String, key: String): Category? = when (file) {
        "mucar_playlists" -> when (key) {
            "playlists" -> Category.Playlists
            "playCounts", "recent", "playHistory" -> Category.FavoritesHistory
            else -> null
        }
        "mucar_artist_album_v1", "mucar_online_verified_v2",
        "mumusic_manual_lyrics" -> Category.OnlineCache
        "subsonic_servers" -> Category.Servers
        "mucar" -> when {
            // 服务器真实存储位置：mucar 文件的 subsonic_servers 键
            key == "subsonic_servers" -> Category.Servers
            secretKeyRegex.containsMatchIn(key) -> null
            key.contains("favorites") || key.contains("searchHistory") ->
                Category.FavoritesHistory
            key in setOf(
                "jsSources", "pluginSubscriptions", "pluginAutoUpdate",
                "jsSourceEnabled",
            ) -> Category.Plugins
            key.startsWith("lastSession") -> null
            key in setOf(
                "notifAsked", "downloadTreeUri", "downloadTreeName",
                "downloadQueueV1", "crossfadeDefaultV2",
                "webDavBackupUrl", "webDavBackupUser", "webDavBackupFile",
            ) -> null
            else -> Category.Settings
        }
        else -> null
    }

    /**
     * 从全部 prefs 快照（file -> JSONObject）按勾选分类过滤出备份 prefs，
     * 并剥掉密钥类内容。返回可直接放进备份 JSON 的 prefs 对象。
     */
    fun filterExport(
        allPrefs: JSONObject,
        selected: Set<Category>,
    ): JSONObject {
        val out = JSONObject()
        for (file in PREF_FILES) {
            val src = allPrefs.optJSONObject(file) ?: continue
            val dst = JSONObject()
            src.keys().forEach { key ->
                val cat = categoryOf(file, key) ?: return@forEach
                if (cat !in selected) return@forEach
                dst.put(key, sanitizeValue(file, key, src.get(key)))
            }
            if (dst.length() > 0) out.put(file, dst)
        }
        return out
    }

    /** 某 file/key 是否是 Navidrome 服务器列表（真实位置 + 旧备份的独立文件形状）。 */
    private fun isServersValue(file: String, key: String): Boolean =
        file == "subsonic_servers" || (file == "mucar" && key == "subsonic_servers")

    /** 剥密钥：插件 userVars 值清空、服务器 password/passwordEnc 剥掉。 */
    fun sanitizeValue(file: String, key: String, value: Any): Any {
        if (file == "mucar" && key == "jsSources" && value is String) {
            return runCatching {
                val arr = JSONArray(value)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val vars = o.optJSONObject("userVars") ?: continue
                    val cleared = JSONObject()
                    vars.keys().forEach { cleared.put(it, "") }
                    o.put("userVars", cleared)
                }
                arr.toString()
            }.getOrDefault(value)
        }
        if (isServersValue(file, key) && value is String) {
            return stripServerPasswords(value)
        }
        return value
    }

    /**
     * 服务器列表剥密码：password 置空（兼容旧版恢复读取）、passwordEnc 整字段删除。
     * 解析失败时返回空列表，绝不把可能含密码的原文带进备份/恢复结果。
     */
    fun stripServerPasswords(raw: String): String = runCatching {
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.apply {
                put("password", "")
                remove("passwordEnc")
            }
        }
        arr.toString()
    }.getOrDefault("[]")

    fun buildBackup(
        allPrefs: JSONObject,
        selected: Set<Category>,
        exportedAt: String,
    ): String {
        val root = JSONObject()
        root.put(
            "_meta", JSONObject()
                .put("version", VERSION)
                .put("app", "MuMusic")
                .put("exportedAt", exportedAt)
                .put("categories", JSONArray(selected.map { it.id })),
        )
        root.put("prefs", filterExport(allPrefs, selected))
        return root.toString()
    }

    /** 解析备份并生成恢复预览；格式不对/版本过高返回 null。兼容 v1（无 categories）。 */
    fun preview(json: String): Preview? = runCatching {
        val root = JSONObject(json)
        val meta = root.optJSONObject("_meta") ?: return null
        val version = meta.optInt("version", 0)
        if (version <= 0 || version > VERSION) return null
        val prefs = root.optJSONObject("prefs") ?: return null
        val cats = Category.entries.mapNotNull { cat ->
            val count = countCategory(prefs, cat)
            if (count == null) null
            else CategoryPreview(cat, count.first, count.second)
        }
        if (cats.isEmpty()) return null
        Preview(version, meta.optString("exportedAt", ""), cats)
    }.getOrNull()

    /** 某分类在备份里的条目数与说明；备份里没有该分类返回 null。 */
    private fun countCategory(prefs: JSONObject, cat: Category): Pair<Int, String>? {
        var keys = 0
        prefs.keys().forEach { file ->
            val obj = prefs.optJSONObject(file) ?: return@forEach
            obj.keys().forEach { key ->
                if (categoryOf(file, key) == cat) keys++
            }
        }
        if (keys == 0) return null
        return when (cat) {
            Category.Playlists -> {
                val arr = parseArray(
                    prefs.optJSONObject("mucar_playlists")?.optString("playlists"),
                )
                val names = (0 until arr.length()).mapNotNull {
                    arr.optJSONObject(it)?.optString("name")?.takeIf { n -> n.isNotBlank() }
                }
                names.size to if (names.isEmpty()) "无歌单"
                else names.take(5).joinToString("、") +
                    if (names.size > 5) " 等 ${names.size} 个" else ""
            }
            Category.FavoritesHistory -> {
                var fav = 0
                prefs.optJSONObject("mucar")?.keys()?.forEach { key ->
                    if (key.contains("favorites")) {
                        fav += prefs.getJSONObject("mucar").optJSONArray(key)?.length() ?: 0
                    }
                }
                fav to "收藏 $fav 首，含播放次数与最近播放"
            }
            Category.Plugins -> {
                val arr = parseArray(prefs.optJSONObject("mucar")?.optString("jsSources"))
                val subs = parseArray(
                    prefs.optJSONObject("mucar")?.optString("pluginSubscriptions"),
                )
                arr.length() to "${arr.length()} 个插件、${subs.length()} 个订阅源（变量值需重填）"
            }
            Category.Servers -> {
                var n = parseArray(
                    prefs.optJSONObject("mucar")?.optString("subsonic_servers"),
                ).length()
                prefs.optJSONObject("subsonic_servers")?.keys()?.forEach { key ->
                    n += parseArray(
                        prefs.getJSONObject("subsonic_servers").optString(key),
                    ).length()
                }
                n to "$n 个服务器（密码需重填）"
            }
            Category.Settings -> keys to "$keys 项设置"
            Category.OnlineCache -> keys to "$keys 条匹配/歌词记录"
        }
    }

    /**
     * 合并恢复：给定当前 prefs 快照与备份 JSON，算出恢复后各文件应写入的键值。
     * - Replace：所选分类的键以备份为准（备份里没有的同类键会被删除，见 [managedKeys]）；
     * - Append：歌单按名合并曲目、收藏取并集、播放次数取大、最近播放合并去重、
     *   插件/订阅/服务器按标识补缺、设置与缓存只补当前没有的键。
     * 返回 file -> JSONObject（只含所选分类的键）。
     */
    fun merge(
        currentPrefs: JSONObject,
        backupJson: String,
        selected: Set<Category>,
        mode: RestoreMode,
    ): JSONObject? = runCatching {
        val root = JSONObject(backupJson)
        val backupPrefs = root.optJSONObject("prefs") ?: return null
        // 深拷贝当前快照再折叠旧形状，避免改动调用方的对象
        val current = JSONObject(currentPrefs.toString())
        foldServersIntoMucar(backupPrefs)
        foldServersIntoMucar(current)
        val out = JSONObject()
        for (file in PREF_FILES) {
            // 服务器已折叠到 mucar/subsonic_servers，独立文件形状不再单独处理
            if (file == "subsonic_servers") continue
            val backupFile = backupPrefs.optJSONObject(file) ?: JSONObject()
            val currentFile = current.optJSONObject(file) ?: JSONObject()
            val dst = JSONObject()
            // 收集所选分类涉及的全部键（当前 + 备份）
            val keys = sortedSetOf<String>()
            currentFile.keys().forEach { k ->
                if (categoryOf(file, k) in selected) keys += k
            }
            backupFile.keys().forEach { k ->
                if (categoryOf(file, k) in selected) keys += k
            }
            for (key in keys) {
                val cat = categoryOf(file, key) ?: continue
                val inBackup = backupFile.has(key)
                val inCurrent = currentFile.has(key)
                val value: Any? = when {
                    mode == RestoreMode.Replace ->
                        if (inBackup) sanitizeValue(file, key, backupFile.get(key))
                        else null // 删除
                    // Append 特殊合并
                    file == "mucar_playlists" && key == "playlists" ->
                        mergePlaylists(
                            currentFile.optString(key), backupFile.optString(key),
                        )
                    file == "mucar_playlists" && key == "playCounts" ->
                        mergeCounts(currentFile.optString(key), backupFile.optString(key))
                    file == "mucar_playlists" && key == "recent" ->
                        mergeRecent(currentFile.optString(key), backupFile.optString(key))
                    file == "mucar_playlists" && key == "playHistory" ->
                        PlayHistoryLogic.encode(
                            PlayHistoryLogic.merge(
                                PlayHistoryLogic.decode(currentFile.optString(key)),
                                PlayHistoryLogic.decode(backupFile.optString(key)),
                            ),
                        )
                    file == "mucar" && key.contains("searchHistory") ->
                        mergeSearchHistory(
                            currentFile.optString(key), backupFile.optString(key),
                        )
                    cat == Category.FavoritesHistory && backupFile.optJSONArray(key) != null ->
                        mergeIdArray(
                            currentFile.optJSONArray(key), backupFile.optJSONArray(key),
                        )
                    file == "mucar" && key == "jsSources" ->
                        mergeByField(
                            currentFile.optString(key), backupFile.optString(key),
                            listOf("id", "name"),
                        )
                    file == "mucar" && key == "pluginSubscriptions" ->
                        mergeByField(
                            currentFile.optString(key), backupFile.optString(key),
                            listOf("url"),
                        )
                    isServersValue(file, key) ->
                        mergeServers(
                            currentFile.optString(key), backupFile.optString(key),
                        )
                    // 设置/缓存追加：只补缺，不覆盖当前
                    inCurrent -> currentFile.get(key)
                    inBackup -> sanitizeValue(file, key, backupFile.get(key))
                    else -> null
                }
                if (value != null) dst.put(key, value)
            }
            if (dst.length() > 0 || mode == RestoreMode.Replace) out.put(file, dst)
        }
        out
    }.getOrNull()

    /** 当前快照里属于所选分类的键（Replace 时先删这些再写合并结果）。 */
    fun managedKeys(
        currentPrefs: JSONObject,
        selected: Set<Category>,
    ): Map<String, Set<String>> {
        val out = mutableMapOf<String, Set<String>>()
        for (file in PREF_FILES) {
            val obj = currentPrefs.optJSONObject(file) ?: continue
            val keys = mutableSetOf<String>()
            obj.keys().forEach { k ->
                if (categoryOf(file, k) in selected) keys += k
            }
            if (keys.isNotEmpty()) out[file] = keys
        }
        return out
    }

    // ---------- 合并细节 ----------

    fun parseArray(raw: String?): JSONArray =
        if (raw.isNullOrBlank()) JSONArray()
        else runCatching { JSONArray(raw) }.getOrDefault(JSONArray())

    /** 歌单追加：同名合并曲目（保序去重），新歌单追加在后。 */
    fun mergePlaylists(current: String?, backup: String?): String {
        val result = mutableListOf<JSONObject>()
        val byName = mutableMapOf<String, JSONObject>()
        fun addAll(raw: String?) {
            val arr = parseArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("name")
                if (name.isBlank()) continue
                val ids = o.optJSONArray("ids") ?: JSONArray()
                val existing = byName[name]
                if (existing == null) {
                    val copy = JSONObject().put("name", name)
                        .put("ids", JSONArray(ids.toString()))
                    byName[name] = copy
                    result += copy
                } else {
                    val cur = existing.optJSONArray("ids") ?: JSONArray()
                    val seen = (0 until cur.length()).map { cur.optLong(it) }.toMutableSet()
                    for (j in 0 until ids.length()) {
                        val id = ids.optLong(j)
                        if (id != 0L && seen.add(id)) cur.put(id)
                    }
                    existing.put("ids", cur)
                }
            }
        }
        addAll(current)
        addAll(backup)
        val arr = JSONArray()
        result.forEach { arr.put(it) }
        return arr.toString()
    }

    fun mergeCounts(current: String?, backup: String?): String {
        fun parse(raw: String?): JSONObject =
            if (raw.isNullOrBlank()) JSONObject()
            else runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
        val out = parse(current)
        val bak = parse(backup)
        bak.keys().forEach { k ->
            out.put(k, maxOf(out.optInt(k), bak.optInt(k)))
        }
        return out.toString()
    }

    /** 最近播放追加：备份的在前、当前的随后，去重上限 50。 */
    fun mergeRecent(current: String?, backup: String?): String {
        val seen = LinkedHashSet<Long>()
        listOf(backup, current).forEach { raw ->
            val arr = parseArray(raw)
            for (i in 0 until arr.length()) {
                val id = arr.optLong(i)
                if (id != 0L) seen += id
            }
        }
        val arr = JSONArray()
        seen.take(50).forEach { arr.put(it) }
        return arr.toString()
    }

    /** 搜索历史追加：当前在前、备份随后，去重（忽略大小写）上限 20。 */
    fun mergeSearchHistory(current: String?, backup: String?): String {
        val merged = SearchHistoryLogic.decode(current).toMutableList()
        SearchHistoryLogic.decode(backup).forEach { term ->
            if (merged.none { it.equals(term, ignoreCase = true) }) merged += term
        }
        return SearchHistoryLogic.encode(merged)
    }

    fun mergeIdArray(current: JSONArray?, backup: JSONArray?): JSONArray {
        val seen = LinkedHashSet<String>()
        listOf(current, backup).forEach { arr ->
            if (arr != null) for (i in 0 until arr.length()) {
                seen += arr.optString(i)
            }
        }
        val out = JSONArray()
        seen.filter { it.isNotBlank() }.forEach { out.put(it) }
        return out
    }

    /** 服务器身份标识：地址+用户名（与旧 mergeByField 去重口径一致）。 */
    private fun serverIdentity(o: JSONObject): String =
        o.optString("baseUrl") + "|" + o.optString("username")

    /**
     * 旧备份把服务器放在独立文件 subsonic_servers 下（任意键名），
     * 折叠进真实存储位置 mucar/subsonic_servers；mucar 里已有的优先，
     * 按地址+用户名去重。折叠只搬运不剥密码，剥离由导出/恢复各环节负责。
     */
    private fun foldServersIntoMucar(prefs: JSONObject) {
        val legacy = prefs.optJSONObject("subsonic_servers") ?: return
        val legacyRaw = mutableListOf<String>()
        legacy.keys().forEach { key ->
            legacy.optString(key).takeIf { it.isNotBlank() }?.let { legacyRaw += it }
        }
        if (legacyRaw.isEmpty()) return
        val mucar = prefs.optJSONObject("mucar")
            ?: JSONObject().also { prefs.put("mucar", it) }
        val combined = JSONArray()
        val seen = mutableSetOf<String>()
        (listOf(mucar.optString("subsonic_servers")) + legacyRaw).forEach { raw ->
            val arr = parseArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = serverIdentity(o)
                if (id == "|" || seen.add(id)) combined.put(o)
            }
        }
        mucar.put("subsonic_servers", combined.toString())
        prefs.remove("subsonic_servers")
    }

    /**
     * 服务器追加合并：当前条目原样保留（含 passwordEnc，追加恢复不弄丢已存密码），
     * 备份只补当前没有的服务器，且补入条目剥掉一切密码字段
     * （旧备份里即便残留明文 password 也不导入，恢复后重填）。
     */
    fun mergeServers(current: String?, backup: String?): String {
        val result = JSONArray()
        val seen = mutableSetOf<String>()
        val cur = parseArray(current)
        for (i in 0 until cur.length()) {
            val o = cur.optJSONObject(i) ?: continue
            val id = serverIdentity(o)
            if (id != "|") seen += id
            result.put(o)
        }
        val bak = parseArray(backup)
        for (i in 0 until bak.length()) {
            val o = bak.optJSONObject(i) ?: continue
            val id = serverIdentity(o)
            if (id == "|" || !seen.add(id)) continue
            result.put(JSONObject(o.toString()).apply {
                put("password", "")
                remove("passwordEnc")
            })
        }
        return result.toString()
    }

    /** JSON 数组按字段组合去重合并（当前优先，备份补缺）。 */
    fun mergeByField(
        current: String?,
        backup: String?,
        fields: List<String>,
    ): String {
        val result = JSONArray()
        val seen = mutableSetOf<String>()
        listOf(current, backup).forEach { raw ->
            val arr = parseArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = fields.joinToString("|") { o.optString(it) }
                if (id.isBlank() || id.all { it == '|' }) continue
                if (seen.add(id)) result.put(o)
            }
        }
        return result.toString()
    }
}
