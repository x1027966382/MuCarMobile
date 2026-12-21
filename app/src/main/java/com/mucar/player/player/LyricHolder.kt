package com.mucar.player.player

import com.mucar.player.data.Lyrics

/**
 * 跨组件共享的「当前歌词源」。
 *
 * 为什么需要：锁屏 / 通知栏歌词由 SystemLyrics 写入 MediaSession 元数据实现，
 * 而「算当前是哪一句歌词」的驱动循环以前只在 MainViewModel(viewModelScope) 里跑。
 * 手机端 App 一退后台或杀进程，ViewModel 就销毁、循环停摆，锁屏歌词从此不再更新——
 * 车机常亮所以没暴露。把歌词喂给系统的驱动移到 PlaybackService(前台服务，播放期间进程常驻)。
 *
 * ViewModel 负责在歌词加载/偏移变化时写入这里；PlaybackService 负责按播放位置读取并喂给 SystemLyrics。
 */
object LyricHolder {
    /** 当前曲目的歌词（含逐行时间轴）。null 表示无歌词/未加载 */
    @Volatile
    var lyrics: Lyrics? = null

    /** 歌词时间偏移(ms)，用户在歌词面板手动校准用 */
    @Volatile
    var offsetMs: Long = 0L

    /** 根据播放位置算出当前应显示的歌词行；无同步歌词返回 null */
    fun lineAt(positionMs: Long): String? {
        val l = lyrics ?: return null
        if (!l.synced || l.lines.isEmpty()) return null
        val pos = positionMs + offsetMs
        val idx = l.lines.indexOfLast { it.timeMs <= pos }
        return if (idx >= 0) l.lines[idx].text.takeIf { it.isNotBlank() } else null
    }

    /** 换歌 / 清空 */
    fun clear() {
        lyrics = null
        offsetMs = 0L
    }
}
