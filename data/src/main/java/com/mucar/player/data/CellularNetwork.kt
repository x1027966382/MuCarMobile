package com.mucar.player.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** 计费网络判定（Android 侧）：读系统 activeNetwork 的 metered 标记。 */
object CellularNetwork {

    /** true=计费网络（移动数据/计费 Wi-Fi），false=非计费，null=未知/无网络。 */
    fun isMetered(context: Context): Boolean? = runCatching {
        val cm = context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return null
        val caps = cm.getNetworkCapabilities(network) ?: return null
        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }.getOrNull()

    fun isPlayBlocked(context: Context): Boolean =
        CellularPolicy.shouldBlock(Prefs.cellularPlayAllowed, isMetered(context))

    fun isDownloadBlocked(context: Context): Boolean =
        CellularPolicy.shouldBlock(Prefs.cellularDownloadAllowed, isMetered(context))

    /** 这首歌现在能不能开始播（本地歌永远能；网络歌看移动网络播放开关）。 */
    fun canPlaySong(context: Context, song: Song): Boolean =
        !CellularPolicy.isNetworkSongUri(song.uri) || !isPlayBlocked(context)
}
