package com.mucar.player.data.online

/**
 * 在线补全「按缺口决定要不要联网」的纯判定（无 Android 依赖，可单测）。
 *
 * 背景（1.4.16 前）：切歌补全无条件发 lookup——本地内嵌歌词已上屏、
 * 封面已在本地、详情已缓存时仍四源并发搜索；更糟的是 lookup 内部
 * 「命中 id 为空」也算缺口，本地齐全但平台没命中的歌每次切过来都重搜，
 * 快速切歌时请求堆积、音频 underrun。
 *
 * 规则：
 * - 歌词缺口 = 自动歌词开 && 本地无歌词 && 缓存无歌词 && 歌词负缓存过期
 * - 封面缺口 = 自动封面开 && 本地/缓存无可用封面 && 未查过或负缓存过期
 *   （失效的旧 QQ 封面域名例外：允许重查一次换新端点）
 * - 详情（年份/专辑）只是搭便车：仅当歌词/封面已有真实缺口、反正要联网
 *   搜索时顺带补，**单独不构成联网理由**。否则每首本地歌词封面齐全的新歌
 *   首播都要为年份跑一轮四源（真机日志补全总耗时 1.5–1.9s 的主因）。
 *   手动「重新匹配」/批量补全走 force，不受此限。
 * - 命中 id 不再单独构成自动补全缺口：评论页打开时自会解析 id
 *   （CommentStore），手动「重新匹配」/批量补全走 force 仍会顺带拿 id。
 * - 负缓存按项计时：歌词查过没查到，6 小时内不重试歌词，但不挡
 *   后来才开启的自动封面（反之亦然）。
 */
object FillNeeds {

    const val NEGATIVE_TTL_MS = 6 * 60 * 60 * 1000L

    data class Needs(
        val lyrics: Boolean = false,
        val cover: Boolean = false,
        val meta: Boolean = false,
    ) {
        val any: Boolean get() = lyrics || cover || meta
    }

    /** 缓存快照（调用方从 OnlineStore.Result 映射，避免纯逻辑依赖 Android 类型） */
    data class Cached(
        val hasLyrics: Boolean = false,
        val hasCoverUrl: Boolean = false,
        val hasStaleCoverUrl: Boolean = false,
        val metaChecked: Boolean = false,
        val invalidYear: Boolean = false,
        /** 上次真正为歌词联网的时间，0 = 从未 */
        val lyricsCheckedAt: Long = 0L,
        /** 上次真正为封面/详情联网的时间，0 = 从未 */
        val metaCheckedAt: Long = 0L,
    )

    /**
     * 本地歌词质量是否足够、不用再联网找更好的：
     * 逐字或带时间轴且行数像一首完整的歌（≥5 行）才算满足；
     * 纯文本/只有几行残句仍算缺口，在线拿到带时间轴的会升级替换。
     */
    fun localLyricsGoodEnough(lineCount: Int, synced: Boolean, wordLevel: Boolean): Boolean =
        lineCount >= 5 && (synced || wordLevel)

    private fun fresh(checkedAt: Long, now: Long): Boolean =
        checkedAt > 0L && now - checkedAt < NEGATIVE_TTL_MS

    fun decide(
        autoLyrics: Boolean,
        autoCover: Boolean,
        wantMeta: Boolean = true,
        hasLocalLyrics: Boolean,
        hasLocalCover: Boolean,
        cached: Cached?,
        now: Long,
    ): Needs {
        val c = cached ?: Cached()
        val lyrics = autoLyrics && !hasLocalLyrics && !c.hasLyrics &&
            !fresh(c.lyricsCheckedAt, now)
        // 封面已查过（metaChecked）且没查到：负缓存期内不重试；
        // 失效封面域名要换新端点，同样受负缓存约束避免每次切歌重搜。
        val coverGap = !hasLocalCover && (!c.hasCoverUrl || c.hasStaleCoverUrl)
        val cover = autoCover && coverGap &&
            !(c.metaChecked && fresh(c.metaCheckedAt, now)) &&
            // 老缓存没有 metaCheckedAt（=0）但 metaChecked=true：视为已查过，
            // 无封面时不再自动重搜（与旧行为一致，手动重新匹配可 force）。
            !(c.metaChecked && c.metaCheckedAt == 0L && !c.hasStaleCoverUrl)
        val metaGap = wantMeta && (cached == null || c.invalidYear) &&
            !fresh(c.metaCheckedAt, now) &&
            !(c.metaChecked && c.metaCheckedAt == 0L && !c.invalidYear)
        // 详情搭便车：没有歌词/封面真实缺口时不为年份/专辑单独联网
        val meta = metaGap && (lyrics || cover)
        return Needs(lyrics = lyrics, cover = cover, meta = meta)
    }
}
