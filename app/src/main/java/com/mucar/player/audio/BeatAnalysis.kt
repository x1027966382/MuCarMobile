package com.mucar.player.audio

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * 智能混音（AutoMix）的节拍分析：纯逻辑，不依赖 Android，可单测。
 *
 * ## 算法
 * 1. **Onset 包络**：10ms hop 计算短时能量，取对数能量的正差分。
 *    鼓点/拨弦等瞬态会让能量陡升，包络峰值 ≈ 击打时刻。
 *    额外做一条低频强调通道（一阶低通后同样取差分）与全频通道加权合并，
 *    因为底鼓是节拍最可靠的来源，人声的辅音瞬态则容易误报。
 * 2. **BPM**：对 onset 包络做自相关，lag 范围对应 55~185 BPM，
 *    用谐波梳状加权（period、2×period、period/2）抑制倍频/半频错误，
 *    再乘一个以 120 BPM 为中心的弱先验。抛物线插值细化周期。
 * 3. **相位**：固定周期后，把包络按周期折叠，峰值相位即拍点位置。
 * 4. **小节（4/4 假设）**：在 4 个拍位里挑 onset 总量最强的一个作强拍（downbeat）。
 *
 * ## 诚实边界
 * - 只假设 4/4 拍。3/4、6/8、自由节奏（古典、爵士、现场）会分析失败或置信度低，
 *   调用方必须按 [BeatGrid.confidence] 回退普通交叉淡化。
 * - BPM 可能差一倍（70 vs 140）。谐波加权只能降低概率，不能根除；
 *   好在对拍过渡对倍频错误不敏感——140 的网格包含 70 的全部拍点。
 * - 变速歌曲（live、rubato）整段只有一个网格，尾部可能漂移。
 *   所以分析窗口取「当前曲尾部 / 下一曲头部」，只保证过渡点附近对齐。
 */
data class BeatGrid(
    /** 每分钟拍数 */
    val bpm: Double,
    /** 一拍时长（ms） */
    val beatIntervalMs: Double,
    /** 强拍（小节第一拍）在曲目时间轴上的位置（ms），网格按小节周期无限外推 */
    val downbeatMs: Long,
    /** 每小节拍数，目前恒为 4 */
    val beatsPerBar: Int = 4,
    /** 0~1，低于 [BeatAnalysis.MIN_CONFIDENCE] 应回退普通交叉淡化 */
    val confidence: Float,
) {
    val barIntervalMs: Double get() = beatIntervalMs * beatsPerBar

    /** >= [positionMs] 的第一个小节边界 */
    fun nextBarBoundaryMs(positionMs: Long): Long {
        val bar = barIntervalMs
        if (bar <= 0.0) return positionMs
        val k = kotlin.math.ceil((positionMs - downbeatMs) / bar)
        return (downbeatMs + k * bar).roundToLong()
    }

    /** <= [positionMs] 的最后一个小节边界 */
    fun prevBarBoundaryMs(positionMs: Long): Long {
        val bar = barIntervalMs
        if (bar <= 0.0) return positionMs
        val k = kotlin.math.floor((positionMs - downbeatMs) / bar)
        return (downbeatMs + k * bar).roundToLong()
    }
}

/** 一次智能混音过渡的计划：何时开始叠、下一首从哪一秒切入 */
data class AutoMixPlan(
    /** 当前曲播放位置到达这里时开始交叉（ms） */
    val startAtPosMs: Long,
    /** 下一首的切入位置（ms），其强拍将与当前曲的小节边界对齐 */
    val nextStartPosMs: Long,
    /** 两首歌强拍重合的时刻（当前曲时间轴，ms） */
    val alignAtPosMs: Long,
    /** 实际交叉时长 = 当前曲时长 - startAtPosMs */
    val fadeMs: Long,
    val currentBpm: Double,
    val nextBpm: Double,
)

object BeatAnalysis {

    const val MIN_CONFIDENCE = 0.22f // 1.4.5 放宽：旧门槛让大量流行歌回退普通交叉，效果听不出来

    private const val MIN_BPM = 55.0
    private const val MAX_BPM = 185.0
    private const val HOP_MS = 10.0

