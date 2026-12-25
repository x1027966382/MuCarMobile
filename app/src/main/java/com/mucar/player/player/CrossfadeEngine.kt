package com.mucar.player.player

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.mucar.player.audio.AudioEffectEngine
import com.mucar.player.audio.EffectPresets
import com.mucar.player.audio.AutoMixPlan
import com.mucar.player.audio.AutoMixTiming
import com.mucar.player.audio.BeatAnalysis
import com.mucar.player.audio.DownsampleAudioProcessor
import com.mucar.player.audio.EqHandoverProcessor
import com.mucar.player.audio.TrackBeatAnalyzer
import com.mucar.player.audio.GainAudioProcessor
import com.mucar.player.data.AppLog
import com.mucar.player.data.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * 歌曲之间的「衔接」。三种方式，设置里随时可换：
 *
 * | 模式 | 做法 | 听感 |
 * | --- | --- | --- |
 * | [Prefs.TRANSITION_CUT] | 什么都不做，交给 ExoPlayer 的 gapless | 上一首播完立刻接下一首，无损文件本身无缝 |
 * | [Prefs.TRANSITION_FADE] | 单播放器：自己把音量压到 0，下一首从头升上来 | 中间有一小段安静，像电台换歌 |
 * | [Prefs.TRANSITION_MIX] | 双播放器：上一首尾部与下一首头部真正叠在一起 | 混音台那种「接着走」的过渡 |
 *
 * ## 混音为什么必须两个播放器
 * 一个 ExoPlayer 同一时刻只有一条音频输出，两首歌要同时出声只能是两个实例。
 * Media3 1.5.1 没有内置 crossfade（只有 gapless），只能自己做：
 *
 * - **主播放器**（[PlayerHolder.player]）始终是唯一「正主」：MediaSession、通知栏、锁屏、
 *   车机 AVRCP、歌词、进度条全都挂在它身上，绝不替换，否则这些全会断。
 * - **次级播放器**只负责在重叠那几秒把**下一首**播出来，不抢音频焦点。
 *
 * ```
 * 主：[===== A ======| 退场 ↘          ]
 * 次：               [ 进场 ↗ |===== B =====]
 *                             ↑ 交接：主 seek 到 B 的同一位置，40ms 等幅换手
 * ```
 *
 * ## 曲线：为什么不是单纯的 cos/sin
 * 只用 cos/sin 的问题在**端点**：`sin(θ)` 在 θ=0 处斜率是 1（最大），
 * 所以交叉一开始下一首就往上冲，听感是「忽然插进来」。这里先把时间轴过一次
 * smoothstep（`p²(3−2p)`，两端导数为 0）再喂给等功率曲线，两端极缓地起落，
 * 中间 60% 才真正交替，等功率保证合成功率恒定。淡出方另加 1.6 次幂，
 * 让上一首先退到背景。
 *
 * ## 交接那一下为什么容易「顿」
 * 1. 交接时两路放的是**同一首歌同一段**（相关信号），等功率会让中点和成 1.41 倍，
 *    再叠上两边解码器的相位差，听起来就是一下「重影 / 顿」。相关信号要用等幅（线性）。
 * 2. 主播放器 seek 进下一首后要重新灌缓冲，`isPlaying == true` 不代表 AudioTrack 已经出声；
 *    这时撤次级会听到「抽一下」。所以要等「缓冲够 + 位置在走 + 40ms 稳定期」再换手。
 * 3. 3.4.6 起位置漂移容忍度放宽到 75ms（参考 ArchiveTune PR#1143），
 *    并用自适应启动延迟预测把首次 seek 对准次级未来位置，尽量避免纠偏 seek。
 *
 * ## 3.4.4：渐变改走 PCM 增益，不再用 setVolume
 * 之前用 `ExoPlayer.setVolume` 逐帧 ramp，但它最终落到 `AudioTrack.setVolume`，
 * 属于「输出后增益」：audio offload、32-bit float 输出、以及部分国产 ROM 的后台
 * 音轨策略都可能让它不生效或被 HAL 忽略。表现就是用户反馈的
 * 「两首歌同时全音量播放，完全没有混进去」。
 *
 * 现在主播放器与次级播放器各挂一个 [GainAudioProcessor]，在 AudioTrack 之前
 * 对 PCM 样本直接缩放；两路 `player.volume` 恒为 1f，不再参与渐变。
 * 同时：
 * - 显式关闭 offload（offload 会绕过整条 AudioProcessor 链）；
 * - 预加载阶段**绝不 play**（以前先 play 出声再靠 volume=0 压住，是最大的漏音口）；
 * - 每次过渡结束重建次级播放器（避开 OEM 杀旧后台 AudioTrack）；
 * - 预加载前先过一遍与 startMix 完全相同的准入门槛，任何退出路径都停掉次级，
 *   不再留「没人管的音轨」。
 * - 全链路接入 [AppLog]（tag=XFade），曲线数值、增益回读、异常、样本帧数都可导出。
 *
 * ## 音色对齐 / 进度驱动
 * 次级也挂一套同参数音效，避免淡入那几秒音色突变；曲线按主播放器**真实播放位置**
 * 推进（不是墙钟），缓冲卡一下曲线也跟着停。
 */
@UnstableApi
object CrossfadeEngine {

    private const val LOG_TAG = "XFade"

    /** 1.4.5 切歌卡顿诊断：各阶段耗时统一打这个 tag，方便真机日志定位顿点 */
    private const val TIMING_TAG = "XFadeTiming"

    /** 轮询间隔：只要发现「离结尾不到衔接时长」就启动 */
    private const val POLL_MS = 80L

    /**
     * 3.4.6：按 ArchiveTune PR#1143 的思路，把主播放器冷启动进一步挪出换歌帧。
     * 交接提前量按衔接时长自适应，最多 2.4s，短衔接也不会提前到曲线还没走完。
     * 3.4.5 固定 600ms 时，日志仍出现「主出声 +572ms / 纠偏 +565ms / 总耗时 1372ms」。
     */
    private const val HANDOFF_LEAD_MAX_MS = 2_400L
    private const val HANDOFF_LEAD_MIN_MS = 350L
    private fun handoffLeadMs(fadeMs: Long): Long =
        minOf(HANDOFF_LEAD_MAX_MS, maxOf(HANDOFF_LEAD_MIN_MS, fadeMs / 2L))

    /** 等播放器出声的上限（旧 awaitPlaying / 淡出淡入仍在用） */
    private const val WAIT_READY_MS = 1400L

    /**
     * 换手窗口。两路是同一首歌的同一段（相关信号），用等幅 a+(1-a) 才不会 +3dB；
     * 时长按 GitHub ArchiveTune PR#1143 收敛到 96ms，避免拖成可听的叠音。
     */
    private const val HANDOVER_MS = 160L // 1.4.5 拉长换手，96ms 在漂移下易听成一下顿

    /** 主出声后先稳一下，等 AudioTrack 真正跑起来 */
    private const val SETTLE_MS = 60L

    /** 判定「主真的在出声」的单次观察窗口 */
    private const val AUDIBLE_WINDOW_MS = 600L

    /** 主长时间不出声的兜底上限：超过就保持次级输出，绝不撤掉唯一声源 */
    private const val AUDIBLE_HARD_LIMIT_MS = 12_000L

    /** 交接后延迟多久再释放次级播放器，避开切歌那一帧 */
    private const val RETIRE_DELAY_MS = 2_500L

    /**
     * 位置漂移容忍度。按 ArchiveTune PR#1143 放到 75ms：
     * 3.4.5 日志里 92ms 的漂移也曾触发二次 seek，属于不必要的卡顿。
     */
    private const val DRIFT_TOLERANCE_MS = 75L

    /** 主播放器 seek 后的自适应启动延迟预测，用来把首次 target 对准次级未来位置 */
    private const val STARTUP_DEFAULT_MS = 500L
    private const val STARTUP_MAX_MS = 1_500L
    @Volatile
    private var startupDelayEstimateMs: Long = STARTUP_DEFAULT_MS

    /** 提前多少毫秒把下一首在次级播放器上准备好 */
    private const val PRELOAD_LEAD_MS = 10_000L // 1.4.5 提前预加载：建播放器/prepare 不挤在交叉前 4 秒

    /** 智能混音提前分析窗口：歌尾前 fade+预加载+20s 开始后台解码分析 */
    private const val ANALYSIS_LEAD_MS = 35_000L

    /** 曲线日志采样间隔，避免每 16ms 刷屏 */
    private const val LOG_SAMPLE_MS = 500L // 曲线日志降频，减少主线程字符串格式化

    private var appContext: Context? = null
    private var scope: CoroutineScope? = null
    private var pollJob: Job? = null
    private var job: Job? = null
    private var secondary: ExoPlayer? = null

    /** 次级播放器的 PCM 增益处理器，与 [PlayerHolder.gainProcessor] 配对 */
    private var secondaryGain: GainAudioProcessor? = null

    /** 次级播放器的 EQ 交接处理器，与 [PlayerHolder.eqProcessor] 配对（智能混音） */
    private var secondaryEq: EqHandoverProcessor? = null

