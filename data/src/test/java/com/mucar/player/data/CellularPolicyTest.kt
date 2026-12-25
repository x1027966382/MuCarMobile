package com.mucar.player.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 移动网络策略：开关×计费网络矩阵、网络曲目识别。 */
class CellularPolicyTest {

    @Test
    fun blockMatrix() {
        // 默认允许：计费网络也不拦（保持 P2 前行为）
        assertFalse(CellularPolicy.shouldBlock(allowedOnCellular = true, metered = true))
        assertFalse(CellularPolicy.shouldBlock(allowedOnCellular = true, metered = false))
        // 关开关：只拦计费网络
        assertTrue(CellularPolicy.shouldBlock(allowedOnCellular = false, metered = true))
        assertFalse(CellularPolicy.shouldBlock(allowedOnCellular = false, metered = false))
        // 未知网络不误拦
        assertFalse(CellularPolicy.shouldBlock(allowedOnCellular = false, metered = null))
    }

    @Test
    fun networkSongUris() {
        assertTrue(CellularPolicy.isNetworkSongUri("mumusic-online://abc"))
        assertTrue(CellularPolicy.isNetworkSongUri("http://192.168.1.5:4533/rest/stream"))
        assertTrue(CellularPolicy.isNetworkSongUri("HTTPS://example.com/a.mp3"))
        assertFalse(CellularPolicy.isNetworkSongUri("content://media/external/audio/1"))
        assertFalse(CellularPolicy.isNetworkSongUri("/storage/emulated/0/Music/a.flac"))
        assertFalse(CellularPolicy.isNetworkSongUri("file:///storage/a.mp3"))
        assertFalse(CellularPolicy.isNetworkSongUri(""))
    }
}
