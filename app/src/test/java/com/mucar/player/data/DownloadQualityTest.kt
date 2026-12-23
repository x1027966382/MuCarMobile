package com.mucar.player.data

import com.mucar.player.data.online.DownloadQuality
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadQualityTest {

    @Test
    fun `降档序列从所选开始`() {
        assertEquals(
            listOf("flac", "320k", "192k", "128k"),
            DownloadQuality.fallbackChain("flac"),
        )
        assertEquals(listOf("128k"), DownloadQuality.fallbackChain("128k"))
    }

    @Test
    fun `非法档位归一到默认`() {
        assertEquals("320k", DownloadQuality.normalize(null))
        assertEquals("320k", DownloadQuality.normalize("ape"))
        assertEquals("flac", DownloadQuality.normalize(" FLAC "))
    }

    @Test
    fun `可用档位取脚本声明并集并排序`() {
        assertEquals(
            listOf("flac", "320k", "128k"),
            DownloadQuality.available(listOf(listOf("128k", "320k"), listOf("flac"))),
        )
    }

    @Test
    fun `无脚本声明时全档位`() {
        assertEquals(DownloadQuality.TIERS, DownloadQuality.available(emptyList()))
        assertEquals(DownloadQuality.TIERS, DownloadQuality.available(listOf(emptyList())))
    }
}
