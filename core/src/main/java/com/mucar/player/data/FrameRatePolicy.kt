package com.mucar.player.data

/**
 * 刷新率投票策略（纯逻辑，可单测）。
 *
 * 小米 15 是 120Hz LTPO：列表/滚动页投最高刷新率保证顺滑，
 * 播放页这类以静态歌词为主的页面投 60Hz 省电（逐字填色 60Hz 已足够）。
 * 系统最终是否采纳投票由 HyperOS 决定，这里只给出目标值；
 * 屏幕最高只有 60Hz 时返回 null，不做无意义投票。
 */
object FrameRatePolicy {

    /** @return 目标刷新率（Hz）；null 表示不需要投票，保持系统默认 */
    fun targetHz(supportedRates: List<Float>, highRefresh: Boolean): Float? {
        val rates = supportedRates.filter { it > 0f }.distinct().sorted()
        if (rates.isEmpty()) return null
        val max = rates.last()
        if (max <= 60.5f) return null
        if (highRefresh) return max
        // 低刷档：取不低于 59.5 的最低档（通常 60），没有则取最接近 60 的一档
        return rates.firstOrNull { it >= 59.5f }
            ?: rates.minByOrNull { kotlin.math.abs(it - 60f) }
    }
}
