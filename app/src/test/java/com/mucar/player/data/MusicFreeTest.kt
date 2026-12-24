package com.mucar.player.data

import com.mucar.player.data.online.MusicFreeHost
import com.mucar.player.data.online.ScriptProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicFreeTest {

    @Test
    fun protocolDetect() {
        assertEquals(
            "lx",
            ScriptProtocol.detect(
                "/*! @name 测试 */ const {on,send}=globalThis.lx; on('request',()=>{})",
            ),
        )
        assertEquals(
            "musicfree",
            ScriptProtocol.detect(
                "const axios=require('axios'); module.exports={platform:'x'," +
                    "async search(){},async getMediaSource(){}}",
            ),
        )
        assertEquals("unknown", ScriptProtocol.detect("var a=1"))
        // 混淆插件无 module.exports 字面量：文本 unknown，但导入走执行后验不拒绝
        val obfuscated = "var _a=['exp','orts'];module[_a[0]+_a[1]]={platform:'x'}"
        assertEquals("unknown", ScriptProtocol.detect(obfuscated))
    }

    @Test
    fun qualityMapping() {
        assertEquals("low", MusicFreeHost.mfQuality("128k"))
        assertEquals("standard", MusicFreeHost.mfQuality("192k"))
        assertEquals("high", MusicFreeHost.mfQuality("320k"))
        assertEquals("super", MusicFreeHost.mfQuality("flac"))
        assertEquals("super", MusicFreeHost.mfQuality("flac24bit"))
        assertEquals("128k", MusicFreeHost.qualityTier("low"))
        assertEquals("320k", MusicFreeHost.qualityTier("high"))
        assertEquals("flac", MusicFreeHost.qualityTier("super"))
    }

    @Test
    fun parseHitsSecondsAndMs() {
        val hits = MusicFreeHost.parseHits(
            """{"isEnd":true,"data":[
              {"id":123,"title":"晴天","artist":"周杰伦","album":"叶惠美",
               "duration":269,"artwork":"https://x/c.jpg","extra":"keep"},
              {"id":"a2","title":"毫秒歌","artist":"某人","duration":200000},
              {"id":"a3","title":"","artist":"无名"}
            ]}""",
        )
        assertEquals(2, hits.size)
        assertEquals("123", hits[0].id)
        assertEquals(269_000L, hits[0].durationMs)
        assertEquals("https://x/c.jpg", hits[0].coverUrl)
        assertTrue(hits[0].itemJson.contains("extra"))
        assertEquals(200_000L, hits[1].durationMs)
        assertEquals("mf:酷我", MusicFreeHost.sourceKey("酷我"))
    }
}
