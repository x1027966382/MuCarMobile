package com.mucar.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualLyricTest {
    @Test fun `序列化带时间戳`() {
        val lyrics = Lyrics(
            listOf(LrcLine(0, "第一行"), LrcLine(65_430, "第二行")),
            synced = true,
        )
        assertEquals("[00:00.00]第一行\n[01:05.43]第二行",
            ManualLyricLogic.serialize(lyrics))
        assertEquals("", ManualLyricLogic.serialize(null))
    }

    @Test fun `编辑校验去译文行与空行`() {
        val raw = "\n[00:01.00]你好\n[00:02.00][lang:en]hello\n[00:03.00]世界\n\n"
        assertEquals("[00:01.00]你好\n[00:03.00]世界",
            ManualLyricLogic.normalizeEdited(raw))
        assertNull(ManualLyricLogic.normalizeEdited("  \n\n"))
        assertNull(ManualLyricLogic.normalizeEdited("[00:01.00]\n[00:02.00]"))
        assertEquals("纯文本一行\n第二行",
            ManualLyricLogic.normalizeEdited("纯文本一行\r\n第二行"))
    }

    @Test fun `预览去时间戳`() {
        val lines = ManualLyricLogic.previewLines(
            "[00:01.00]<00:01.00>你<00:01.50>好\n[00:03.00]世界", 4,
        )
        assertEquals(listOf("你好", "世界"), lines)
        assertTrue(ManualLyricLogic.lineCount("[00:01.00]a\n\n[00:02.00]b") == 2)
    }
}
