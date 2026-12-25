package com.mucar.player.data

import kotlin.random.Random

/**
 * 随机播放起始曲的纯逻辑。
 *
 * 旧实现 playAllShuffled 先 play(songs, 0) 再开 shuffleMode，
 * ExoPlayer 的 shuffleOrder 只决定后续顺序，当前曲固定为队列第一首，
 * 所以每次点随机播放都从同一首开始。起始 index 必须真随机。
 */
object ShuffleStart {

    /**
     * 在 [0, size) 内随机选起始下标。
     * [avoidIndex] 为上一次的起始下标时尽量避开（size>1），
     * 避免连点随机又撞上同一首；size<=1 时返回 0。
     */
    fun pickIndex(size: Int, avoidIndex: Int = -1, random: Random = Random.Default): Int {
        if (size <= 1) return 0
        var idx = random.nextInt(size)
        if (idx == avoidIndex) {
            idx = (idx + 1 + random.nextInt(size - 1)) % size
        }
        return idx
    }
}
