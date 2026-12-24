package com.mucar.player.data.online

import com.mucar.player.data.Prefs
import java.util.Base64

/**
 * 插件健康记录与竞速排序（1.4.14，1.4.15 细化到插件+平台）。
 *
 * 1.4.13 日志：反复失败的插件排在前面占死竞速窗口，能播的插件轮不到。
 * 1.4.14 日志：健康是插件级还不够——安妮[kw] 能播、安妮[tx] 网关已死，
 * 插件级记录没法把安妮[kw] 尝试提前，竞速按平台分块先把所有 tx 试一遍，
 * 40s 预算耗光也轮不到 kw/wy 的成功组合。1.4.15 起记录 key=插件名|来源键，
 * 排序按组合档位；旧插件级记录（key 无来源键）兼容读取作该插件各平台的
 * 初始档位，新结果只写组合 key。只存插件名+平台+计数+时间，不存直链/密钥。
 */
object ScriptHealth {

    enum class Outcome { SUCCESS, PROBE_FAIL, PARSE_FAIL, TIMEOUT }

    data class Record(
        val okCount: Int = 0,
        val failCount: Int = 0,
        val consecFail: Int = 0,
        val lastOkMs: Long = 0L,
        val lastFailMs: Long = 0L,
        /** 成功平均耗时 ms（EMA）；0=未知。慢插件降权用。 */
        val avgLatencyMs: Long = 0L,
    ) {
        val lastActivityMs: Long get() = maxOf(lastOkMs, lastFailMs)
    }

    /** 近期成功窗口：7 天内成功过算「近期成功」。 */
    const val RECENT_OK_MS = 7L * 24 * 60 * 60 * 1000

    /** 连续失败达到此数降到最后档。 */
    const val CONSEC_FAIL_DEMOTE = 3

    /** 成功平均耗时超过此值视为慢插件，健康档降一级。 */
    const val SLOW_LATENCY_MS = 6_000L

    /** 纯函数：一条结果并入记录。 */
    fun updated(
        old: Record?,
        outcome: Outcome,
        nowMs: Long,
        latencyMs: Long = 0L,
    ): Record {
        val r = old ?: Record()
        return if (outcome == Outcome.SUCCESS) {
            val avg = when {
                latencyMs <= 0L -> r.avgLatencyMs
                r.avgLatencyMs <= 0L -> latencyMs
                else -> (r.avgLatencyMs * 2 + latencyMs) / 3
            }
            r.copy(
                okCount = r.okCount + 1, consecFail = 0, lastOkMs = nowMs,
                avgLatencyMs = avg,
            )
        } else {
            r.copy(
                failCount = r.failCount + 1,
                consecFail = r.consecFail + 1,
                lastFailMs = nowMs,
            )
        }
    }

    /**
     * 纯函数：健康档位，越小越靠前。
     * 0 = 近期成功（7 天内成功且之后至多连败 1 次）；
     * 2 = 连续失败 >=3，或从未成功且连败 >=2；
     * 1 = 其余（无记录/中性）。
     */
    fun tier(record: Record?, nowMs: Long): Int {
        if (record == null) return 1
        if (record.consecFail >= CONSEC_FAIL_DEMOTE) return 2
        if (record.lastOkMs > 0L && nowMs - record.lastOkMs <= RECENT_OK_MS &&
            record.consecFail <= 1
        ) {
            // 慢插件降权：近期成功但平均 >6s 才出链，降到中性档，
            // 让快插件先进窗口，慢的只作后备（占闸门最久的就是它们）
            return if (record.avgLatencyMs > SLOW_LATENCY_MS) 1 else 0
        }
        if (record.lastOkMs == 0L && record.consecFail >= 2) return 2
        return 1
    }

    /** 健康记录 key：插件名|来源键。 */
    fun keyOf(pluginName: String, source: String): String = "${pluginName.trim()}|${source.trim()}"