    /** 次级播放器的重低音拉满处理器，与主链尾配对，交接前后低频一致 */
    private var secondaryBassMax: com.mucar.player.audio.BassMaxAudioProcessor? = null

    /** 智能混音：当前曲->下一首的对拍计划（分析完成才有；null=回退普通交叉） */
    @Volatile
    private var autoMixPlan: AutoMixPlan? = null
    @Volatile
    private var autoMixPairKey: String = ""
    private var analysisJob: Job? = null

    /** 无计划回退普通交叉的具体原因（衔接汇总与触发日志用） */
    @Volatile
    private var autoMixNoPlanReason: String = "尚未分析"
    /** 无计划原因去重：同一对歌只记一次，避免 80ms 轮询刷屏 */
    private var lastNoPlanLogKey: String = ""

    /** 本次衔接计时汇总，startMix 时重置、handoff 各阶段回填 */
    @Volatile
    private var timing: AutoMixTiming = AutoMixTiming()
    private var mixStartedAt: Long = 0L

    /** 次级播放器上的音效，参数跟主播放器同步，避免淡入那几秒音色突变 */
    private var secondaryEffects: AudioEffectEngine? = null
    private var effectsSessionId: Int = 0
    private var effectsSignature: String = ""

    /** 已经预加载好的下一首（mediaId），交叉时可直接 play */
    private var preloadedId: String? = null

    /** 预加载时次级停在的位置；热启动时已在此处就不再 seek（seek 会 flush 解码器=顿） */
    private var preloadedPosMs: Long = 0L

    /**
     * 次级从 play 到真正出声的启动延迟补偿：交叉提前这么多触发，
     * 让下一首的强拍落在计划时刻，而不是晚 100~300ms（旧版对拍听感弱的一因）。
     */
    private const val START_ADVANCE_MS = 250L
    private var preloadJob: Job? = null

    /** 自检用：最近一次衔接的结论 */
    @Volatile
    var lastReport: String = "还没有衔接记录"

    /** 自检 / 歌词模块判断用：当前是否正在做过渡 */
    @Volatile
    var isFading: Boolean = false
        private set

    /** 交接完成后一小段时间内不碰元数据 */
    @Volatile
    private var quietMetaUntil: Long = 0L

    /** 诊断：最近一次曲线采样 */
    @Volatile
    private var lastGainSample: String = "无"
    private var lastGainSampleAt: Long = 0L

    /** 诊断：准入拒绝原因去重，避免每 80ms 重复写日志 */
    @Volatile
    private var lastReject: String = ""

    /** 诊断：一次衔接前后次级增益链路实际处理的样本数 */
    @Volatile
    private var framesAtStart: Long = 0L
    @Volatile
    private var framesAtEnd: Long = 0L

    /** 延迟释放次级播放器的任务；generation 防止把已复用的实例释放掉 */
    private var retireJob: Job? = null
    private var generation: Int = 0

    /** 极端兜底：主长时间未出声时保留次级作为唯一声源，不释放、不恢复主增益 */
    @Volatile
    private var keepSecondary: Boolean = false

    /** 主卡住、次级正在单独出声期间，暂停轮询，避免新衔接把唯一声源 stop 掉 */
    @Volatile
    private var emergencyHold: Boolean = false

    /** 歌词那边是否需要先憋一会儿再写元数据 */
    fun isMetadataQuietPeriod(): Boolean =
        android.os.SystemClock.elapsedRealtime() < quietMetaUntil

    /** UI 层用：正在衔接或刚交接完，封面/歌词/落盘等重活应延后，别和音频换手抢主线程 */
    fun isTransitioning(): Boolean = isFading || isMetadataQuietPeriod()

    fun attach(context: Context) {
        if (scope != null) return
        val ctx = context.applicationContext
        appContext = ctx
        val s = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
        scope = s
        pollJob = s.launch {
            while (isActive) {
                try {
                    tick()
                } catch (t: Throwable) {
                    AppLog.e(LOG_TAG, "轮询 tick 异常", t)
                }
                delay(pollDelayMs())
            }
        }
        AppLog.i(
            LOG_TAG,
            "引擎启动：mode=${Prefs.transitionModeName(Prefs.transitionMode)} " +
                "fade=${Prefs.crossfadeSeconds}s output=int16(float=off,forced) " +
                "albumGapless=${Prefs.albumGapless}",
        )
        AppLog.i(
            LOG_TAG,
            "输出链路：${PlayerHolder.OUTPUT_CHAIN}，降采样上限=${PlayerHolder.MAX_SAMPLE_RATE}Hz，" +
                "offload 显式关闭；float 输出会跳过用户处理器链，已强制关闭",
        )
    }

    fun detach() {
        stopJob()
        abortPreloadIfAny()
        emergencyHold = false
        retireJob?.cancel()
        retireJob = null
        pollJob = null
        scope?.cancel()
        scope = null
        retireSecondary()
        appContext = null
        try {
            PlayerHolder.gainProcessor.snapTo(1f)
            PlayerHolder.playerOrNull?.volume = 1f
        } catch (t: Throwable) {
            AppLog.e(LOG_TAG, "卸载时恢复主增益异常", t)
        }
        lastReject = ""
        AppLog.i(LOG_TAG, "引擎已卸载")
    }

    /** 用户手动操作（切歌 / 暂停 / 拖进度 / 换模式 / 换队列）前先撤掉正在进行的过渡 */
    fun cancel() {
        // 用户手动切歌/暂停：立刻解除元数据静默期，界面不再「愣一下」才刷新
        quietMetaUntil = 0L
        analysisJob?.cancel()
        analysisJob = null
        autoMixPlan = null
        autoMixPairKey = ""
        keepSecondary = false
        emergencyHold = false
        preloadJob?.cancel()
        preloadJob = null
        preloadedId = null
        if (!isFading && job == null) {
            try {
                PlayerHolder.gainProcessor.snapTo(1f)
                PlayerHolder.playerOrNull?.volume = 1f
            } catch (t: Throwable) {
                AppLog.e(LOG_TAG, "cancel 恢复主增益异常", t)
            }
            return
        }
        stopJob()
        // 必须同步收手：异步复位会晚一拍落地，用户这边已经切歌了，
        // 那边还把增益改回去 / 把次级播放器拉起来，表现就是「切歌变成暂停」。
        resetQuietly()
        AppLog.d(LOG_TAG, "用户操作，撤销本次衔接")
    }

    private fun stopJob() {
        job?.cancel()
        job = null
        isFading = false
    }

    /** 复位两路增益并停掉次级（不销毁，供 cancel / 异常退出复用） */
    private fun resetQuietly() {
        secondary?.let { sec ->
            try {
                sec.playWhenReady = false
                sec.pause()
                sec.clearMediaItems()
            } catch (t: Throwable) {
                AppLog.e(LOG_TAG, "复位次级异常", t)
            }
        }
        try {
            secondaryGain?.snapTo(0f)
        } catch (t: Throwable) {
            AppLog.e(LOG_TAG, "复位次级增益异常", t)
        }
        preloadedId = null
        try {
            PlayerHolder.gainProcessor.snapTo(1f)
            PlayerHolder.eqProcessor.snapToBypass()
            secondaryEq?.snapToBypass()
            PlayerHolder.playerOrNull?.volume = 1f
        } catch (t: Throwable) {
            AppLog.e(LOG_TAG, "复位主增益异常", t)
        }
    }

    /**
     * 「Fresh Player」：每次过渡结束就销毁次级播放器，下次重建。
     * PixelPlay PR#419 实证国产 ROM 会静默停掉后台第二条 AudioTrack
     * （[oplusAudioFade]stop），复用旧实例会让渐变整段失效或留下无人管理的音轨。
     */
    private fun retireSecondary() {
        secondary?.let { sec ->
            try {
                sec.playWhenReady = false
                sec.pause()
                sec.release()
            } catch (t: Throwable) {
                AppLog.e(LOG_TAG, "释放次级播放器异常", t)
            }
        }
        secondary = null
        try {
            secondaryEffects?.release()
        } catch (t: Throwable) {
            AppLog.e(LOG_TAG, "释放次级音效异常", t)
        }
        secondaryEffects = null
        effectsSessionId = 0
        effectsSignature = ""
        secondaryGain = null
        secondaryEq = null
        preloadedId = null
        preloadJob?.cancel()
        preloadJob = null
        generation++
    }

    /**
     * 3.4.5：把次级播放器的释放挪出交接帧。
     * 3.4.4 在 finishAttempt() 的 finally 里同步 sec.release()，与撤次级 / 恢复增益 /
     * 刷元数据全挤在同一帧；下一首歌尾前 4s 又同步重建，两处主线程阻塞。
     * 这里延迟 2.5s，且只有「期间没有新衔接、没有被复用做预加载」才真正释放。
     */
    private fun scheduleRetire() {
        retireJob?.cancel()
        val gen = generation
        val s = scope ?: return
        retireJob = s.launch {
            delay(RETIRE_DELAY_MS)
            if (gen != generation) return@launch
            if (job?.isActive == true || isFading ||
                preloadJob?.isActive == true || preloadedId != null
            ) {
                AppLog.d(LOG_TAG, "延迟释放跳过：次级已被复用或正在预加载")
                return@launch
            }
            retireSecondary()
            AppLog.i(LOG_TAG, "次级播放器已延迟释放(避开切歌帧)")
        }
    }

