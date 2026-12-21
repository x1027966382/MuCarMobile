package com.mucar.player

import com.mucar.player.data.online.QqStore


/**
 * 播放页「在线匹配」面板的状态。播放页按钮和设置页「重新匹配当前歌曲」共用同一套逻辑。
 * 单独抽出来而不是直接读 onlineDetail，是因为查询是异步的：必须能表达「正在查」、
 * 「开关没开」和「查询期间切歌、结果作废」这三种中间态。
 */
data class OnlineMatchUi(
    val running: Boolean = false,
    val songId: Long = -1L,
    val songTitle: String = "",
    val queryTitle: String = "",
    val queryArtist: String = "",
    val finished: Boolean = false,
    /** 在线补全总开关没开 */
    val disabled: Boolean = false,
    /** 查询期间切歌，结果作废 */
    val aborted: Boolean = false,
    val lyricLine: String = "",
    val coverLine: String = "",
    val detailLine: String = "",
    /** 翻译歌词命中情况：播放页「匹配」面板第 4 行 */
    val translationLine: String = "",
    val note: String = "",
    val storefront: String? = null,
    val hasAny: Boolean = false,
)

/**
 * 播放页第三页「评论」的状态。评论只在联网时加载、不落盘，所以这里同时要表达
 * 「正在拉」「拉过了」「拉失败（带原因）」「还有下一页」四种情况。
 *
 * 3.2.1 增加命中曲目名与检索词，方便用户看到「匹配到了哪首」并在匹配不到时改词重试。
 */
data class CommentsUi(
    val songId: Long = -1L,
    val loading: Boolean = false,
    val hot: List<QqStore.CommentItem> = emptyList(),
    val latest: List<QqStore.CommentItem> = emptyList(),
    val total: Int = 0,
    val page: Int = 0,
    val hasMore: Boolean = false,
    val loaded: Boolean = false,
    val note: String = "",
    /** 命中的 QQ音乐曲目名/歌手，空串表示本次还没解析出曲目 */
    val hitTitle: String = "",
    val hitArtist: String = "",
    /** 曲目 id 来源：cache / search / query，用于诊断文案 */
    val resolvedBy: String = "",
    /** 本次实际用的检索词，给「改歌名·歌手」输入框回显 */
    val queryTitle: String = "",
    val queryArtist: String = "",
    /** 用户是否手动改过检索词；只有它为 true 时刷新才把检索词传给解析层 */
    val userEdited: Boolean = false,
    /** 没能解析出曲目时的具体原因 */
    val resolveNote: String = "",
    /** 3.4.7 本次成功返回评论的平台，如「QQ音乐 + 网易云 + 酷狗音乐」 */
    val sources: String = "",
)