    /**
     * 纯函数：取某插件+平台组合的记录；无组合记录时回退旧插件级记录
     * （1.4.14 及以前 key 只有插件名），让旧数据继续影响初始排序。
     */
    fun recordFor(
        records: Map<String, Record>,
        pluginName: String,
        source: String,
    ): Record? = records[keyOf(pluginName, source)] ?: records[pluginName.trim()]

    /** 纯函数：某插件+平台组合的健康档位（见 [tier]）。 */
    fun tierFor(
        records: Map<String, Record>,
        pluginName: String,
        source: String,
        nowMs: Long,
    ): Int = tier(recordFor(records, pluginName, source), nowMs)

    /**
     * 纯函数：按健康档位排序插件，同档保持 priority（再同则保持原序，稳定排序）。
     * 插件级排序保留兼容；竞速计划 1.4.15 起按组合档位排尝试，不再用它。
     */
    fun sortPlugins(
        plugins: List<PluginStore.Meta>,
        records: Map<String, Record>,
        nowMs: Long,
    ): List<PluginStore.Meta> =
        plugins.sortedWith(
            compareBy<PluginStore.Meta> { tier(records[it.name.trim()], nowMs) }
                .thenBy { it.priority },
        )

    // ---- 持久化编码（纯函数可单测）：每行 b64(插件名)\tok\tfail\tconsec\tlastOk\tlastFail ----

    fun encode(records: Map<String, Record>): String =
        records.entries.joinToString("\n") { (name, r) ->
            val b64 = Base64.getEncoder().encodeToString(name.toByteArray(Charsets.UTF_8))
            "$b64\t${r.okCount}\t${r.failCount}\t${r.consecFail}\t${r.lastOkMs}\t${r.lastFailMs}\t${r.avgLatencyMs}"
        }

    fun decode(text: String?): Map<String, Record> {
        if (text.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, Record>()
        for (line in text.lineSequence()) {
            val parts = line.split("\t")
            if (parts.size != 6 && parts.size != 7) continue
            val name = runCatching {
                String(Base64.getDecoder().decode(parts[0]), Charsets.UTF_8)
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: continue
            val nums = parts.drop(1).map { it.toLongOrNull() } +
                if (parts.size == 6) listOf(0L) else emptyList()
            if (nums.any { it == null }) continue
            out[name] = Record(
                okCount = nums[0]!!.toInt(),
                failCount = nums[1]!!.toInt(),
                consecFail = nums[2]!!.toInt(),
                lastOkMs = nums[3]!!,
                lastFailMs = nums[4]!!,
                avgLatencyMs = nums[5]!!,
            )
        }
        return out
    }
}

/** 健康记录的持久化存取（Prefs 原始键值，进程内缓存 + 写穿）。 */
object ScriptHealthStore {
    private const val KEY = "scriptHealthV1"
    private const val MAX_ENTRIES = 400

    private var cache: MutableMap<String, ScriptHealth.Record>? = null

    @Synchronized
    fun records(): Map<String, ScriptHealth.Record> = load().toMap()

    @Synchronized
    fun record(
        pluginName: String,
        source: String,
        outcome: ScriptHealth.Outcome,
        latencyMs: Long = 0L,
    ) {
        if (pluginName.isBlank() || source.isBlank()) return
        val map = load()
        val key = ScriptHealth.keyOf(pluginName, source)
        // 首次写组合记录时以旧插件级记录为底，历史计数不丢
        val base = map[key] ?: map[pluginName.trim()]
        map[key] = ScriptHealth.updated(base, outcome, System.currentTimeMillis(), latencyMs)
        if (map.size > MAX_ENTRIES) {
            // 只保留最近活跃的 MAX_ENTRIES 条
            val keep = map.entries
                .sortedByDescending { it.value.lastActivityMs }
                .take(MAX_ENTRIES)
                .map { it.key }
                .toSet()
            map.keys.retainAll(keep)
        }
        Prefs.setRawString(KEY, ScriptHealth.encode(map))
    }

    private fun load(): MutableMap<String, ScriptHealth.Record> {
        cache?.let { return it }
        val loaded = ScriptHealth.decode(Prefs.rawString(KEY)).toMutableMap()
        cache = loaded
        return loaded
    }
}