    /**
     * 分析一段单声道 PCM。
     *
     * @param samples 单声道 float 样本，范围约 -1~1
     * @param sampleRate 采样率
     * @param segmentStartMs 这段样本在曲目时间轴上的起点（ms），
     *   返回的 [BeatGrid.downbeatMs] 已换算回曲目时间轴
     * @return 置信度不足或信号太弱时返回 null（调用方回退普通交叉淡化）
     */
    fun analyze(samples: FloatArray, sampleRate: Int, segmentStartMs: Long, minConfidence: Float = MIN_CONFIDENCE): BeatGrid? {
        if (sampleRate <= 0 || samples.size < sampleRate * 6) return null
        val onset = onsetEnvelope(samples, sampleRate) ?: return null
        val frames = onset.size
        // 包络帧率 = 100fps（10ms hop）
        val minLag = (60_000.0 / MAX_BPM / HOP_MS).toInt() // ~32
        val maxLag = (60_000.0 / MIN_BPM / HOP_MS).toInt() // ~109
        if (frames < maxLag * 4) return null

        // 去均值，避免直流分量让所有 lag 都相关
        val mean = onset.average().toFloat()
        val env = FloatArray(frames) { onset[it] - mean } // 全量去均值：留直流会让白噪声也显得强周期
        val energy = env.sumOf { (it * it).toDouble() }
        if (energy <= 1e-9) return null

        fun autocorr(lag: Int): Double {
            if (lag <= 0 || lag >= frames) return 0.0
            var sum = 0.0
            var i = 0
            val limit = frames - lag
            while (i < limit) {
                sum += env[i].toDouble() * env[i + lag]
                i++
            }
            // 按重叠长度归一化，否则短 lag 天然占便宜
            return sum / limit
        }

        var bestLag = -1
        var bestScore = Double.NEGATIVE_INFINITY
        val scores = DoubleArray(maxLag + 1)
        for (lag in minLag..maxLag) {
            val bpm = 60_000.0 / (lag * HOP_MS)
            // 谐波梳：真周期在 2 倍 lag 处也相关，半周期处弱相关；
            // 只看单点自相关最容易选中半频（慢歌被测成一半 BPM 的反面）
            var score = autocorr(lag) + 0.5 * autocorr(lag * 2) + 0.25 * autocorr(lag / 2)
            // 弱先验：流行音乐 BPM 多在 80~160，中心 118，对数正态
            val prior = exp(-0.5 * sq(ln(bpm / 118.0) / 0.45))
            score *= 0.55 + 0.45 * prior
            scores[lag] = score
            if (score > bestScore) {
                bestScore = score
                bestLag = lag
            }
        }
        if (bestLag < 0) return null

        // 置信度：归一化自相关峰值（周期性强度）为主。
        // 不能用峰/中位数：稀疏 onset（电子鼓）多数 lag 分数为 0，中位数为 0 会误判。
        val variance = energy / frames
        val normPeak = if (variance > 1e-12) autocorr(bestLag) / variance else 0.0
        // normPeak ~0.08 弱（接近噪声）、~0.35 强（稳定律动）；映射到 0~1
        val confidence = ((normPeak - 0.08) / 0.27).toFloat().coerceIn(0f, 1f)
        if (confidence < minConfidence) return null

        // 抛物线插值细化周期（帧级精度 10ms 对 500ms 周期是 2% 误差，值得修）
        val refinedLag = parabolicPeak(scores, bestLag)
        val beatMs = refinedLag * HOP_MS
        val bpm = 60_000.0 / beatMs

        // 相位：按周期折叠包络，找峰值相位
        val periodFrames = refinedLag
        val phaseBins = max(8, periodFrames.toInt())
        val folded = DoubleArray(phaseBins)
        for (i in env.indices) {
            val bin = ((i % periodFrames) / periodFrames * phaseBins).toInt()
                .coerceIn(0, phaseBins - 1)
            folded[bin] += env[i]
        }
        var bestBin = 0
        for (b in 1 until phaseBins) if (folded[b] > folded[bestBin]) bestBin = b
        var beatPhaseMs = (bestBin + 0.5) / phaseBins * beatMs
        // 相位在周期末尾等价于下一拍前几毫秒，归一到 [-beat/2, beat/2) 避免强拍错位一拍
        if (beatPhaseMs > beatMs / 2) beatPhaseMs -= beatMs

        // 强拍：在 4 个拍位中挑 onset 总量最强者
        var bestBeatInBar = 0
        var bestBeatStrength = Double.NEGATIVE_INFINITY
        for (beatInBar in 0 until 4) {
            var strength = 0.0
            var t = beatPhaseMs + beatInBar * beatMs
            while (t < frames * HOP_MS) {
                val idx = (t / HOP_MS).toInt()
                // 拍点附近 ±30ms 取最大值，容忍演奏的人性化偏差
                var local = 0f
                for (d in -3..3) {
                    val j = idx + d
                    if (j in env.indices && env[j] > local) local = env[j]
                }
                strength += local
                t += beatMs * 4
            }
            if (strength > bestBeatStrength) {
                bestBeatStrength = strength
                bestBeatInBar = beatInBar
            }
        }
        val downbeatInSegment = beatPhaseMs + bestBeatInBar * beatMs
        return BeatGrid(
            bpm = bpm,
            beatIntervalMs = beatMs,
            downbeatMs = segmentStartMs + downbeatInSegment.roundToLong(),
            beatsPerBar = 4,
            confidence = confidence,
        )
    }

