package com.mucar.player.data

import com.mucar.player.data.online.FillEligibility
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.4.15 歌词/封面补全资格：官方协议 lyric/pic 只对 local 伪源可用。 */
class FillEligibilityTest {

    @Test
    fun localSourceWithDeclaredActionEligible() {
        assertTrue(
            FillEligibility.eligible(
                listOf("tx", "kw", "local"), listOf("musicUrl", "lyric", "pic"), "lyric",
            ),
        )
    }

    @Test
    fun undeclaredActionSkipped() {
        // 万象这类只声明 musicUrl 的脚本不再被调 lyric/pic
        assertFalse(
            FillEligibility.eligible(
                listOf("tx", "wy", "kw", "local"), listOf("musicUrl"), "lyric",
            ),
        )
        assertFalse(
            FillEligibility.eligible(
                listOf("local"), listOf("musicUrl", "lyric"), "pic",
            ),
        )
    }

    @Test
    fun noLocalSourceSkipped() {
        // 声明了 lyric 但没声明 local 源：官方协议下调了也只会「不支持」
        assertFalse(
            FillEligibility.eligible(listOf("tx", "kw"), listOf("lyric", "pic"), "lyric"),
        )
        assertFalse(FillEligibility.eligible(emptyList(), listOf("lyric"), "lyric"))
    }

    @Test
    fun alreadyFailedSkipped() {
        assertFalse(
            FillEligibility.eligible(
                listOf("local"), listOf("lyric"), "lyric", alreadyFailed = true,
            ),
        )
    }
}
