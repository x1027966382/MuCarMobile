package com.mucar.player.data.online

import com.mucar.player.data.AppLog
import com.mucar.player.data.Prefs
import java.util.Base64

/**
 * JS 音源自动关闭（用户要求）：在线播放解析时某「音源+平台」连续失败
 * 达阈值，自动关闭该平台；音源声明的平台全关则音源自动关闭。
 * 设置页可见状态（已自动关闭），手动重新开启清失败计数。
 *
 * 防误关：
 * - 单次失败不关，连续 [THRESHOLD] 次才关；成功清零。
 * - 网络整体断开不批量误关：失败原因分类，网络类错误（宿主 HTTP
 *   整体失败/域名解析失败等）不计数；超时只在同轮竞速有赢家或有
 *   脚本给出明确响应（证明网络通）时才计数，全员超时/网络错的一轮
 *   全部不计数。
 * - 脚本类错误（后端报错/网关票据失败/无直链/直链探活被拒）计数：
 *   后端有响应或给出了死链，说明是该音源+平台的问题而非断网。
 *
 * 计数 key = 脚本 id|平台（id 稳定，同名脚本不串）。只存 id+平台+计数。
 */
object ScriptAutoDisable {

    private const val TAG = "音源自动关闭"

    /** 连续失败达此数自动关闭该平台。 */
    const val THRESHOLD = 3

    /** 一次解析失败的分类。 */
    enum class FailKind {
        /** 脚本/后端问题：计数。 */
        SCRIPT,

        /** 网络问题：不计数，防断网批量误关。 */
        NETWORK,

        /** 超时：同轮有赢家/明确响应才计数（见 [countable]）。 */
        TIMEOUT,
    }

    data class Failure(
        val scriptId: String,
        val scriptName: String,
        val lx: String,
        val kind: FailKind,
    )

    /** 自动关闭事件（供日志/汇报）。 */
    data class Event(
        val scriptName: String,
        val lx: String,
        /** true = 该音源全部平台已关，音源整体自动关闭。 */
        val scriptDisabled: Boolean,
    )

    private val NETWORK_MARKERS = listOf(
        "网络请求失败", "网络不可用", "无网络", "unknownhost",
        "unable to resolve host", "no address associated",
        "network is unreachable", "failed to connect", "connection reset",
        "sslhandshake", "certpathvalidator",
        // JS 闸门繁忙是本机并发挤占，不是脚本后端坏，绝不能计数误关
        "js 引擎繁忙", "js引擎繁忙",
    )

    /** 纯函数：按失败原因文本分类。超时单独一类（调用方也可直接传 TIMEOUT）。 */
    fun classify(reason: String): FailKind {
        val r = reason.lowercase()
        if ("超时" in r || "timeout" in r || "timed out" in r) return FailKind.TIMEOUT
        if (NETWORK_MARKERS.any { it in r }) return FailKind.NETWORK
        return FailKind.SCRIPT
    }

    /**
     * 纯函数：一轮竞速结束后，哪些失败计数。
     * [hasWinner] 同轮有人解析成功，或任一失败是脚本类（后端有明确响应），
     * 都证明网络通，此时超时也计数；全员网络错/超时则全部不计数
     * （大概率整体断网，不能批量误关）。网络类错误永远不计数。
     */
    fun countable(failures: List<Failure>, hasWinner: Boolean): List<Failure> {
        val networkProvenUp = hasWinner || failures.any { it.kind == FailKind.SCRIPT }
        return failures.filter {
            when (it.kind) {
                FailKind.SCRIPT -> true
                FailKind.TIMEOUT -> networkProvenUp
                FailKind.NETWORK -> false
            }
        }.distinctBy { it.scriptId to it.lx }
    }

    fun keyOf(scriptId: String, lx: String): String = "${scriptId.trim()}|${lx.trim()}"

    /** 连续失败计数；[lastSongKey] 防同一首歌降档/换源多轮重试重复计数。 */
    data class Streak(val count: Int = 0, val lastSongKey: String = "")

