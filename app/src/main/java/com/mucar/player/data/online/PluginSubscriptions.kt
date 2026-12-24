package com.mucar.player.data.online

import com.mucar.player.data.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/**
 * 插件订阅源列表的持久化：用户保存的订阅清单 URL，设置页管理、
 * 一键更新全部与启动自动更新都以此为准（同步执行见 PluginSync）。
 *
 * 订阅 URL 可能带 token 查询参数：完整 URL 只存本机 Prefs 供拉取，
 * 展示与日志一律用 [displayUrl]/host 脱敏，不外泄查询参数。
 */
object PluginSubscriptions {

    data class Subscription(
        val id: String,
        val url: String,
        val name: String,
        val addedAtMs: Long,
        /** 上次同步完成时间（0 = 从未同步） */
        val lastSyncMs: Long = 0L,
        /** 上次同步结果摘要（设置页展示） */
        val lastResult: String = "",
        /** 上次同步清单里的插件数（-1 = 未知） */
        val pluginCount: Int = -1,
    )

    fun all(): List<Subscription> = parse(Prefs.pluginSubscriptionsJson)

    fun save(list: List<Subscription>) {
        Prefs.pluginSubscriptionsJson = serialize(list)
    }

    /**
     * 添加订阅源（按 URL 去重）：已存在返回 (原列表, 已有项, false)，
     * 新增返回 (新列表, 新项, true) 并落盘。URL 不合法返回 null。
     */
    fun add(
        url: String,
        name: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): Triple<List<Subscription>, Subscription, Boolean>? {
        val clean = url.trim()
        if (PluginDownload.validateUrl(clean) != null) return null
        val current = all()
        current.firstOrNull { it.url == clean }?.let {
            return Triple(current, it, false)
        }
        val sub = Subscription(
            id = java.util.UUID.randomUUID().toString(),
            url = clean,
            name = name.trim().ifBlank { PluginDownload.hostOf(clean) },
            addedAtMs = nowMs,
        )
        val next = current + sub
        save(next)
        return Triple(next, sub, true)
    }

    fun remove(id: String): List<Subscription> {
        val next = all().filterNot { it.id == id }
        save(next)
        return next
    }

    /**
     * 同步完成后回写 lastSync/lastResult/pluginCount：重读最新列表
     * 按 id 合并，避免覆盖同步期间用户的添加/删除。
     */
    fun applySyncResults(updated: List<Subscription>): List<Subscription> {
        if (updated.isEmpty()) return all()
        val byId = updated.associateBy { it.id }
        val next = all().map { byId[it.id] ?: it }
        save(next)
        return next
    }

    /** 解析持久化 JSON（纯函数）：无效 URL 条目过滤、按 URL 去重。 */
    fun parse(json: String): List<Subscription> = runCatching {
        val arr = JSONArray(json)
        val out = LinkedHashMap<String, Subscription>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url").trim()
            if (url.isEmpty() || PluginDownload.validateUrl(url) != null) {
                continue
            }
            val sub = Subscription(
                id = o.optString("id").ifBlank {
                    java.util.UUID.randomUUID().toString()
                },
                url = url,
                name = o.optString("name").ifBlank {
                    PluginDownload.hostOf(url)
                },
                addedAtMs = o.optLong("addedAtMs", 0L),
                lastSyncMs = o.optLong("lastSyncMs", 0L),
                lastResult = o.optString("lastResult"),
                pluginCount = o.optInt("pluginCount", -1),
            )
            out.putIfAbsent(url, sub)
        }
        out.values.toList()
    }.getOrDefault(emptyList())

    /** 序列化为持久化 JSON（纯函数）。 */
    fun serialize(list: List<Subscription>): String {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject()
                    .put("id", it.id)
                    .put("url", it.url)
                    .put("name", it.name)
                    .put("addedAtMs", it.addedAtMs)
                    .put("lastSyncMs", it.lastSyncMs)
                    .put("lastResult", it.lastResult)
                    .put("pluginCount", it.pluginCount),
            )
        }
        return arr.toString()
    }

    /**
     * 展示用 URL（纯函数）：host + path，查询参数与 userinfo 脱敏，
     * 避免 token 出现在设置页截图/日志里。
     */
    fun displayUrl(raw: String): String = runCatching {
        val uri = URI(raw.trim())
        val host = uri.host.orEmpty()
        if (host.isEmpty()) return@runCatching PluginDownload.hostOf(raw)
        buildString {
            append(host)
            if (uri.port > 0) append(':').append(uri.port)
            append(uri.path.orEmpty())
            if (!uri.rawQuery.isNullOrEmpty()) append("?***")
        }
    }.getOrDefault(PluginDownload.hostOf(raw))
}
