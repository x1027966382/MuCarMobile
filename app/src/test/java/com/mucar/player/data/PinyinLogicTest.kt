package com.mucar.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 拼音过滤纯逻辑：全拼/首字母/声调剥离/查询归一/直查优先。 */
class PinyinLogicTest {

    // ICU Han-Latin 对「周杰伦」的转写形态
    private val zhou = "zhōu jié lún"

    @Test
    fun syllablesStripTones() {
        assertEquals(listOf("zhou", "jie", "lun"), PinyinLogic.syllables(zhou))
        assertEquals(
            "zhoujielun" to "zjl",
            PinyinLogic.keysOf(zhou),
        )
        // ü 的转写形态（ICU 给 lǜ）
        assertEquals(listOf("lu"), PinyinLogic.syllables("lǜ"))
    }

    @Test
    fun fullPinyinAndInitialsMatch() {
        assertTrue(PinyinLogic.matches("周杰伦", "zhou", zhou))
        assertTrue(PinyinLogic.matches("周杰伦", "zhoujie", zhou))
        assertTrue(PinyinLogic.matches("周杰伦", "zhou jie", zhou))
        assertTrue(PinyinLogic.matches("周杰伦", "ZJL", zhou))
        assertTrue(PinyinLogic.matches("周杰伦", "jl", zhou))
        assertFalse(PinyinLogic.matches("周杰伦", "zhang", zhou))
        assertFalse(PinyinLogic.matches("周杰伦", "zjx", zhou))
    }

    @Test
    fun directMatchAndCjkQuerySkipPinyin() {
        assertTrue(PinyinLogic.matches("周杰伦", "杰伦", zhou))
        assertTrue(PinyinLogic.matches("Adele", "ade", "Adele"))
        assertFalse(PinyinLogic.isPinyinQuery("杰伦"))
        assertFalse(PinyinLogic.isPinyinQuery("zhou杰"))
        assertTrue(PinyinLogic.isPinyinQuery("zhou2"))
        assertFalse(PinyinLogic.isPinyinQuery("  "))
    }

    @Test
    fun blankQueryMatchesEverything() {
        assertTrue(PinyinLogic.matches("周杰伦", "", zhou))
        assertTrue(PinyinLogic.matches("周杰伦", "  ", zhou))
    }

    @Test
    fun containsCjkDetection() {
        assertTrue(PinyinLogic.containsCjk("周杰伦"))
        assertTrue(PinyinLogic.containsCjk("Jay 周"))
        assertFalse(PinyinLogic.containsCjk("Adele 25"))
    }
}
