package com.mucar.player.data.online

/**
 * 插件请求日志节流（1.4.13）。
 *
 * 有些插件每次求值都狂刷 version.json 之类的配置请求，用户 1.4.12 日志里
 * 插件请求 2516 行、同一 URL 2076 次，在线过滤后仍 3241 行，真正的失败
 * 原因被淹没。同一 URL（去 query）60 秒内只记一次，其余计数，
 * 下次放行时把抑制次数带上。
 */
class ScriptRequestLogThrottle(
    private val windowMs: Long = WINDOW_MS,
) {
    private data class Entry(var lastLogMs: Long, var suppressed: Int)

    private val entries = HashMap<String, Entry>()

    /**
     * 是否放行这次日志。放行时返回此前被抑制的次数（>=0）；
     * 抑制时返回 -1。[nowMs] 由调用方传入，便于单测。
     */
    @Synchronized
    fun check(urlWithoutQuery: String, nowMs: Long): Int {
        val entry = entries[urlWithoutQuery]
        if (entry == null) {
            // 防无限增长：条目过多时清掉过期窗口的
            if (entries.size >= MAX_ENTRIES) {
                entries.entries.removeAll { nowMs - it.value.lastLogMs >= windowMs }
            }
            entries[urlWithoutQuery] = Entry(nowMs, 0)
            return 0
        }
        if (nowMs - entry.lastLogMs >= windowMs) {
            val suppressed = entry.suppressed
            entry.lastLogMs = nowMs
            entry.suppressed = 0
            return suppressed
        }
        entry.suppressed++
        return -1
    }

    companion object {
        const val WINDOW_MS = 60_000L
        private const val MAX_ENTRIES = 256
    }
}