    /**
     * 规划过渡：让下一首的强拍落在当前曲的一个小节边界上。
     *
     * 名义交叉点在 `duration - fadeMs`。在其附近挑一个当前曲小节边界 B 作为
     * 对齐点（优先交叉中段附近），再反推下一首的切入位置 s0 与实际开始时刻 T：
     * 下一首在 T 时刻从 s0 开始播，其强拍在 T + (nextDownbeat - s0) 到达，
     * 令其等于 B。s0 不为负、T 不早于名义点前一个小节、不晚于留给交接的提前量。
     *
     * @param leadMs 交接提前量（曲线走完前要留给双播放器换手的时间）
     * @return 任一网格置信度不足或约束无解时返回 null（回退普通交叉淡化）
     */
    fun planTransition(
        current: BeatGrid,
        next: BeatGrid,
        currentDurationMs: Long,
        fadeMs: Long,
        leadMs: Long,
        minConfidence: Float = MIN_CONFIDENCE,
    ): AutoMixPlan? = planTransitionWithReason(
        current, next, currentDurationMs, fadeMs, leadMs, minConfidence,
    ).first

    /**
     * 同 [planTransition]，但无计划时给出具体原因（日志诊断用）：
     * 以前只记「节拍不稳/在线流」，日志里分不清是置信度、时长还是窗口无解，
     * 导致 AutoMix 是否真执行长期悬空。返回 (计划, 原因)，有计划时原因为空。
     */
    fun planTransitionWithReason(
        current: BeatGrid,
        next: BeatGrid,
        currentDurationMs: Long,
        fadeMs: Long,
        leadMs: Long,
        minConfidence: Float = MIN_CONFIDENCE,
    ): Pair<AutoMixPlan?, String> {
        if (current.confidence < minConfidence || next.confidence < minConfidence) {
            return null to "置信度不足(当前${"%.2f".format(current.confidence)}/" +
                "下一首${"%.2f".format(next.confidence)}<门槛${"%.2f".format(minConfidence)})"
        }
        if (fadeMs < 800L) return null to "衔接时长太短(fade=${fadeMs}ms<800)"
        if (currentDurationMs < fadeMs + 2_000L) {
            return null to "当前曲太短(dur=${currentDurationMs}ms fade=${fadeMs}ms)"
        }
        val nominalStart = currentDurationMs - fadeMs
        // 对齐点理想位置：交叉开始后约 40% 处，下一首强拍砸进来时上一首已退到背景
        val idealAlign = nominalStart + (fadeMs * 0.30).toLong() // 强拍更早砸进来，果断
        val earliestStart = nominalStart - current.barIntervalMs.toLong()
        val latestStart = currentDurationMs - leadMs - 400L
        if (latestStart <= earliestStart) {
            return null to "窗口无解(earliest=$earliestStart latest=$latestStart lead=${leadMs}ms)"
        }

        // 候选小节边界：idealAlign 前后各两个小节
        var best: AutoMixPlan? = null
        var bestCost = Double.MAX_VALUE
        var boundary = current.prevBarBoundaryMs(idealAlign - current.barIntervalMs.toLong() * 2)
        repeat(6) {
            val alignAt = boundary
            boundary += current.barIntervalMs.roundToLong()
            if (alignAt <= nominalStart || alignAt >= currentDurationMs - leadMs / 2) return@repeat
            // 下一首强拍：取第一个前面留得出约一个小节 intro 的强拍
            // （网格外推可能给出 0 附近的强拍，前面没 intro 可切）
            val nextDownbeat = firstDownbeatAtOrAfter(next, next.barIntervalMs.roundToLong())
            // 理想切入：强拍前留约一个小节的 intro，让听众先「听见」新歌的律动
            val idealNextStart = max(0L, nextDownbeat - (next.barIntervalMs / 2).roundToLong()) // 只留半小节 intro，下一首更快顶进来
            val startAt = alignAt - (nextDownbeat - idealNextStart)
            if (startAt < earliestStart || startAt > latestStart) return@repeat
            val cost = abs(alignAt - idealAlign).toDouble() +
                abs(startAt - nominalStart) * 0.5
            if (cost < bestCost) {
                bestCost = cost
                best = AutoMixPlan(
                    startAtPosMs = startAt,
                    nextStartPosMs = idealNextStart,
                    alignAtPosMs = alignAt,
                    fadeMs = currentDurationMs - startAt,
                    currentBpm = current.bpm,
                    nextBpm = next.bpm,
                )
            }
        }
        return if (best != null) best to ""
        else null to "候选小节边界全被约束过滤(nominal=$nominalStart idealAlign=$idealAlign " +
            "earliest=$earliestStart latest=$latestStart bar=${current.barIntervalMs.toLong()}ms)"
    }