    /**
     * 纯函数：把一轮可计数失败并入计数，达阈值的平台自动关闭。
     * 返回 (新计数表, 更新后的脚本列表, 自动关闭事件)。
     * 已关闭的平台不重复计数/不重复发事件。
     */
    fun applyFailures(
        streaks: Map<String, Streak>,
        scripts: List<JsSourceHost.Meta>,
        failures: List<Failure>,
        songKey: String = "",
        threshold: Int = THRESHOLD,
    ): Triple<Map<String, Streak>, List<JsSourceHost.Meta>, List<Event>> {
        if (failures.isEmpty()) return Triple(streaks, scripts, emptyList())
        val nextStreaks = streaks.toMutableMap()
        var nextScripts = scripts
        val events = mutableListOf<Event>()
        for (f in failures.distinctBy { it.scriptId to it.lx }) {
            val meta = nextScripts.firstOrNull { it.id == f.scriptId } ?: continue
            if (!meta.enabled || f.lx in meta.disabledPlatforms) continue
            val key = keyOf(f.scriptId, f.lx)
            val prev = nextStreaks[key]
            // 同一首歌的降档/换源重试只计一次，换一首歌才继续累加
            if (songKey.isNotBlank() && prev?.lastSongKey == songKey) continue
            val streak = (prev?.count ?: 0) + 1
            if (streak < threshold) {
                nextStreaks[key] = Streak(streak, songKey)
                continue
            }
            nextStreaks.remove(key)
            val disabled = (meta.disabledPlatforms + f.lx).distinct()
            val autoDisabled = (meta.autoDisabledPlatforms + f.lx).distinct()
            // 声明平台全关 -> 音源整体自动关闭（未声明平台的不误关整体）
            val allOff = meta.sources.isNotEmpty() &&
                meta.sources.all { it in disabled }
            nextScripts = nextScripts.map {
                if (it.id == f.scriptId) it.copy(
                    disabledPlatforms = disabled,
                    autoDisabledPlatforms = autoDisabled,
                    enabled = if (allOff) false else it.enabled,
                    autoDisabled = if (allOff) true else it.autoDisabled,
                ) else it
            }
            events += Event(meta.name, f.lx, allOff)
        }
        return Triple(nextStreaks, nextScripts, events)
    }

    /**
     * 纯函数：手动开关某平台。开启时清该平台自动关闭标记（计数清理由
     * 调用方走 store）；若音源是自动关闭且现在有可用平台，音源恢复启用。
     * 手动关闭不打自动标记。
     */
    fun setPlatformEnabled(
        meta: JsSourceHost.Meta,
        lx: String,
        enabled: Boolean,
    ): JsSourceHost.Meta {
        return if (enabled) {
            val disabled = meta.disabledPlatforms - lx
            val restored = meta.autoDisabled && meta.sources.any { it !in disabled }
            meta.copy(
                disabledPlatforms = disabled,
                autoDisabledPlatforms = meta.autoDisabledPlatforms - lx,
                enabled = if (restored) true else meta.enabled,
                autoDisabled = if (restored) false else meta.autoDisabled,
            )
        } else {
            meta.copy(
                disabledPlatforms = (meta.disabledPlatforms + lx).distinct(),
                autoDisabledPlatforms = meta.autoDisabledPlatforms - lx,
            )
        }
    }

    /**
     * 纯函数：手动开关音源整体。手动开启同时恢复被自动关闭的平台
     * （手动关的平台保持关），清自动标记；计数清理由调用方走 store。
     */
    fun setScriptEnabled(meta: JsSourceHost.Meta, enabled: Boolean): JsSourceHost.Meta {
        return if (enabled) {
            meta.copy(
                enabled = true,
                autoDisabled = false,
                disabledPlatforms = meta.disabledPlatforms - meta.autoDisabledPlatforms.toSet(),
                autoDisabledPlatforms = emptyList(),
            )
        } else {
            meta.copy(enabled = false, autoDisabled = false)
        }
    }

    // ---- 计数持久化编码（纯函数可单测）：每行 b64(key)\tcount\tb64(songKey) ----

