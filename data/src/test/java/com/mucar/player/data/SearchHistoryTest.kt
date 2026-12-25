package com.mucar.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 搜索历史：置顶去重、上限、单删、编解码容错。 */
class SearchHistoryTest {

    @Test
    fun addPutsNewestFirstAndDedupesCaseInsensitive() {
        var h = emptyList<String>()
        h = SearchHistoryLogic.add(h, "周杰伦")
        h = SearchHistoryLogic.add(h, " Adele ")
        h = SearchHistoryLogic.add(h, "adele")
        assertEquals(listOf("adele", "周杰伦"), h)
    }

    @Test
    fun blankTermNotRecordedAndLongTermTruncated() {
        val h = listOf("a")
        assertEquals(h, SearchHistoryLogic.add(h, "   "))
        val long = "x".repeat(150)
        assertEquals(
            SearchHistoryLogic.MAX_TERM_LENGTH,
            SearchHistoryLogic.add(emptyList(), long).single().length,
        )
    }

    @Test
    fun capsAtMaxEntriesDroppingOldest() {
        var h = emptyList<String>()
        repeat(30) { h = SearchHistoryLogic.add(h, "词$it") }
        assertEquals(SearchHistoryLogic.MAX_ENTRIES, h.size)
        assertEquals("词29", h.first())
        assertTrue("词0" !in h)
    }

    @Test
    fun removeSingleEntry() {
        val h = listOf("周杰伦", "Adele", "林俊杰")
        assertEquals(listOf("周杰伦", "林俊杰"), SearchHistoryLogic.remove(h, "adele"))
        assertEquals(h, SearchHistoryLogic.remove(h, "不存在"))
        assertEquals(h, SearchHistoryLogic.remove(h, " "))
    }

    @Test
    fun encodeDecodeRoundTripAndToleratesGarbage() {
        val h = listOf("周杰伦", "Adele", "a\"b\\c")
        assertEquals(h, SearchHistoryLogic.decode(SearchHistoryLogic.encode(h)))
        assertEquals(emptyList<String>(), SearchHistoryLogic.decode(null))
        assertEquals(emptyList<String>(), SearchHistoryLogic.decode(""))
        assertEquals(emptyList<String>(), SearchHistoryLogic.decode("not json"))
        assertEquals(emptyList<String>(), SearchHistoryLogic.decode("{}"))
        // 混入数字/空串/重复项只丢坏项
        assertEquals(
            listOf("周杰伦"),
            SearchHistoryLogic.decode("[\"周杰伦\", 42, \"\", \"周杰伦\"]"),
        )
    }
}
