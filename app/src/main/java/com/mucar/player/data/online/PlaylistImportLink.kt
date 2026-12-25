package com.mucar.player.data.online

/**
 * 各平台收藏歌单分享文本识别：从整段分享文案里抽出链接，并按域名/文案
 * 判断平台。只做纯文本识别，真正解析歌单仍交给声明 importPlaylist 的
 * MusicFree 插件；平台关键词用于把对应平台插件排到前面优先尝试。
 */
object PlaylistImportLink {

    data class Recognized(
        val url: String,
        val platformLabel: String,
        val pluginKeywords: List<String>,
    )

    private data class Platform(
        val label: String,
        val hosts: List<String>,
        val textHints: List<String>,
        val pluginKeywords: List<String>,
    )

    private val platforms = listOf(
        Platform(
            "QQ音乐",
            listOf("y.qq.com", "c.y.qq.com", "i.y.qq.com", "qqmusic"),
            listOf("QQ音乐", "QQ 音乐"),
            listOf("qq", "QQ音乐", "腾讯"),
        ),
        Platform(
            "网易云音乐",
            listOf("music.163.com", "163cn.tv", "y.music.163.com"),
            listOf("网易云音乐", "网易云"),
            listOf("netease", "网易", "163"),
        ),
        Platform(
            "酷狗音乐",
            listOf("kugou.com", "t1.kugou.com", "m.kugou.com"),
            listOf("酷狗音乐", "酷狗"),
            listOf("kugou", "酷狗", "kg"),
        ),
        Platform(
            "酷我音乐",
            listOf("kuwo.cn", "m.kuwo.cn"),
            listOf("酷我音乐", "酷我"),
            listOf("kuwo", "酷我", "kw"),
        ),
        Platform(
            "哔哩哔哩",
            listOf("bilibili.com", "b23.tv"),
            listOf("哔哩哔哩", "bilibili", "B站"),
            listOf("bilibili", "哔哩", "bili"),
        ),
        Platform(
            "汽水音乐",
            listOf("qishui.douyin.com", "music.douyin.com", "douyin.com"),
            listOf("汽水音乐", "汽水"),
            listOf("qishui", "汽水", "douyin"),
        ),
        Platform(
            "咪咕音乐",
            listOf("music.migu.cn", "migu.cn"),
            listOf("咪咕音乐", "咪咕"),
            listOf("migu", "咪咕", "mg"),
        ),
        Platform(
            "Spotify",
            listOf("open.spotify.com", "spotify.link"),
            listOf("Spotify"),
            listOf("spotify"),
        ),
        Platform(
            "Apple Music",
            listOf("music.apple.com"),
            listOf("Apple Music", "苹果音乐"),
            listOf("apple", "苹果"),
        ),
        Platform(
            "YouTube Music",
            listOf("music.youtube.com", "youtube.com", "youtu.be"),
            listOf("YouTube Music", "YouTube"),
            listOf("youtube", "ytmusic"),
        ),
    )

    private val urlRegex = Regex("""https?://[^\s<>"'，。；、）】》]+""", RegexOption.IGNORE_CASE)

    /** 从分享文本抽第一条链接；没有链接返回 null。 */
    fun extractUrl(text: String): String? =
        urlRegex.find(text)?.value?.trimEnd('.', ',', ';', ':', ')', ']', '}', '。', '，', '；', '：', '）', '】', '》')

    /** 识别分享文本/链接所属平台；有链接但平台未知时标签为「未知平台」。 */
    fun recognize(text: String): Recognized? {
        val url = extractUrl(text) ?: return null
        val lowerUrl = url.lowercase()
        val platform = platforms.firstOrNull { p ->
            p.hosts.any { it in lowerUrl } || p.textHints.any { it in text }
        }
        return Recognized(
            url = url,
            platformLabel = platform?.label ?: "未知平台",
            pluginKeywords = platform?.pluginKeywords ?: emptyList(),
        )
    }

    /** 插件与平台的匹配分：名字/来源键含平台关键词得分高，排序时优先。 */
    fun pluginScore(pluginName: String, sources: List<String>, keywords: List<String>): Int {
        if (keywords.isEmpty()) return 0
        val haystack = (pluginName + " " + sources.joinToString(" ")).lowercase()
        return keywords.count { it.lowercase() in haystack }
    }
}