    /** 准入门槛不满足时，撤销任何已预热 / 已出声的次级，杜绝孤儿音轨 */
    private fun abortPreloadIfAny() {
        val active = preloadJob?.isActive == true
        val hasPre = preloadedId != null
        val playing = runCatching { secondary?.playWhenReady == true }.getOrDefault(false)
        if (!active && !hasPre && !playing) return
        preloadJob?.cancel()
        preloadJob = null
        preloadedId = null
        secondary?.let { sec ->
            try {
                sec.playWhenReady = false
                sec.pause()
                secondaryGain?.snapTo(0f)
            } catch (t: Throwable) {
                AppLog.e(LOG_TAG, "撤销预加载异常", t)
            }
        }
        AppLog.d(LOG_TAG, "准入不满足，撤销预加载/次级音轨(预热中=$active 已就绪=$hasPre 出声中=$playing)")
    }

    // ---------------- 轮询 ----------------

    /**
     * 自适应轮询间隔（1.4.30 省电）：衔接只发生在曲尾，离曲尾远/暂停时
     * 没必要 80ms 空转主线程。曲尾 45s 内（分析窗+预载+淡化）保持 80ms
     * 精度，自动切歌不卡顿的验收不受影响；暂停 500ms（恢复后最多晚半秒
     * 察觉，曲尾衔接仍来得及）；播放中离曲尾远 400ms。
     */
    private fun pollDelayMs(): Long {
        if (job?.isActive == true || isFading) return POLL_MS
        val main = PlayerHolder.playerOrNull ?: return 1_000L
        if (!main.isPlaying) return 500L
        val dur = main.duration
        if (dur <= 0L) return 400L
        val remaining = dur - main.currentPosition
        return if (remaining <= 45_000L) POLL_MS else 400L
    }

    private fun tick() {
        if (emergencyHold) return
        val main = PlayerHolder.playerOrNull ?: return
        if (job?.isActive == true) return

        val mode = Prefs.transitionMode
        val fadeMs = Prefs.crossfadeSeconds * 1000L
        val reject = precheckReject(main, mode, fadeMs)
        if (reject != null) {
            noteReject(reject)
            abortPreloadIfAny()
            return
        }
        noteReject(null)

        val duration = main.duration
        val remaining = duration - main.currentPosition
        val leadMs = handoffLeadMs(fadeMs)

        // 智能混音：提前 20 秒在后台分析两首歌的节拍并规划对拍点。
        // 分析没赶上/不稳时 autoMixPlan 为 null，下面完全走普通交叉路径。
        var plan: AutoMixPlan? = null
        // 在线流不做节拍分析（直链无法本地解码分析且会过期）：智能混音回退普通交叉。
        val streamPair = isStreamItem(main.currentMediaItem) ||
            (main.nextMediaItemIndex >= 0 &&
                isStreamItem(runCatching { main.getMediaItemAt(main.nextMediaItemIndex) }.getOrNull()))
        if (mode == Prefs.TRANSITION_MIX && (!Prefs.autoMix || streamPair)) {
            // 无计划原因也要留痕：以前智能混音关/在线流时日志一片空白，
            // 分不清是没开、流媒体还是分析失败。同一对歌只记一次。
            val ni0 = main.nextMediaItemIndex
            val next0 = if (ni0 >= 0) runCatching { main.getMediaItemAt(ni0) }.getOrNull() else null
            if (next0 != null) {
                val k = pairKey(main, next0)
                if (k != lastNoPlanLogKey) {
                    lastNoPlanLogKey = k
                    autoMixNoPlanReason = if (!Prefs.autoMix) "智能混音开关关" else "在线流不分析"
                    AppLog.i(LOG_TAG, "智能混音无计划($autoMixNoPlanReason)，回退普通交叉")
                }
            }
        }
        if (mode == Prefs.TRANSITION_MIX && Prefs.autoMix && !streamPair) {
            val ni = main.nextMediaItemIndex
            val nextItem = if (ni >= 0) runCatching { main.getMediaItemAt(ni) }.getOrNull() else null
            if (nextItem != null) {
                if (remaining in (fadeMs + PRELOAD_LEAD_MS + 1)..(fadeMs + PRELOAD_LEAD_MS + ANALYSIS_LEAD_MS)) {
                    ensureAutoMixPlan(main, nextItem, duration, fadeMs, leadMs)
                }
                // 1.4.5 修复关键 bug：旧版 plan 只在「分析窗口」内赋值，
                // 一旦进入预加载/交叉区 plan 就变回 null，智能混音计划从未真正执行过，
                // 每次都是普通交叉——这就是「效果不明显」的主因。现在任何时刻都取已算好的计划。
                plan = autoMixPlan?.takeIf { autoMixPairKey == pairKey(main, nextItem) }
            }
        }
        // 实际启动阈值：有计划时按小节边界对齐的 startAtPos，否则名义 fadeMs
        val startRemaining = plan?.let { duration - it.startAtPosMs } ?: fadeMs

        if (remaining > startRemaining + START_ADVANCE_MS) {
            // 还没到交叉点。混音模式顺便把下一首在次级上「静音热起来」，
            // 这样交叉开始那一刻它已经能出声，不会出现「主在淡出、次级还在解」的空窗。
            if (mode == Prefs.TRANSITION_MIX && remaining <= startRemaining + START_ADVANCE_MS + PRELOAD_LEAD_MS) {
                val ni = main.nextMediaItemIndex
                if (ni >= 0) {
                    val item = runCatching { main.getMediaItemAt(ni) }.getOrNull()
                    if (item != null) ensurePreloaded(main, item)
                }
            }
            return
        }

        if (mode == Prefs.TRANSITION_FADE) {
            abortPreloadIfAny()
            if (remaining < 200L) return
            startFadeOut(main)
            return
        }

        // ---- 混音 ----
        // 3.4.6：提前量按衔接时长自适应，短衔接不提前到曲线尚未开始。
        if (remaining <= leadMs) return
        val nextIndex = main.nextMediaItemIndex
        if (nextIndex < 0) return
        val nextItem = runCatching { main.getMediaItemAt(nextIndex) }.getOrNull() ?: return
        startMix(main, nextIndex, nextItem, leadMs, plan)
    }

    private fun isPendingOnline(item: MediaItem?): Boolean {
        val uri = item?.localConfiguration?.uri ?: return false
        if (uri.scheme != "mumusic-online") return false
        return !com.mucar.player.data.online.OnlineUrlCache.isResolved(uri.toString())
    }

    private fun isStreamItem(item: MediaItem?): Boolean {
        val scheme = item?.localConfiguration?.uri?.scheme?.lowercase()
        return scheme == "http" || scheme == "https" || scheme == "mumusic-online"
    }

    private fun pairKey(main: ExoPlayer, nextItem: MediaItem): String =
        (main.currentMediaItem?.mediaId ?: "?") + "->" + nextItem.mediaId +
            "@" + Prefs.crossfadeSeconds + "/" + Prefs.autoMixStrength

    /**
     * 后台分析当前曲尾部 + 下一曲头部的节拍，规划对拍过渡。
     * 同一对歌只分析一次；结果缓存到磁盘（TrackBeatAnalyzer），
     * 之后同一首歌直接命中缓存。任何失败都只是没有计划，回退普通交叉。
     */
    private fun ensureAutoMixPlan(
        main: ExoPlayer,
        nextItem: MediaItem,
        durationMs: Long,
        fadeMs: Long,
        leadMs: Long,
    ) {
        val key = pairKey(main, nextItem)
        if (key == autoMixPairKey) return
        if (analysisJob?.isActive == true) return
        val ctx = appContext ?: return
        val curUri = main.currentMediaItem?.localConfiguration?.uri
        val nextUri = nextItem.localConfiguration?.uri
        val nextDur = runCatching {
            val window = Timeline.Window()
            main.currentTimeline.getWindow(main.nextMediaItemIndex, window)
            window.durationMs
        }.getOrDefault(C.TIME_UNSET)
        autoMixPairKey = key
        autoMixPlan = null
        autoMixNoPlanReason = "分析中"
        val s = scope ?: return
        analysisJob = s.launch(Dispatchers.IO) {
            val analysisStart = android.os.SystemClock.elapsedRealtime()
            val curGrid = TrackBeatAnalyzer.analyzeTail(ctx, curUri, durationMs)
            val nextGrid = if (nextDur > 0) {
                TrackBeatAnalyzer.analyzeHead(ctx, nextUri, nextDur)
            } else null
            val (plan, reason) = when {
                curGrid == null && nextGrid == null ->
                    null to "两首均无稳定节拍网格(解码失败/非本地/节拍不稳，详见 AutoMix 日志)"
                curGrid == null ->
                    null to "当前曲无稳定节拍网格(详见 AutoMix 日志)"
                nextGrid == null ->
                    null to if (nextDur <= 0) "下一首时长未知(nextDur=$nextDur)"
                    else "下一首无稳定节拍网格(详见 AutoMix 日志)"
                else -> BeatAnalysis.planTransitionWithReason(
                    curGrid, nextGrid, durationMs, fadeMs, leadMs,
                    minConfidence = com.mucar.player.audio.AutoMixStrength
                        .params(Prefs.autoMixStrength).minConfidence,
                )
            }
            if (autoMixPairKey == key) {
                autoMixPlan = plan
                autoMixNoPlanReason = reason
                val cost = android.os.SystemClock.elapsedRealtime() - analysisStart
                if (plan != null) {
                    AppLog.i(
                        LOG_TAG,
                        "智能混音计划：${"%.1f".format(plan.currentBpm)}->${"%.1f".format(plan.nextBpm)}BPM " +
                            "startAt=${plan.startAtPosMs} nextStart=${plan.nextStartPosMs} " +
                            "alignAt=${plan.alignAtPosMs} fade=${plan.fadeMs}ms 分析耗时=${cost}ms",
                    )
                } else {
                    AppLog.i(
                        LOG_TAG,
                        "智能混音无计划($reason)，回退普通交叉 分析耗时=${cost}ms " +
                            "当前网格=${curGrid?.let { "bpm=${"%.1f".format(it.bpm)} conf=${"%.2f".format(it.confidence)}" } ?: "无"} " +
                            "下一首网格=${nextGrid?.let { "bpm=${"%.1f".format(it.bpm)} conf=${"%.2f".format(it.confidence)}" } ?: "无"}",
                    )
                }
            }
        }
    }