    fun encode(streaks: Map<String, Streak>): String =
        streaks.entries.joinToString("\n") { (key, streak) ->
            val b64 = Base64.getEncoder().encodeToString(key.toByteArray(Charsets.UTF_8))
            val songB64 = Base64.getEncoder()
                .encodeToString(streak.lastSongKey.toByteArray(Charsets.UTF_8))
            "$b64\t${streak.count}\t$songB64"
        }

    fun decode(text: String?): Map<String, Streak> {
        if (text.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, Streak>()
        for (line in text.lineSequence()) {
            val parts = line.split("\t")
            if (parts.size != 3) continue
            val key = runCatching {
                String(Base64.getDecoder().decode(parts[0]), Charsets.UTF_8)
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: continue
            val count = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: continue
            val songKey = runCatching {
                String(Base64.getDecoder().decode(parts[2]), Charsets.UTF_8)
            }.getOrDefault("")
            out[key] = Streak(count, songKey)
        }
        return out
    }
}

/** 自动关闭计数的持久化存取 + 竞速结果落账（Prefs 原始键值，写穿）。 */
object ScriptAutoDisableStore {
    private const val KEY = "scriptAutoFailV1"

    private var cache: MutableMap<String, ScriptAutoDisable.Streak>? = null

    @Synchronized
    fun streaks(): Map<String, ScriptAutoDisable.Streak> = load().toMap()

    /**
     * 一轮解析结束落账：成功组合清零，可计数失败累加，达阈值自动关闭
     * 平台/音源并写回脚本表。返回自动关闭事件（已记日志）。
     */
    @Synchronized
    fun settle(
        failures: List<ScriptAutoDisable.Failure>,
        hasWinner: Boolean,
        songKey: String = "",
        winnerScriptId: String? = null,
        winnerLx: String? = null,
    ): List<ScriptAutoDisable.Event> {
        val map = load()
        var dirty = false
        if (winnerScriptId != null && winnerLx != null) {
            if (map.remove(ScriptAutoDisable.keyOf(winnerScriptId, winnerLx)) != null) {
                dirty = true
            }
        }
        val counted = ScriptAutoDisable.countable(failures, hasWinner)
        var events: List<ScriptAutoDisable.Event> = emptyList()
        if (counted.isNotEmpty()) {
            val (nextStreaks, nextScripts, ev) = ScriptAutoDisable.applyFailures(
                map, JsSourceHost.all(), counted, songKey,
            )
            map.clear()
            map.putAll(nextStreaks)
            dirty = true
            events = ev
            if (ev.isNotEmpty()) JsSourceHost.save(nextScripts)
            counted.forEach { f ->
                val streak = map[ScriptAutoDisable.keyOf(f.scriptId, f.lx)]
                if (streak != null && streak.lastSongKey == songKey) {
                    AppLog.w(
                        "音源自动关闭",
                        "${f.scriptName}[${f.lx}] 解析连续失败 ${streak.count}/${ScriptAutoDisable.THRESHOLD}",
                    )
                }
            }
            ev.forEach { e ->
                AppLog.w(
                    "音源自动关闭",
                    "${e.scriptName}[${e.lx}] 连续失败达阈值，已自动关闭该平台" +
                        if (e.scriptDisabled) "；全部平台已关，音源整体自动关闭" else "",
                )
            }
        }
        if (dirty) Prefs.setRawString(KEY, ScriptAutoDisable.encode(map))
        return events
    }

    /** 手动重新开启平台/音源时清失败计数。lx 为空清该音源全部平台。 */
    @Synchronized
    fun clearStreak(scriptId: String, lx: String? = null) {
        val map = load()
        val removed = if (lx != null) {
            map.remove(ScriptAutoDisable.keyOf(scriptId, lx)) != null
        } else {
            val prefix = "${scriptId.trim()}|"
            val keys = map.keys.filter { it.startsWith(prefix) }
            keys.forEach { map.remove(it) }
            keys.isNotEmpty()
        }
        if (removed) Prefs.setRawString(KEY, ScriptAutoDisable.encode(map))
    }

    private fun load(): MutableMap<String, ScriptAutoDisable.Streak> {
        cache?.let { return it }
        val loaded = ScriptAutoDisable.decode(Prefs.rawString(KEY)).toMutableMap()
        cache = loaded
        return loaded
    }
}