    /** 网格上 >= [positionMs] 的第一个强拍（处理 downbeat 外推到负数的情况） */
    fun firstDownbeatAtOrAfter(grid: BeatGrid, positionMs: Long): Long =
        grid.nextBarBoundaryMs(positionMs)

    /**
     * EQ 交接曲线：低频先换、高频后换。
     * 两首歌的底鼓/贝斯同时响是最浑浊的，所以低频在 p∈[0.05,0.35] 就完成交接；
     * 人声/旋律所在的中高频拖到 p∈[0.35,0.80]，让上一首的尾句唱完。
     *
     * @return (当前曲低频增益, 当前曲高频增益, 下一首低频增益, 下一首高频增益)
     */
    fun eqGains(p: Float): FloatArray {
        val lowIn = smoothBand(p, 0.05f, 0.35f) // 低频更早更干脆地换手
        val highIn = smoothBand(p, 0.35f, 0.80f)
        return floatArrayOf(
            sqrt(max(0f, 1f - lowIn * lowIn)),
            sqrt(max(0f, 1f - highIn * highIn)),
            lowIn,
            highIn,
        )
    }

    private fun smoothBand(p: Float, from: Float, to: Float): Float {
        val x = ((p - from) / (to - from)).coerceIn(0f, 1f)
        val s = x * x * (3f - 2f * x)
        // 等功率：淡入方取 sin(s·π/2)
        return kotlin.math.sin(s * (Math.PI / 2).toFloat())
    }

    /**
     * Onset 包络：全频能量差分 + 低频能量差分加权。
     * 返回 100fps 的非负包络；信号整体太弱（静音/纯氛围）返回 null。
     */
    private fun onsetEnvelope(samples: FloatArray, sampleRate: Int): FloatArray? {
        val hop = max(1, (sampleRate * HOP_MS / 1000.0).toInt())
        val frames = samples.size / hop
        if (frames < 400) return null

        // 一阶低通（截止约 150Hz）提取底鼓/贝斯能量
        val alpha = 1.0 - exp(-2.0 * Math.PI * 150.0 / sampleRate)
        var lpState = 0.0
        val fullEnergy = DoubleArray(frames)
        val lowEnergy = DoubleArray(frames)
        var peak = 0.0
        for (f in 0 until frames) {
            var sumFull = 0.0
            var sumLow = 0.0
            val base = f * hop
            for (i in 0 until hop) {
                val x = samples[base + i].toDouble()
                lpState += alpha * (x - lpState)
                sumFull += x * x
                sumLow += lpState * lpState
            }
            fullEnergy[f] = sumFull / hop
            lowEnergy[f] = sumLow / hop
            if (fullEnergy[f] > peak) peak = fullEnergy[f]
        }
        if (peak < 1e-6) return null // 近乎静音，没有节拍可言

        val onset = FloatArray(frames)
        var prevFull = ln(fullEnergy[0] + peak * 1e-4)
        var prevLow = ln(lowEnergy[0] + peak * 1e-4)
        for (f in 1 until frames) {
            val curFull = ln(fullEnergy[f] + peak * 1e-4)
            val curLow = ln(lowEnergy[f] + peak * 1e-4)
            val dFull = max(0.0, curFull - prevFull)
            val dLow = max(0.0, curLow - prevLow)
            onset[f] = (dFull + 1.6 * dLow).toFloat()
            prevFull = curFull
            prevLow = curLow
        }
        // 轻微平滑（3 帧），抑制单帧毛刺
        val smoothed = FloatArray(frames)
        for (f in 0 until frames) {
            val a = if (f > 0) onset[f - 1] else onset[f]
            val b = if (f < frames - 1) onset[f + 1] else onset[f]
            smoothed[f] = (a + 2f * onset[f] + b) / 4f
        }
        return smoothed
    }

    private fun parabolicPeak(scores: DoubleArray, idx: Int): Double {
        if (idx <= 0 || idx >= scores.size - 1) return idx.toDouble()
        val a = scores[idx - 1]
        val b = scores[idx]
        val c = scores[idx + 1]
        val denom = a - 2 * b + c
        if (abs(denom) < 1e-12) return idx.toDouble()
        val delta = 0.5 * (a - c) / denom
        return idx + delta.coerceIn(-1.0, 1.0)
    }

    private fun sq(x: Double) = x * x
}