    /**
     * 把「能不能衔接」的全部门槛集中到一处。
     * 预加载用的就是这份判定 —— 以前预加载只看同专辑，startMix 又有一串 return，
     * 两者不一致时会点着次级却接不上交叉，留下一条全音量出声的孤儿音轨。
     */
    private fun precheckReject(main: ExoPlayer, mode: Int, fadeMs: Long): String? {
        if (mode == Prefs.TRANSITION_CUT) return "模式=直接切换"
        if (fadeMs <= 0L) return "衔接时长=0"
        if (!main.isPlaying) return "未播放"
        if (!main.playWhenReady) return "playWhenReady=false"
        if (main.playbackState != Player.STATE_READY) return "状态非 READY"
        if (main.repeatMode == Player.REPEAT_MODE_ONE) return "单曲循环"
        if (PlayerHolder.sleepWaitTrackEndPending) return "睡眠定时等当前曲放完"
        if (!main.hasNextMediaItem()) return "无下一首"
        if (main.mediaItemCount < 2) return "队列仅一首"
        val duration = main.duration
        if (duration <= 0L) return "时长未知"
        // 太短的歌（铃音、提示音）直接硬切，别为它开两个解码器
        if (duration < fadeMs + 1500L) return "当前曲目过短"

        // 在线占位曲目（直链还没解析）绝不进衔接：等 VM 解析替换后再说，避免次级播放器报错/卡顿。
        if (isPendingOnline(main.currentMediaItem)) return "当前在线曲目未解析"
        val pendingNext = main.nextMediaItemIndex
        if (pendingNext >= 0 &&
            isPendingOnline(runCatching { main.getMediaItemAt(pendingNext) }.getOrNull())
        ) return "下一首在线曲目未解析"
        if (mode != Prefs.TRANSITION_MIX) return null

        // 以下与 startMix 完全一致，必须在预加载之前就过一遍
        val ni = main.nextMediaItemIndex
        if (ni < 0) return "nextIndex 无效"
        val next = runCatching { main.getMediaItemAt(ni) }.getOrNull() ?: return "下一首读取失败"
        // 下一首本身比衔接时长还短：交接会 seek 到超出它时长的位置，直接变成「跳过整首」
        val nextDur = runCatching {
            val window = Timeline.Window()
            main.currentTimeline.getWindow(ni, window)
            window.durationMs
        }.getOrDefault(C.TIME_UNSET)
        if (nextDur != C.TIME_UNSET && nextDur > 0L && nextDur < fadeMs + 500L) return "下一首过短"
        // 同一张专辑：曲目本来就是接好的，交叉反而毁掉编排
        if (Prefs.albumGapless && isSameAlbum(main.currentMediaItem, next)) return "同专辑不交叉"
        return null
    }

    /** 拒绝原因只在变化时记一条，避免 80ms 轮询把日志刷爆 */
    private fun noteReject(reason: String?) {
        val r = reason ?: ""
        if (r == lastReject) return
        if (r.isNotEmpty()) {
            AppLog.d(LOG_TAG, "衔接待机：$r")
        } else if (lastReject.isNotEmpty()) {
            AppLog.d(LOG_TAG, "衔接准入通过")
        }
        lastReject = r
    }

    /** 同一张专辑（同专辑名 + 同专辑艺人）；缺信息时按「不是」处理，宁可交叉 */
    private fun isSameAlbum(cur: MediaItem?, next: MediaItem): Boolean {
        val a = cur?.mediaMetadata ?: return false
        val b = next.mediaMetadata
        // 歌词会临时把 albumTitle 改写成歌词行，必须取备份里的真实专辑名，
        // 否则每一首都判成「不同专辑」，这个开关等于没开
        val aAlbum = SystemLyrics.realAlbum(a)
        val bAlbum = SystemLyrics.realAlbum(b)
        if (aAlbum.isEmpty() || bAlbum.isEmpty()) return false
        if (!aAlbum.equals(bAlbum, ignoreCase = true)) return false
        // albumArtist 不会被歌词改写（只改 artist），可以放心比
        val aArtist = a.albumArtist?.toString().orEmpty()
        val bArtist = b.albumArtist?.toString().orEmpty()
        return aArtist.isEmpty() || bArtist.isEmpty() || aArtist.equals(bArtist, ignoreCase = true)
    }

    // ---------------- 曲线 ----------------

    /** 时间轴的 S 形弯曲：两端导数为 0，中间最快 */
    private fun shape(p: Float): Float = p * p * (3f - 2f * p)

    /**
     * 一组增益（淡出方、淡入方）：等功率 + S 形时间轴，指数由智能混音强度档决定
     * （轻柔 1.2/1.0、标准 1.8/0.85、强劲 2.6/0.6，见 AutoMixStrength）。
     * 无对拍计划时把指数向普通交叉（1.6/1.0）收一半：没对上拍还用强曲线，
     * 只会让两首歌叠得更突兀。
     */
    private fun gains(p: Float, hasPlan: Boolean): Pair<Float, Float> {
        val params = com.mucar.player.audio.AutoMixStrength.params(Prefs.autoMixStrength)
        val outPow = if (hasPlan) params.outExponent else (params.outExponent + 1.6f) / 2f
        val inPow = if (hasPlan) params.inExponent else (params.inExponent + 1.0f) / 2f
        val angle = shape(p.coerceIn(0f, 1f)) * (Math.PI / 2).toFloat()
        val out = cos(angle).coerceAtLeast(0f).pow(outPow)
        val into = sin(angle).coerceIn(0f, 1f).pow(inPow)
        return out to into
    }

    private fun f3(v: Float): String = java.lang.String.format(java.util.Locale.US, "%.3f", v)

