package com.mucar.player.data.online

/**
 * 在线自搜候选严格匹配（1.4.36）：宁可失败不播错歌。
 *
 * 此前兜底自搜只按清洗后歌名取第一个命中，找不到同名就无条件取
 * 搜索结果第一条——翻唱同名、Live/DJ/伴奏版（cleanTitle 把版本后缀
 * 剥掉后与录音室版同名）、甚至完全另一首歌都会被当成目标播放，
 * 用户反馈「解析出来的歌货不对板」。
 *
 * 规则（任一硬伤直接拒绝，不靠总分掩盖）：
 * - 歌名：清洗归一后精确或模糊达标（OnlineStore.scoreTitleMatch），否则拒；
 * - 歌手：双方都已知且对不上（翻唱/同名异人）拒；候选歌手缺失扣分，
 *   必须靠时长佐证才过线；目标歌手未知（占位）不拦；
 * - 版本：Live/现场、DJ/Remix、伴奏/纯音乐、翻唱、加速/慢摇、
 *   钢琴/吉他/男女声等版本标记双方必须一致，多一个少一个都拒；
 * - 时长：双方已知且差 >15s 拒（不同版本/串歌），≤3s 加分、≤8s 小加分。
 * 总分门槛 [MIN_SCORE]：精确歌名+歌手吻合=160，精确+时长吻合=130，
 * 模糊歌名必须有歌手或时长佐证才过线。
 */
object SongMatch {

    const val MIN_SCORE = 90

    /** 版本类别：从原始标题/专辑文本提取，cleanTitle 剥后缀前先留痕。 */
    enum class VersionTag { LIVE, DJ_REMIX, INSTRUMENTAL, COVER, SPEED, ALT_VOICE }

    private val TAG_PATTERNS: List<Pair<VersionTag, Regex>> = listOf(
        VersionTag.LIVE to Regex("(?i)live|现场|演唱会|音乐会版|unplugged"),
        VersionTag.DJ_REMIX to Regex("(?i)\\bdj\\b|remix|混音|串烧|电音版|夜店"),
        VersionTag.INSTRUMENTAL to Regex("(?i)伴奏|纯音乐|instrumental|karaoke|off\\s*vocal|minus\\s*one"),
        VersionTag.COVER to Regex("(?i)翻唱|cover\\s*版|cover\\b"),
        VersionTag.SPEED to Regex("(?i)加速|慢摇|变速|sped\\s*up|slowed|nightcore"),
        VersionTag.ALT_VOICE to Regex("(?i)钢琴版|吉他版|女生版|男生版|女声版|男声版|合唱版|独唱版|童声版|戏腔版"),
    )

    fun versionTags(vararg texts: String?): Set<VersionTag> {
        val joined = texts.filterNotNull().joinToString(" ")
        if (joined.isBlank()) return emptySet()
        return TAG_PATTERNS.filter { it.second.containsMatchIn(joined) }
            .map { it.first }.toSet()
    }

    data class Verdict(val score: Int, val rejectReason: String? = null) {
        val accepted: Boolean get() = rejectReason == null && score >= MIN_SCORE
    }

    /**
     * 给单个候选打分。目标时长未知传 0（不做时长校验）。
     * [wantAlbum]/[gotAlbum] 只用于版本标记提取（如专辑名带 Live）。
     */
    fun score(
        wantTitle: String,
        wantArtist: String,
        wantDurationMs: Long = 0L,
        gotTitle: String,
        gotArtist: String,
        gotDurationMs: Long = 0L,
        wantAlbum: String? = null,
        gotAlbum: String? = null,
    ): Verdict {
        val titleScore = OnlineStore.scoreTitleMatch(
            OnlineStore.normalizedTitle(wantTitle),
            OnlineStore.normalizedTitle(gotTitle),
        )
        if (titleScore == 0) return Verdict(0, "歌名不符")

        val wantTags = versionTags(wantTitle, wantAlbum)
        val gotTags = versionTags(gotTitle, gotAlbum)
        if (wantTags != gotTags) {
            return Verdict(0, "版本不符(目标$wantTags/候选$gotTags)")
        }

        var score = titleScore
        val wantArtists = OnlineStore.artistKeys(wantArtist)
        val gotArtists = OnlineStore.artistKeys(gotArtist)
        when {
            wantArtists.isEmpty() -> Unit // 目标歌手未知，靠歌名+时长
            gotArtists.isEmpty() -> score -= 30 // 候选无歌手信息，不可验证
            OnlineStore.artistMatches(wantArtists, gotArtist) -> score += 60
            else -> return Verdict(0, "歌手不符")
        }

        if (wantDurationMs > 0 && gotDurationMs > 0) {
            val diff = kotlin.math.abs(wantDurationMs - gotDurationMs)
            when {
                diff > 15_000L -> return Verdict(0, "时长差${diff / 1000}s")
                diff <= 3_000L -> score += 30
                diff <= 8_000L -> score += 15
            }
        }
        return if (score >= MIN_SCORE) Verdict(score)
        else Verdict(score, "总分$score<${MIN_SCORE}")
    }

    /**
     * 从候选里挑最佳合格者；全不合格返回 null（宁可失败）。
     * 同分取靠前者（插件搜索排序本身有相关性权重）。
     */
    fun <T> pickBest(
        candidates: List<T>,
        wantTitle: String,
        wantArtist: String,
        wantDurationMs: Long = 0L,
        wantAlbum: String? = null,
        titleOf: (T) -> String,
        artistOf: (T) -> String,
        durationOf: (T) -> Long = { 0L },
        albumOf: (T) -> String? = { null },
    ): T? = candidates
        .map { it to score(
            wantTitle, wantArtist, wantDurationMs,
            titleOf(it), artistOf(it), durationOf(it), wantAlbum, albumOf(it),
        ) }
        .filter { it.second.accepted }
        .maxByOrNull { it.second.score }
        ?.first
}
