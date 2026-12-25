package com.mucar.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderBrowseTest {
    private val paths = listOf(
        "/storage/emulated/0/Music/周杰伦/a.mp3",
        "/storage/emulated/0/Music/周杰伦/b.mp3",
        "/storage/emulated/0/Music/c.mp3",
        "/storage/emulated/0/Download/d.m4b",
        "content://media/external/audio/1",
    )

    @Test fun `共同根与层级子目录`() {
        assertEquals("/storage/emulated/0", FolderBrowse.rootDir(paths))
        val (dirs, here) = FolderBrowse.childrenOf(paths, "/storage/emulated/0")
        assertEquals(listOf("Download", "Music"), dirs.map { it.name })
        assertEquals(3, dirs.first { it.name == "Music" }.songCount)
        assertTrue(here.isEmpty())
        val (sub, hereMusic) = FolderBrowse.childrenOf(
            paths, "/storage/emulated/0/Music",
        )
        assertEquals(listOf("周杰伦"), sub.map { it.name })
        assertEquals(2, sub[0].songCount)
        assertEquals(listOf("/storage/emulated/0/Music/c.mp3"), hereMusic)
    }

    @Test fun `面包屑`() {
        val crumbs = FolderBrowse.breadcrumbs(
            "/storage/emulated/0", "/storage/emulated/0/Music/周杰伦",
        )
        assertEquals(listOf("0", "Music", "周杰伦"), crumbs.map { it.first })
        assertEquals("/storage/emulated/0/Music", crumbs[1].second)
    }

    @Test fun `扫描黑白名单按段边界`() {
        val music = "/storage/emulated/0/Music"
        assertTrue(ScanFilter.shouldInclude("$music/a.mp3", 1, listOf(music)))
        assertFalse(ScanFilter.shouldInclude(
            "/storage/emulated/0/Music2/a.mp3", 1, listOf(music)))
        assertFalse(ScanFilter.shouldInclude("$music/a.mp3", 2, listOf(music)))
        assertTrue(ScanFilter.shouldInclude(
            "/storage/emulated/0/Download/a.mp3", 2, listOf(music)))
        assertTrue(ScanFilter.shouldInclude("$music/a.mp3", 0, listOf(music)))
        // 在线/content 路径不受影响
        assertTrue(ScanFilter.shouldInclude("content://x/1", 1, listOf(music)))
    }

    @Test fun `SAF目录转路径`() {
        assertEquals("/storage/emulated/0/Music/Album",
            ScanFilter.treeDocIdToPath("primary:Music/Album"))
        assertEquals("/storage/emulated/0",
            ScanFilter.treeDocIdToPath("primary:"))
        assertEquals("/storage/1234-ABCD/Music",
            ScanFilter.treeDocIdToPath("1234-ABCD:Music"))
        assertNull(ScanFilter.treeDocIdToPath("nocolon"))
    }

    @Test fun `外部音频识别含m4b`() {
        assertTrue(ExternalAudio.isAudio("book.m4b", "application/octet-stream"))
        assertTrue(ExternalAudio.isAudio("song", "audio/mpeg"))
        assertTrue(ExternalAudio.isAudio("a.FLAC", null))
        assertFalse(ExternalAudio.isAudio("doc.pdf", "application/pdf"))
        assertEquals("三体", ExternalAudio.titleOf("三体.m4b"))
        assertTrue(ExternalAudio.externalId("content://x/1") < -6_000_000_000_000L)
        assertEquals(ExternalAudio.externalId("content://x/1"),
            ExternalAudio.externalId("content://x/1"))
    }
}