    /**
     * 把曲线写进两路 PCM 增益处理器，并回读校验。
     * 全部异常都显式落日志 —— 以前包在 runCatching {} 里静默吞掉，
     * 音量没写进去也看不出来，用户只会听到「两首歌一起响」。
     */
    private fun applyGains(out: Float, into: Float, stage: String, p: Float) {
        val mg = PlayerHolder.gainProcessor
        val sg = secondaryGain
        try {
            mg.gain = out
            sg?.gain = into
            val rm = mg.gain
            val rs = sg?.gain
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastGainSampleAt >= LOG_SAMPLE_MS || p >= 0.999f) {
                lastGainSampleAt = now
                val line = "p=${f3(p)} out=${f3(out)} into=${f3(into)} " +
                    "回读 main=${f3(rm)} sec=${f3(rs ?: -1f)} " +
                    "frames=${sg?.statFrames?.get() ?: 0} fmt=${sg?.lastConfig ?: "无"}"
                lastGainSample = "$stage $line"
                AppLog.d(LOG_TAG, "曲线/$stage $line")
            }
        } catch (t: Throwable) {
            AppLog.e(LOG_TAG, "增益写入异常 stage=$stage out=$out into=$into", t)
            try {
                mg.snapTo(1f)
            } catch (_: Throwable) {
            }
        }
    }

    // ---------------- 模式一：淡出淡入（单播放器） ----------------

    private fun startFadeOut(main: ExoPlayer) {
        val s = scope ?: return
        job = s.launch {
            val mg = PlayerHolder.gainProcessor
            isFading = true
            val startIndex = main.currentMediaItemIndex
            val startPos = main.currentPosition
            val total = (main.duration - startPos).coerceAtLeast(300L)
            AppLog.i(LOG_TAG, "淡出淡入开始：startPos=$startPos total=$total")

            while (isActive) {
                if (main.currentMediaItemIndex != startIndex || !main.playWhenReady) {
                    resetQuietly()
                    isFading = false
                    return@launch
                }
                val p = ((main.currentPosition - startPos).toFloat() / total).coerceIn(0f, 1f)
                applyFadeGain(mg, 1f - shape(p), "fade-out", p)
                if (p >= 1f || main.duration - main.currentPosition <= 40L) break
                delay(20)
            }
            mg.snapTo(0f)

            // 等它自己走到下一首（ExoPlayer 的 gapless 会接上）
            val deadline = android.os.SystemClock.elapsedRealtime() + 1500L
            while (isActive && android.os.SystemClock.elapsedRealtime() < deadline) {
                val moved = main.currentMediaItemIndex != startIndex ||
                    main.currentPosition < 300L
                if (moved) break
                delay(10)
            }
            if (!isActive) return@launch

            // 下一首从头升上来。淡入比淡出短一些，听感上「接得住」
            val inMs = (Prefs.crossfadeSeconds * 400L).coerceIn(240L, 2400L)
            val enterPos = main.currentPosition
            while (isActive) {
                val p = ((main.currentPosition - enterPos).toFloat() / inMs).coerceIn(0f, 1f)
                applyFadeGain(mg, shape(p), "fade-in", p)
                if (p >= 1f) break
                delay(16)
            }
            mg.snapTo(1f)
            isFading = false
            // 3.4.5：只避开换歌那一瞬间的元数据风暴，不再压住 1.2 秒
            quietMetaUntil = android.os.SystemClock.elapsedRealtime() + 250L
            lastReport = "已淡出淡入 -> ${runCatching { main.mediaMetadata.title }.getOrNull()}"
            AppLog.i(LOG_TAG, "淡出淡入完成：$lastReport")
        }
    }

    private fun applyFadeGain(mg: GainAudioProcessor, value: Float, stage: String, p: Float) {
        try {
            mg.gain = value
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastGainSampleAt >= LOG_SAMPLE_MS || p >= 0.999f) {
                lastGainSampleAt = now
                lastGainSample = "$stage p=${f3(p)} gain=${f3(mg.gain)}"
                AppLog.d(LOG_TAG, "曲线/$stage ${lastGainSample}")
            }
        } catch (t: Throwable) {
            AppLog.e(LOG_TAG, "单播放器增益写入异常 stage=$stage", t)
            try {
                mg.snapTo(1f)
            } catch (_: Throwable) {
            }
        }
    }

    // ---------------- 模式二：混音（双播放器交叉淡化） ----------------

    private fun startMix(main: ExoPlayer, nextIndex: Int, nextItem: MediaItem, leadMs: Long, plan: AutoMixPlan?) {
        val s = scope ?: return
        job = s.launch {
            var sg: GainAudioProcessor? = null
            try {
                val sec = obtainSecondary() ?: return@launch
                sg = secondaryGain ?: return@launch
                framesAtStart = sg.statFrames.get()
                mixStartedAt = android.os.SystemClock.elapsedRealtime()
                timing = AutoMixTiming(
                    hasPlan = plan != null,
                    noPlanReason = if (plan != null) "" else autoMixNoPlanReason
                        .takeIf { it.isNotBlank() && it != "尚未分析" }
                        ?: "分析未赶上(进入衔接时无计划)",
                )
                val title = nextItem.mediaMetadata.title?.toString().orEmpty()
                AppLog.i(
                    LOG_TAG,
                    "混音触发${if (plan != null) "(智能混音 ${"%.0f".format(plan.currentBpm)}->${"%.0f".format(plan.nextBpm)}BPM nextStart=${plan.nextStartPosMs})" else ""}：" +
                        "$title idx=$nextIndex pos=${main.currentPosition} " +
                        "dur=${main.duration} lead=${leadMs}ms " +
                        "warm=${preloadedId == nextItem.mediaId} " +
                        "主fmt=${PlayerHolder.gainProcessor.lastConfig}",
                )

                // 预加载过就直接开；没预加载过（刚开 App、刚换队列）才现准备。
                // 两路都在 play 之前把增益 snap 到 0，AudioTrack 初始化时第一帧就是静音。
                val warm = preloadedId != null && preloadedId == nextItem.mediaId
                val secStartAt = android.os.SystemClock.elapsedRealtime()
                if (!warm) {
                    val ok = try {
                        sec.stop()
                        sec.clearMediaItems()
                        sg.snapTo(0f)
                        sec.setMediaItem(nextItem, plan?.nextStartPosMs ?: 0L)
                        sec.playbackParameters = main.playbackParameters
                        sec.prepare()
                        sec.playWhenReady = true
                        true
                    } catch (t: Throwable) {
                        AppLog.e(LOG_TAG, "次级播放器冷准备异常", t)
                        false
                    }
                    if (!ok) {
                        lastReport = "次级播放器准备失败($title)"
                        AppLog.w(LOG_TAG, lastReport)
                        return@launch
                    }
                    if (!awaitSecondaryAudible(sec, sg, secStartAt, 1_500L)) {
                        lastReport = "次级播放器未出声，本次改为直切：fmt=${sg.lastConfig} frames=${sg.statFrames.get()}"
                        AppLog.w(LOG_TAG, lastReport)
                        resetQuietly()
                        return@launch
                    }
                } else {
                    preloadedId = null
                    val ok = try {
                        // 1.4.5：预加载已停在切入点就绝不 seek——旧版每次热启动都 seek 一次，
                        // 解码器 flush 正是交叉开始那一下「顿」的来源之一。
                        val wantPos = plan?.nextStartPosMs ?: 0L
                        if (kotlin.math.abs(preloadedPosMs - wantPos) > 50L) {
                            AppLog.i(TIMING_TAG, "热启动需纠偏 seek：preloaded=$preloadedPosMs want=$wantPos")
                            sec.seekTo(wantPos)
                        }
                        sec.playbackParameters = main.playbackParameters
                        sg.snapTo(0f)
                        sec.playWhenReady = true
                        true
                    } catch (t: Throwable) {
                        AppLog.e(LOG_TAG, "次级播放器热启动异常", t)
                        false
                    }
                    if (!ok || !awaitSecondaryAudible(sec, sg, secStartAt, 1_000L)) {
                        lastReport = "次级播放器未出声，本次改为直切：fmt=${sg.lastConfig} frames=${sg.statFrames.get()}"
                        AppLog.w(LOG_TAG, lastReport)
                        resetQuietly()
                        return@launch
                    }
                }
                AppLog.i(
                    LOG_TAG,
                    "次级已出声：sid=${sec.audioSessionId} 增益fmt=${sg.lastConfig} " +
                        "配置次数=${sg.statConfigured.get()} frames=${sg.statFrames.get()}",
                )
                timing = timing.copy(
                    warm = warm,
                    secondaryAudibleMs = android.os.SystemClock.elapsedRealtime() - secStartAt,
                )
                AppLog.i(
                    TIMING_TAG,
                    "次级出声耗时=${timing.secondaryAudibleMs}ms warm=$warm plan=${plan != null}",
                )

                isFading = true
                // 曲线由播放位置驱动：从「此刻」到「歌曲结束」正好走完 0→1
                val startIndex = main.currentMediaItemIndex
                var fadeStartPos = main.currentPosition
                var total = (main.duration - fadeStartPos).coerceAtLeast(400L)
                var lastPos = fadeStartPos
                var lastAdvanceAt = android.os.SystemClock.elapsedRealtime()
                var stallRecoveries = 0
                val mixStallMs = 1_000L
                AppLog.i(LOG_TAG, "曲线开始：startIndex=$startIndex fadeStartPos=$fadeStartPos total=$total")

                while (isActive) {
                    // 用户在这个时候切歌 / 暂停，就把衔接整体撤掉
                    if (main.currentMediaItemIndex != startIndex || !main.playWhenReady) {
                        resetQuietly()
                        isFading = false
                        AppLog.d(LOG_TAG, "曲线被用户操作打断")
                        return@launch
                    }
                    val pos = main.currentPosition
                    // 从车机 / 耳机上往回拖进度：曲线得跟着退回去
                    if (pos + 400L < lastPos) {
                        resetQuietly()
                        isFading = false
                        lastReport = "检测到进度回退，本次衔接取消"
                        AppLog.w(LOG_TAG, lastReport)
                        return@launch
                    }

                    val now = android.os.SystemClock.elapsedRealtime()
                    if (pos > lastPos + 8L) {
                        lastPos = pos
                        lastAdvanceAt = now
                    }

                    // 3.4.12：mix 曲线靠主播放器位置推进。若主在淡入阶段发生重缓冲、
                    // 位置停住，p 会永远等于 0 → 次级永远静音、主一直原音量，
                    // 表现为「混音卡死、原曲拖着不放」（3.4.11 日志 22:07 段连续 3 秒 p=0）。
                    // 参考 ArchiveTune PR#1143：主卡住时立刻把次级提到全音量兜底，
                    // 等主重新出声后再以新位置为起点重启曲线；反复卡住则提前进入交接，
                    // 由 handoff 里的 holdSecondary 继续兜底，绝不留下静音空档。
                    if (pos <= lastPos + 8L && now - lastAdvanceAt > mixStallMs) {
                        stallRecoveries++
                        applyGains(0f, 1f, "mix-stall", 0f)
                        if (stallRecoveries >= 3) {
                            AppLog.w(
                                LOG_TAG,
                                "混音阶段主播放器反复停滞 $stallRecoveries 次，次级接管，提前进入交接",
                            )
                            break
                        }
                        AppLog.w(
                            LOG_TAG,
                            "混音阶段主播放器停滞 ${now - lastAdvanceAt}ms，次级接管，等待主恢复 #$stallRecoveries",
                        )
                        val resumed = awaitMainAudible(main, now, 900L, lastPos)
                        if (!isActive) return@launch
                        if (!resumed) {
                            AppLog.w(LOG_TAG, "混音阶段主未恢复出声，次级保持，提前进入交接")
                            break
                        }
                        fadeStartPos = main.currentPosition
                        total = (main.duration - fadeStartPos).coerceAtLeast(400L)
                        lastPos = fadeStartPos
                        lastAdvanceAt = android.os.SystemClock.elapsedRealtime()
                        applyGains(1f, 0f, "mix-restart", 0f)
                        AppLog.i(LOG_TAG, "混音曲线重启：fadeStartPos=$fadeStartPos total=$total")
                        continue
                    }

                    val p = ((pos - fadeStartPos).toFloat() / total).coerceIn(0f, 1f)
                    val (out, into) = gains(p, hasPlan = plan != null)
                    applyGains(out, into, "mix", p)
                    if (plan != null) {
                        // EQ 交接：低频先换、高频后换（见 BeatAnalysis.eqGains）
                        val eq = BeatAnalysis.eqGains(p)
                        PlayerHolder.eqProcessor.lowGain = eq[0]
                        PlayerHolder.eqProcessor.highGain = eq[1]
                        secondaryEq?.lowGain = eq[2]
                        secondaryEq?.highGain = eq[3]
                    }
                    val rem = main.duration - pos
                    if (rem <= leadMs || p >= 0.999f ||
                        main.playbackState == Player.STATE_ENDED
                    ) break
                    delay(16)
                }

                timing = timing.copy(
                    curveMs = android.os.SystemClock.elapsedRealtime() - secStartAt -
                        timing.secondaryAudibleMs.coerceAtLeast(0L),
                    stallRecoveries = stallRecoveries,
                )
                handoff(main, sec, nextIndex)
            } finally {
                finishAttempt(sg)
            }
        }
    }

    /**
     * 交接。3.4.6 按 GitHub ArchiveTune PR#1143 收紧判定：
     * 自适应提前交接 → 首次 seek 带上启动延迟预测 → 等主在 seek 之后位置真正前进 →
     * 75ms 内的漂移直接接受 → 96ms 等幅换手；换手中重缓冲立即把次级恢复为唯一声源。
     *
     * 关键：等主出声的整个期间，主增益恒为 0、次级恒为 1，
     * 既不会两首歌一起响，也不会出现两首都没声的静音空档。
     */
    private suspend fun handoff(main: ExoPlayer, sec: ExoPlayer, nextIndex: Int) {
        AppLog.i(LOG_TAG, "埋点 handoff 进入 t=${android.os.SystemClock.elapsedRealtime()}")
        // watchdog：主线程阻塞时，本协程跑在 engine 的 scope（SupervisorJob）上，
        // 不受 Main.immediate 阻塞影响，仍能留下证据。alive() 为假时自退出，不泄漏。
        val watchdog = scope?.launch {
            var rounds = 0
            while (job?.isActive == true) {
                kotlinx.coroutines.delay(2_000L)
                if (job?.isActive != true) break
                rounds++
                AppLog.i(LOG_TAG, "埋点 watchdog：handoff 仍在进行 t=${android.os.SystemClock.elapsedRealtime()} 已等${rounds * 2}s")
            }
        }
        val mg = PlayerHolder.gainProcessor
        val sg = secondaryGain
        // cancel() 会把 job 置空。交接途中用户很可能按了下一首/上一首/暂停，
        // 只要发现「已经不是我在管了」就立刻走人。
        fun alive() = job?.isActive == true

        /** 主长时间卡住或换手中重缓冲：保留次级作为唯一声源，绝不撤掉正在响的音轨 */
        suspend fun holdSecondary(reason: String) {
            timing = timing.copy(
                outcome = "保持次级($reason)",
                totalMs = android.os.SystemClock.elapsedRealtime() - mixStartedAt,
            )
            AppLog.i(TIMING_TAG, timing.summary())
            keepSecondary = true
            emergencyHold = true
            retireJob?.cancel()
            lastReport = reason
            AppLog.e(LOG_TAG, reason)
            isFading = false
            try {
                mg.snapTo(0f)
                sg?.snapTo(1f)
                sec.playWhenReady = true
                sec.play()
            } catch (t: Throwable) {
                AppLog.e(LOG_TAG, "保持次级输出异常", t)
            }
        }

        if (!alive()) return
        // 交接后两路是同一首歌，EQ 必须直通，否则主播放器会带着半截低频继续播
        PlayerHolder.eqProcessor.snapToBypass()
        secondaryEq?.snapToBypass()
        val secNow = runCatching { sec.currentPosition }.getOrDefault(0L)
        val secDur = runCatching { sec.duration }.getOrDefault(C.TIME_UNSET)
        // 留 1.5s 余量，避免预测 target 顶到曲目末尾导致主永远无法「位置前进」
        val ceiling = if (secDur > 1_500L) secDur - 1_500L else Long.MAX_VALUE
        val target = (secNow + startupDelayEstimateMs)
            .coerceAtMost(ceiling)
            .coerceAtLeast(0L)
        val t0 = android.os.SystemClock.elapsedRealtime()
        AppLog.i(
            LOG_TAG,
            "交接开始：secNow=$secNow target=$target startupEst=${startupDelayEstimateMs}ms " +
                "nextIndex=$nextIndex 主状态=${main.playbackState} " +
                "主增益帧=${mg.statFrames.get()} 主fmt=${mg.lastConfig}",
        )

        // 主静音 seek 到「次级届时会到达」的位置：把冷启动延迟算进首次 target，
        // 避免主出声后再补一次 500ms 级的纠偏 seek。
        val seekAt = android.os.SystemClock.elapsedRealtime()
        try {
            mg.snapTo(0f)
            main.seekTo(nextIndex, target)
            main.play()
        } catch (t: Throwable) {
            AppLog.e(LOG_TAG, "交接 seek 异常", t)
        }
        AppLog.i(LOG_TAG, "埋点 handoff seek完成 t=${android.os.SystemClock.elapsedRealtime()} +${android.os.SystemClock.elapsedRealtime() - t0}ms")

        // 一直等到主真的出声。次级全程 into=1 兜底、主 out=0，不留静音空档。
        var waited = 0L
        var audible = false
        while (alive() && !audible) {
            AppLog.i(LOG_TAG, "埋点 handoff 等待轮次 t=${android.os.SystemClock.elapsedRealtime()} waited=${waited}ms")
            audible = awaitMainAudible(main, seekAt, AUDIBLE_WINDOW_MS, target)
            waited += AUDIBLE_WINDOW_MS
            if (!audible) {
                AppLog.w(
                    LOG_TAG,
                    "主尚未出声，次级继续兜底 waited=${waited}ms state=${main.playbackState} " +
                        "loading=${main.isLoading} pos=${runCatching { main.currentPosition }.getOrDefault(-1L)} " +
                        "增益帧=${mg.statFrames.get()} 末次入队距今=" +
                        "${android.os.SystemClock.elapsedRealtime() - mg.lastQueueAtMs}ms",
                )
            }
            if (waited >= AUDIBLE_HARD_LIMIT_MS) break
        }
        if (!alive()) return
        if (!audible) {
            holdSecondary("主播放器 12s 未出声，已保持次级输出(请查看 XFade 日志)")
            return
        }
        val actualStartup = android.os.SystemClock.elapsedRealtime() - seekAt
        timing = timing.copy(startupMs = actualStartup)
        val nextEstimate = ((startupDelayEstimateMs * 2L + actualStartup) / 3L)
            .coerceIn(0L, STARTUP_MAX_MS)
        startupDelayEstimateMs = nextEstimate
        AppLog.i(
            LOG_TAG,
            "交接阶段 主已出声 +${android.os.SystemClock.elapsedRealtime() - t0}ms " +
                "waited=${waited}ms startup=${actualStartup}ms 预测=${startupDelayEstimateMs}ms",
        )

        // 交接途中用户从通知栏 / 车机切走了，就别再往回拽
        if (!alive() || main.currentMediaItemIndex != nextIndex) {
            resetQuietly()
            isFading = false
            AppLog.d(LOG_TAG, "交接途中用户切走，已复位")
            return
        }

        // 位置纠偏：预测后通常已在 75ms 内，直接跳过二次 seek。
        // 真超了才纠一次，并要求主在纠偏位置之后继续前进，不再只看 STATE_READY。
        var drift = runCatching { sec.currentPosition - main.currentPosition }.getOrDefault(0L)
        timing = timing.copy(driftBeforeMs = drift)
        if (abs(drift) > DRIFT_TOLERANCE_MS) {
            val postSeek = runCatching { sec.currentPosition }.getOrDefault(0L)
            val correctedAt = android.os.SystemClock.elapsedRealtime()
            runCatching { main.seekTo(postSeek) }
            val recovered = awaitMainAudible(main, correctedAt, 900L, postSeek)
            if (!alive()) return
            if (!recovered) {
                holdSecondary("纠偏后主播放器未恢复出声，已保持次级输出")
                return
            }
            drift = runCatching { sec.currentPosition - main.currentPosition }.getOrDefault(0L)
            timing = timing.copy(
                correctionMs = android.os.SystemClock.elapsedRealtime() - correctedAt,
            )
            AppLog.i(LOG_TAG, "交接阶段 纠偏完成 drift=${drift}ms")
        } else {
            AppLog.d(LOG_TAG, "交接阶段 漂移 ${drift}ms 在 75ms 容忍内，跳过二次 seek")
        }
        AppLog.d(
            LOG_TAG,
            "交接阶段 位置对齐 drift=${drift}ms +${android.os.SystemClock.elapsedRealtime() - t0}ms",
        )
        delay(SETTLE_MS)

        // 96ms 等幅换手：两路是同一首歌同一段（相关信号），
        // a + (1-a) 才保持合成功率不变；等功率在这里反而会顶上 +3dB。
        var h0 = android.os.SystemClock.elapsedRealtime()
        var recoveries = 0
        while (true) {
            if (!alive()) return
            val stalled = main.playbackState != Player.STATE_READY || main.isLoading || !main.isPlaying
            if (stalled) {
                if (recoveries >= 3) {
                    holdSecondary("换手期间主播放器反复重缓冲，已保持次级输出")
                    return
                }
                recoveries++
                try {
                    mg.snapTo(0f)
                    sg?.snapTo(1f)
                } catch (t: Throwable) {
                    AppLog.e(LOG_TAG, "重缓冲时恢复次级增益异常", t)
                }
                AppLog.w(LOG_TAG, "换手期间检测到重缓冲，次级恢复全音量，换手曲线重启 #$recoveries")
                val basePos = runCatching { main.currentPosition }.getOrDefault(0L)
                val resumed = awaitMainAudible(
                    main,
                    android.os.SystemClock.elapsedRealtime(),
                    900L,
                    basePos,
                )
                if (!alive()) return
                if (!resumed) {
                    holdSecondary("换手期间主播放器未恢复出声，已保持次级输出")
                    return
                }
                h0 = android.os.SystemClock.elapsedRealtime()
            }
            val p = ((android.os.SystemClock.elapsedRealtime() - h0) / HANDOVER_MS.toFloat())
                .coerceIn(0f, 1f)
            val k = shape(p)
            applyGains(k, 1f - k, "handover", p)
            if (p >= 1f) break
            delay(8)
        }

        try {
            sg?.snapTo(0f)
            mg.snapTo(1f)
            PlayerHolder.playerOrNull?.volume = 1f
        } catch (t: Throwable) {
            AppLog.e(LOG_TAG, "交接收尾异常", t)
        }
        // 1.4.5：次级增益已为 0，pause/clearMediaItems 延后 400ms 再做，
        // 不在换手完成那一帧抢主线程（AudioTrack flush 与 UI 切歌重组同帧=顿）。
        scope?.launch {
            delay(400L)
            if (job?.isActive == true || isFading) return@launch
            runCatching {
                sec.playWhenReady = false
                sec.pause()
                sec.clearMediaItems()
            }
        }
        isFading = false
        quietMetaUntil = android.os.SystemClock.elapsedRealtime() + 300L
        lastReport = "已混音衔接 -> ${runCatching { main.mediaMetadata.title }.getOrNull()}"
        AppLog.i(
            LOG_TAG,
            "交接完成：总耗时 ${android.os.SystemClock.elapsedRealtime() - t0}ms $lastReport",
        )
        timing = timing.copy(
            driftAfterMs = drift,
            handoverRecoveries = recoveries,
            totalMs = android.os.SystemClock.elapsedRealtime() - mixStartedAt,
            outcome = "完成",
        )
        AppLog.i(TIMING_TAG, timing.summary())
    }

    /**
     * 主播放器是否真的在输出新音轨：增益链路在 seek 之后处理过样本 +
     * 位置越过 [afterPositionMs] 且连续前进 N 次。
     * 比 3.4.4 的 awaitPlaying（只看 STATE_READY + isPlaying + !isLoading）可靠得多，
     * 也与 GitHub ArchiveTune PR#1143「要求 post-seek 后位置前进」一致。
     */
    private suspend fun awaitMainAudible(
        player: ExoPlayer,
        sinceMs: Long,
        timeoutMs: Long,
        afterPositionMs: Long = 0L,
    ): Boolean {
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        val mg = PlayerHolder.gainProcessor
        var lastPos = -1L
        var stable = 0
        AppLog.i(LOG_TAG, "埋点 awaitMainAudible 开始 timeout=${timeoutMs}ms t=${android.os.SystemClock.elapsedRealtime()}")
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            val pos = runCatching { player.currentPosition }.getOrDefault(-1L)
            val advanced = lastPos >= 0L && pos > lastPos
            lastPos = pos
            val newData = mg.lastQueueAtMs >= sinceMs && mg.statFrames.get() > 0L
            val ok = player.playbackState == Player.STATE_READY && player.isPlaying &&
                newData && pos > afterPositionMs && advanced
            stable = if (ok) stable + 1 else 0
            if (stable >= 3) {
                AppLog.i(LOG_TAG, "埋点 awaitMainAudible 返回 true t=${android.os.SystemClock.elapsedRealtime()}")
                return true
            }
            delay(20)
        }
        AppLog.i(LOG_TAG, "埋点 awaitMainAudible 返回 false t=${android.os.SystemClock.elapsedRealtime()}")
        return false
    }

    /** 一次衔接收尾：记录增益链路处理了多少样本，并延迟释放次级播放器 */
    private fun finishAttempt(sg: GainAudioProcessor?) {
        AppLog.i(LOG_TAG, "埋点 finishAttempt 入口 t=${android.os.SystemClock.elapsedRealtime()}")
        framesAtEnd = sg?.statFrames?.get() ?: 0L
        val delta = framesAtEnd - framesAtStart
        AppLog.i(
            LOG_TAG,
            "本次衔接结束：次级增益链路处理 ${delta} 帧，" +
                "配置次数=${sg?.statConfigured?.get() ?: 0}，格式=${sg?.lastConfig ?: "无"}" +
                "，输出=${PlayerHolder.OUTPUT_CHAIN}",
        )
        if (delta <= 0L) {
            AppLog.w(LOG_TAG, "警告：次级增益链路未处理任何样本(检查 float 输出 / offload / 音频格式)")
        }
        if (keepSecondary) {
            // 主长时间没出声：次级还在当唯一声源，绝不能恢复主增益或释放次级
            keepSecondary = false
            retireJob?.cancel()
            try {
                PlayerHolder.gainProcessor.snapTo(0f)
            } catch (t: Throwable) {
                AppLog.e(LOG_TAG, "保持次级输出时静音主增益异常", t)
            }
            AppLog.w(LOG_TAG, "本次衔接保留次级播放器(主未出声)，不释放")
            return
        }
        try {
            PlayerHolder.gainProcessor.snapTo(1f)
            PlayerHolder.eqProcessor.snapToBypass()
            secondaryEq?.snapToBypass()
            PlayerHolder.playerOrNull?.volume = 1f
        } catch (t: Throwable) {
            AppLog.e(LOG_TAG, "收尾恢复主增益异常", t)
        }
        scheduleRetire()
    }

    /** 等到「READY + isPlaying + 缓冲够 + 位置真的在走」，返回是否等到 */
    private suspend fun awaitPlaying(player: ExoPlayer, timeoutMs: Long): Boolean {
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        var last = player.currentPosition
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (player.playbackState == Player.STATE_READY && player.isPlaying && !player.isLoading) {
                val pos = player.currentPosition
                if (pos != last) return true
            }
            last = player.currentPosition
            delay(10)
        }
        return false
    }

    /**
     * 次级播放器是否真的在出声：增益链路处理过样本 + 位置连续前进 N 次。
     * 3.4.4 只用 awaitPlaying 判定，日志里出现过「次级已出声」但
     * 增益 fmt=未配置 / 配置次数=0 / 0 帧 —— 曲线空转，B 根本没进来。
     */
    private suspend fun awaitSecondaryAudible(
        sec: ExoPlayer,
        sg: GainAudioProcessor,
        sinceMs: Long,
        timeoutMs: Long,
    ): Boolean {
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        var lastPos = -1L
        var stable = 0
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            val pos = runCatching { sec.currentPosition }.getOrDefault(-1L)
            val advanced = lastPos >= 0L && pos > lastPos
            lastPos = pos
            val ok = sec.playbackState == Player.STATE_READY && sec.isPlaying &&
                sg.lastQueueAtMs >= sinceMs && sg.statFrames.get() > 0L && pos > 0L && advanced
            stable = if (ok) stable + 1 else 0
            if (stable >= 3) return true
            delay(20)
        }
        return false
    }

    /** 预加载只等 prepare 完成（READY），绝不要求 isPlaying —— 预加载阶段不能出声 */
    private suspend fun awaitPrepared(player: ExoPlayer, timeoutMs: Long): Boolean {
        val deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (player.playbackState == Player.STATE_READY) return true
            if (player.playbackState == Player.STATE_ENDED) return false
            delay(20)
        }
        return false
    }

    // ---------------- 预加载 ----------------

    /** 下一首响度基础增益：预加载期后台分析，交接时已就绪；没赶上先 1f。 */
    private fun requestSecondaryNormalization(nextItem: MediaItem, sg: GainAudioProcessor) {
        val ctx = appContext ?: return
        if (!PlayerHolder.effects.state.value.normalizationEnabled) {
            sg.baseGain = 1f
            return
        }
        val uri = nextItem.localConfiguration?.uri?.toString() ?: run {
            sg.baseGain = 1f
            return
        }
        val mediaId = nextItem.mediaId
        com.mucar.player.audio.LoudnessNormalizer.requestGain(
            ctx, uri,
            com.mucar.player.audio.LoudnessNormalizer.PRIORITY_NEXT,
        ) { gain ->
            // 次级已换成别的歌时作废
            if (preloadedId == mediaId || secondary?.currentMediaItem?.mediaId == mediaId) {
                sg.baseGain = gain
            }
        }
    }

    /** 歌尾前几秒就把下一首在次级上准备好（静音、停在 0 秒、绝不 play） */
    private fun ensurePreloaded(main: ExoPlayer, nextItem: MediaItem) {
        if (preloadJob?.isActive == true) return
        if (preloadedId == nextItem.mediaId) return
        if (job?.isActive == true) return
        val s = scope ?: return
        val sec = obtainSecondary() ?: return
        val sg = secondaryGain ?: return

        preloadJob = s.launch {
            val preloadStartAt = android.os.SystemClock.elapsedRealtime()
            AppLog.d(LOG_TAG, "预加载开始：${nextItem.mediaId} / ${nextItem.mediaMetadata.title}")
            val ok = try {
                sec.stop()
                sec.clearMediaItems()
                sg.snapTo(0f)
                requestSecondaryNormalization(nextItem, sg)
                sec.setMediaItem(nextItem)
                sec.playbackParameters = main.playbackParameters
                sec.prepare()
                // 关键修复：以前这里 playWhenReady=true 让次级真的播起来，
                // 全靠 setVolume(0) 压住；音量链路一旦失效就是「两首歌同时全音量响」。
                // 预加载只要 prepare 到 READY，真正 play 留给 startMix。
                sec.playWhenReady = false
                true
            } catch (t: Throwable) {
                AppLog.e(LOG_TAG, "预加载准备异常", t)
                false
            }
            if (!ok) {
                preloadedId = null
                return@launch
            }
            if (awaitPrepared(sec, 2_000L)) {
                try {
                    // 智能混音计划已知时直接定位到对拍切入点，交接瞬间零 seek
                    val planPos = autoMixPlan?.takeIf {
                        autoMixPairKey == pairKey(main, nextItem)
                    }?.nextStartPosMs ?: 0L
                    sec.seekTo(planPos)
                    preloadedPosMs = planPos
                    sg.snapTo(0f)
                } catch (t: Throwable) {
                    AppLog.e(LOG_TAG, "预加载复位异常", t)
                }
                preloadedId = nextItem.mediaId
                AppLog.d(
                    LOG_TAG,
                    "预加载就绪(静音、未播放)：sid=${sec.audioSessionId} fmt=${sg.lastConfig}",
                )
                AppLog.i(
                    TIMING_TAG,
                    "预加载耗时=${android.os.SystemClock.elapsedRealtime() - preloadStartAt}ms pos=$preloadedPosMs",
                )
            } else {
                try {
                    sec.playWhenReady = false
                    sec.pause()
                    sec.clearMediaItems()
                    sg.snapTo(0f)
                } catch (t: Throwable) {
                    AppLog.e(LOG_TAG, "预加载超时清理异常", t)
                }
                preloadedId = null
                AppLog.w(LOG_TAG, "预加载超时，本次不预热")
            }
        }
    }

    private fun obtainSecondary(): ExoPlayer? {
        secondary?.let { return it }
        val ctx = appContext ?: return null
        val built = try {
            build(ctx)
        } catch (t: Throwable) {
            AppLog.e(LOG_TAG, "创建次级播放器失败", t)
            return null
        }
        secondary = built
        generation++
        AppLog.i(LOG_TAG, "次级播放器已创建 gen=$generation 输出=${PlayerHolder.OUTPUT_CHAIN}")
        return built
    }

    /**
     * 次级播放器的输出参数跟主播放器保持一致（Hi-Res float / 降采样 / 音效 / PCM 增益），
     * 否则淡入那几秒的音色和后面几秒不一样，反而更「听得出来」。
     */
    private fun build(context: Context): ExoPlayer {
        val attrs = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        // 与主播放器一致：强制关掉 32bit float 输出。
        // Media3 1.5.1 在 float 输出分支会完全跳过 audioProcessorChain.getAudioProcessors()，
        // 导致次级增益处理器对 24bit/Hi-Res 曲目从不 configure（3.4.4 日志 0 帧）。
        val floatOutput = false
        val downsample = DownsampleAudioProcessor(PlayerHolder.MAX_SAMPLE_RATE)
        val gain = GainAudioProcessor()
        gain.snapTo(0f)
        secondaryGain = gain
        val eq = EqHandoverProcessor()
        eq.snapToBypass()
        secondaryEq = eq
        val bassMax = com.mucar.player.audio.BassMaxAudioProcessor()
        bassMax.enabled = PlayerHolder.effects.state.value.bassMaxEnabled
        secondaryBassMax = bassMax
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(floatOutput)
                    // float 输出会跳过用户处理器链；offload 也会整条绕过，两者都必须关
                    .setAudioOffloadSupportProvider(PlayerHolder.offloadDisabled)
                    .setAudioProcessors(arrayOf(downsample, eq, gain, bassMax))
                    .build()
            }
        }.setEnableDecoderFallback(true)

        return ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(PlayerHolder.mediaSourceFactory(context))
            .build().apply {
            // 不抢音频焦点：焦点归主播放器，次级只是「帮它垫一条音轨」
            setAudioAttributes(attrs, /* handleAudioFocus = */ false)
            setHandleAudioBecomingNoisy(false)
            // 增益由 GainAudioProcessor 负责，player.volume 恒为 1f，
            // 避免和 PCM 增益叠成二重衰减，也避免遗留 0f 导致次级永远静音。
            volume = 1f

            // 音色对齐：主播放器挂了均衡器 / 低音增强 / 环绕，次级挂一套同参数的。
            addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    val sid = audioSessionId
                    if (sid > 0) syncEffects(sid)
                }
            })
        }
    }

    private fun syncEffects(sessionId: Int) {
        val src = PlayerHolder.effects.state.value
        // onEvents 很勤（每次状态变化都来），同一套参数只挂一次，
        // 反复下发会让系统效果器抖动。签名含完整 Profile，交接前后音色一致。
        val sig = "${src.enabled}/${src.bassMaxEnabled}/${src.profile.signature()}"
        secondaryBassMax?.enabled = src.bassMaxEnabled
        if (sessionId == effectsSessionId && sig == effectsSignature) return

        // 次级引擎不落盘、不抢设备档案，只跟随主引擎
        val engine = secondaryEffects
            ?: runCatching { AudioEffectEngine(persist = false) }.getOrNull() ?: return
        secondaryEffects = engine
        effectsSessionId = sessionId
        effectsSignature = sig
        runCatching {
            engine.attach(sessionId)
            engine.applyProfile(
                src.profile,
                enabled = src.enabled && src.presetId != EffectPresets.OFF,
            )
        }.onFailure {
            AppLog.e(LOG_TAG, "次级音效同步失败", it)
        }
    }

    fun status(): String {
        val mode = Prefs.transitionMode
        val seconds = Prefs.crossfadeSeconds
        val mg = PlayerHolder.gainProcessor
        val sg = secondaryGain
        return buildString {
            append("方式 ${Prefs.transitionModeName(mode)}")
            append("，时长 ${if (seconds <= 0) "关闭" else "${seconds}s"}")
            append("，曲线 S 形等功率")
            append("，引擎${if (scope != null) "已启动" else "未启动"}")
            append("，渐变走 PCM 增益(${PlayerHolder.OUTPUT_CHAIN}，offload 已关)")
            append("，主增益 ${f3(mg.gain)} / ${mg.lastConfig} / ${mg.statFrames.get()} 帧")
            if (mode == Prefs.TRANSITION_MIX) {
                append("，次级${if (secondary != null) "已就绪" else "未创建"}")
                append("，预加载${if (preloadedId != null) "就绪" else "无"}")
                append("，同专辑不交叉${if (Prefs.albumGapless) "开" else "关"}")
                append("，智能混音${if (Prefs.autoMix) "开" else "关"}")
                autoMixPlan?.let {
                    append("(计划 ${"%.0f".format(it.currentBpm)}->${"%.0f".format(it.nextBpm)}BPM align@${it.alignAtPosMs})")
                }
                append("，次级增益 ${sg?.let { f3(it.gain) } ?: "无"} / ${sg?.lastConfig ?: "无"}")
                append("，上次衔接次级处理 ${framesAtEnd - framesAtStart} 帧")
            }
            append("，最近曲线 $lastGainSample")
            append("，$lastReport")
        }
    }
}
