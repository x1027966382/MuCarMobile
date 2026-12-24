package com.mucar.player.data

/**
 * 移动网络（计费网络）播放/下载策略纯逻辑（无 Android 依赖，可单测）。
 *
 * 核对结论（P2 前）：此前没有任何移动网络开关，在线播放、Navidrome
 * 直连、下载、在线补全在移动网络下全部照常（用户长期用移动网络）。
 * 本次补齐两个独立开关且默认都开，保持原行为：
 * - 移动网络播放：关时计费网络下不开始播放在线/Navidrome 曲目
 *   （本地文件不受影响；已在播的歌切到移动网络不中断，下一首起拦截）；
 * - 移动网络下载：关时下载任务排队等待，连上非计费网络自动开始。
 * 在线补全（歌词/封面，流量小）不在这两个开关范围内，照常生效。
 *
 * 「计费网络」= 系统标记 metered 的网络：移动数据，以及开着
 * 「按流量计费」的 Wi-Fi/热点。未知网络状态不拦截（避免误伤，
 * 真没网时播放/下载本身会失败并有原有提示）。
 */
object CellularPolicy {

    /** 是否应拦截：开关关 + 当前是计费网络。metered=null（未知）不拦。 */
    fun shouldBlock(allowedOnCellular: Boolean, metered: Boolean?): Boolean =
        !allowedOnCellular && metered == true

    /** 曲目是否走网络：插件在线占位 / http(s) 直链（含 Navidrome）。 */
    fun isNetworkSongUri(uri: String): Boolean {
        val u = uri.trim().lowercase()
        return u.startsWith("mumusic-online://") ||
            u.startsWith("http://") || u.startsWith("https://")
    }

    const val PLAY_BLOCKED_MESSAGE =
        "移动网络播放已关闭：当前是计费网络，在线歌曲暂不播放（设置 → 网络与存储可开启）"
    const val DOWNLOAD_WAITING_MESSAGE =
        "移动网络下载已关闭，等待 Wi-Fi 后自动开始"
}
