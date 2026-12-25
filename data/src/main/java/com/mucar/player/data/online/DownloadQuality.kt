package com.mucar.player.data.online

/**
 * 下载音质档位（MuMusic 内部档位 key，纯逻辑可单测；调用插件时映射为 MusicFree quality）。
 *
 * 档位取值：128k / 192k / 320k / flac / flac24bit。MusicFree 插件按全档位尝试，
 * 解析失败自动降档（flac24bit -> flac -> 320k -> 192k -> 128k），
 * 保证选了高音质也不会下不下来，只是实际档位可能低于所选（清单记录实际档位）。
 */
object DownloadQuality {

    /** 从高到低的档位 key */
    val TIERS = listOf("flac24bit", "flac", "320k", "192k", "128k")

    const val DEFAULT = "320k"

    fun label(key: String): String = when (key) {
        "flac24bit" -> "FLAC 24bit（无损）"
        "flac" -> "FLAC（无损）"
        "320k" -> "320k（高品质）"
        "192k" -> "192k"
        "128k" -> "128k（省流量）"
        else -> key
    }

    fun normalize(key: String?): String =
        key?.trim()?.lowercase()?.takeIf { it in TIERS } ?: DEFAULT

    /** 从所选档位开始的降档尝试序列（含所选本身） */
    fun fallbackChain(selected: String?): List<String> {
        val start = TIERS.indexOf(normalize(selected))
        return TIERS.drop(start)
    }

    /**
     * 汇总所有启用插件声明的音质（并集，按档位高低排序）。
     * 没有任何插件声明时返回全档位（旧插件未记录 qualitys，尝试时降档兜底）。
     */
    fun available(declared: Collection<List<String>>): List<String> {
        val union = declared.flatten().map { it.trim().lowercase() }.toSet()
        val hit = TIERS.filter { it in union }
        return hit.ifEmpty { TIERS }
    }
}
