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
 * - Navidrome 服务器只备份名称/地址/用户名，密码清空，恢复后需重填。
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

    /** 剥密钥：插件 userVars 值清空、服务器 password 清空。 */
    internal fun sanitizeValue(file: String, key: String, value: Any): Any {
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
        if (file == "subsonic_servers" && value is String) {
            return runCatching {
                val arr = JSONArray(value)
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.put("password", "")
                }
                arr.toString()
            }.getOrDefault(value)
        }
        return value
    }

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
                var n = 0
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
        val out = JSONObject()
        for (file in PREF_FILES) {
            val backupFile = backupPrefs.optJSONObject(file) ?: JSONObject()
            val currentFile = currentPrefs.optJSONObject(file) ?: JSONObject()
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
                    file == "subsonic_servers" ->
                        mergeByField(
                            currentFile.optString(key), backupFile.optString(key),
                            listOf("baseUrl", "username"),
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

    internal fun parseArray(raw: String?): JSONArray =
        if (raw.isNullOrBlank()) JSONArray()
        else runCatching { JSONArray(raw) }.getOrDefault(JSONArray())

    /** 歌单追加：同名合并曲目（保序去重），新歌单追加在后。 */
    internal fun mergePlaylists(current: String?, backup: String?): String {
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

    internal fun mergeCounts(current: String?, backup: String?): String {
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
    internal fun mergeRecent(current: String?, backup: String?): String {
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
    internal fun mergeSearchHistory(current: String?, backup: String?): String {
        val merged = SearchHistoryLogic.decode(current).toMutableList()
        SearchHistoryLogic.decode(backup).forEach { term ->
            if (merged.none { it.equals(term, ignoreCase = true) }) merged += term
        }
        return SearchHistoryLogic.encode(merged)
    }

    internal fun mergeIdArray(current: JSONArray?, backup: JSONArray?): JSONArray {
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

    /** JSON 数组按字段组合去重合并（当前优先，备份补缺）。 */
    internal fun mergeByField(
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
