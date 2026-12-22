package com.mucar.player.data.online

import com.mucar.player.data.Prefs
import java.util.Base64

/**
 * 脚本健康记录与竞速排序（1.4.14）。
 *
 * 1.4.13 日志：反复失败的脚本（长青探活连续超时、Hello World 一路跑 92s）
 * 排在前面占死竞速窗口，能播的脚本（杰翔）根本轮不到。把每脚本最近结果
 * 记下来：近期成功过的优先、连续失败的靠后，同档保持用户 priority。
 * 只存脚本名 + 计数 + 时间，不存直链/密钥。
 */
object ScriptHealth {

    enum class Outcome { SUCCESS, PROBE_FAIL, PARSE_FAIL, TIMEOUT }

    data class Record(
        val okCount: Int = 0,
        val failCount: Int = 0,
        val consecFail: Int = 0,
        val lastOkMs: Long = 0L,
        val lastFailMs: Long = 0L,
    ) {
        val lastActivityMs: Long get() = maxOf(lastOkMs, lastFailMs)
    }

    /** 近期成功窗口：7 天内成功过算「近期成功」。 */
    const val RECENT_OK_MS = 7L * 24 * 60 * 60 * 1000

    /** 连续失败达到此数降到最后档。 */
    const val CONSEC_FAIL_DEMOTE = 3

    /** 纯函数：一条结果并入记录。 */
    fun updated(old: Record?, outcome: Outcome, nowMs: Long): Record {
        val r = old ?: Record()
        return if (outcome == Outcome.SUCCESS) {
            r.copy(okCount = r.okCount + 1, consecFail = 0, lastOkMs = nowMs)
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
            return 0
        }
        if (record.lastOkMs == 0L && record.consecFail >= 2) return 2
        return 1
    }

    /**
     * 纯函数：按健康档位排序脚本，同档保持 priority（再同则保持原序，稳定排序）。
     */
    fun sortScripts(
        scripts: List<JsSourceHost.Meta>,
        records: Map<String, Record>,
        nowMs: Long,
    ): List<JsSourceHost.Meta> =
        scripts.sortedWith(
            compareBy<JsSourceHost.Meta> { tier(records[it.name.trim()], nowMs) }
                .thenBy { it.priority },
        )

    // ---- 持久化编码（纯函数可单测）：每行 b64(脚本名)\tok\tfail\tconsec\tlastOk\tlastFail ----

    fun encode(records: Map<String, Record>): String =
        records.entries.joinToString("\n") { (name, r) ->
            val b64 = Base64.getEncoder().encodeToString(name.toByteArray(Charsets.UTF_8))
            "$b64\t${r.okCount}\t${r.failCount}\t${r.consecFail}\t${r.lastOkMs}\t${r.lastFailMs}"
        }

    fun decode(text: String?): Map<String, Record> {
        if (text.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, Record>()
        for (line in text.lineSequence()) {
            val parts = line.split("\t")
            if (parts.size != 6) continue
            val name = runCatching {
                String(Base64.getDecoder().decode(parts[0]), Charsets.UTF_8)
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: continue
            val nums = parts.drop(1).map { it.toLongOrNull() }
            if (nums.any { it == null }) continue
            out[name] = Record(
                okCount = nums[0]!!.toInt(),
                failCount = nums[1]!!.toInt(),
                consecFail = nums[2]!!.toInt(),
                lastOkMs = nums[3]!!,
                lastFailMs = nums[4]!!,
            )
        }
        return out
    }
}

/** 健康记录的持久化存取（Prefs 原始键值，进程内缓存 + 写穿）。 */
object ScriptHealthStore {
    private const val KEY = "scriptHealthV1"
    private const val MAX_ENTRIES = 200

    private var cache: MutableMap<String, ScriptHealth.Record>? = null

    @Synchronized
    fun records(): Map<String, ScriptHealth.Record> = load().toMap()

    @Synchronized
    fun record(scriptName: String, outcome: ScriptHealth.Outcome) {
        val name = scriptName.trim()
        if (name.isBlank()) return
        val map = load()
        map[name] = ScriptHealth.updated(map[name], outcome, System.currentTimeMillis())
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
