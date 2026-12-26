package com.mucar.player.player

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.database.StandaloneDatabaseProvider
import java.io.File
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.DefaultRenderersFactory
import com.mucar.player.audio.AudioEffectEngine
import com.mucar.player.audio.DownsampleAudioProcessor
import com.mucar.player.audio.EqHandoverProcessor
import com.mucar.player.audio.GainAudioProcessor

/**
 * 全局唯一的播放器实例。
 *
 * 之所以不用 MediaController 中转：音效必须挂到 ExoPlayer 的 audioSessionId 上，
 * 而 sessionId 只有持有 ExoPlayer 的那一侧才拿得到。UI 与 PlaybackService 同进程，
 * 直接共享同一个实例最省事，也让音效面板能实时改参数。
 */
@androidx.annotation.OptIn(UnstableApi::class)
object PlayerHolder {

    private var instance: ExoPlayer? = null

    val effects = AudioEffectEngine()

    /** 当前生效的降采样处理器（诊断用；init 后非 null） */
    var downsampleProcessor: DownsampleAudioProcessor? = null
        private set

    /**
     * 主播放器的 PCM 增益处理器。混音过渡的淡出/淡入全部走这里，
     * 不再用 ExoPlayer.setVolume —— 后者在 offload / HAL 上可能不生效。
     */
    val gainProcessor = GainAudioProcessor()

    /** 重低音拉满 PCM 处理器（链尾，限幅兜底） */
    val bassMaxProcessor = com.mucar.player.audio.BassMaxAudioProcessor()

    init {
        // 重低音拉满：引擎状态（含落盘恢复/设备档案切换）实时下发链尾处理器
        bassMaxProcessor.enabled = effects.state.value.bassMaxEnabled
        effects.bassMaxListener = { bassMaxProcessor.enabled = it }
    }

    /** 智能混音 EQ 交接（低频先换/高频后换）；非混音时增益恒 1，严格直通 */
    val eqProcessor = EqHandoverProcessor()

    /** FFT 频域卷积处理器（可加载 FIR IR 做卷积 EQ / 混响），默认旁路。UI 通过 setConvolutionIr 控制。 */
    val convolutionProcessor = com.mucar.player.audio.ConvolutionAudioProcessor()

    /** 输出链路说明（设置页 / XFade 诊断共用） */
    const val OUTPUT_CHAIN = "int16 PCM 用户链(32bit float 输出已强制关闭)"

    /** 降采样上限：关掉 float 后统一走 int16 分支，48kHz 是设备最稳的 AudioTrack 采样率 */
    const val MAX_SAMPLE_RATE = 48_000

    /**
     * 显式宣告「不支持 offload」。挂了 AudioProcessor 链就必须关 offload，
     * 否则音频直接由 DSP 输出、整条处理器链被绕过，渐变会完全失效。
     * 主播放器与次级播放器共用这一份，保证两路输出链路一致。
     */
    val offloadDisabled = object : DefaultAudioSink.AudioOffloadSupportProvider {
        override fun getAudioOffloadSupport(
            format: Format,
            audioAttributes: AudioAttributes,
        ): AudioOffloadSupport = AudioOffloadSupport.DEFAULT_UNSUPPORTED
    }

    /**
     * 睡眠定时已到点、等当前曲放完再停（VM 维护）。
     * 混音衔接引擎据此暂停启动交叉，避免下一首先叠进来。
     */
    @Volatile
    var sleepWaitTrackEndPending: Boolean = false

    /**
     * 按「同时播放」偏好应用音频焦点策略（改开关时 VM 调用，立即生效）：
     * 同时播放开 = 不请求/不抢占焦点，其它 App 可与 MuMusic 一起出声；
     * 关 = Media3 标准焦点处理（被抢时降音量/暂停、抢回恢复）。
     * 拔耳机自动暂停（becoming noisy）不受此开关影响，始终保留。
     */
    fun applyAudioFocusPolicy() {
        val exo = instance ?: return
        val attrs = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()
        exo.setAudioAttributes(
            attrs,
            /* handleAudioFocus = */ !com.mucar.player.data.Prefs.allowSimultaneousPlay,
        )
    }

    /** 当前媒体会话（PlaybackService 创建后写入），兜底通知与自检用 */
    @Volatile
    var session: androidx.media3.session.MediaLibraryService.MediaLibrarySession? = null

    val player: ExoPlayer
        get() = instance ?: error("PlayerHolder 尚未初始化")

    /** 未初始化时返回 null，给「可能还没创建播放器」的调用方用（歌词元数据刷新） */
    val playerOrNull: ExoPlayer?
        get() = instance

    /**
     * 主/次播放器共用的 MediaSourceFactory：
     * - mumusic-online:// 引用在 loader 线程懒解析成真实直链（单飞+缓存，见 OnlineUrlCache）；
     * - http 直链注入插件登记的 Referer/UA 头；
     * - 本地文件原样放行。
     */
    fun mediaSourceFactory(context: Context): DefaultMediaSourceFactory {
        val resolving = ResolvingDataSource.Factory(
            DefaultDataSource.Factory(context.applicationContext),
        ) { dataSpec: DataSpec ->
            val uri = dataSpec.uri
            if (uri.scheme == "mumusic-online") {
                val resolved = com.mucar.player.data.online.OnlineUrlCache
                    .resolveBlocking(uri.toString())
                dataSpec.buildUpon()
                    .setUri(android.net.Uri.parse(resolved.url))
                    .setHttpRequestHeaders(resolved.headers)
                    .build()
            } else {
                val headers = com.mucar.player.data.online.OnlineHeaders.get(uri.toString())
                if (headers.isEmpty()) dataSpec
                else dataSpec.buildUpon().setHttpRequestHeaders(headers).build()
            }
        }
        // 在线流缓存（512MB LRU）：重播/拖进度走本地缓存省流量少缓冲。
        // 只缓存 http(s)/mumusic-online，本地文件直读不复制一份。
        val cache = mediaCache(context)
        val cacheFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(resolving)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val localFactory = DefaultDataSource.Factory(context.applicationContext)
        val routing = DataSource.Factory {
            // 按 open 时的 uri 选路需要 DataSource 层判断，这里用 Resolving 包一层不可行，
            // 故返回组合 DataSource：见 RoutingDataSource
            RoutingDataSource(cacheFactory, localFactory)
        }
        return DefaultMediaSourceFactory(routing)
    }

    @Volatile private var cacheInstance: SimpleCache? = null
    private fun mediaCache(context: Context): SimpleCache =
        cacheInstance ?: synchronized(this) {
            cacheInstance ?: SimpleCache(
                File(context.applicationContext.cacheDir, "media_cache"),
                LeastRecentlyUsedCacheEvictor(512L * 1024 * 1024),
                StandaloneDatabaseProvider(context.applicationContext),
            ).also { cacheInstance = it }
        }

    /** http(s)/mumusic-online 走缓存，其余（本地文件/content）直读。 */
    private class RoutingDataSource(
        private val cacheFactory: DataSource.Factory,
        private val localFactory: DataSource.Factory,
    ) : DataSource {
        private var delegate: DataSource? = null
        override fun open(dataSpec: DataSpec): Long {
            val scheme = dataSpec.uri.scheme?.lowercase()
            val d = if (scheme == "http" || scheme == "https" || scheme == "mumusic-online")
                cacheFactory.createDataSource() else localFactory.createDataSource()
            delegate = d
            return d.open(dataSpec)
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            delegate?.read(buffer, offset, length) ?: -1
        override fun getUri(): android.net.Uri? = delegate?.uri
        override fun close() { delegate?.close(); delegate = null }
        override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
            delegate?.addTransferListener(transferListener)
        }
    }

    fun init(context: Context): ExoPlayer {
        instance?.let { return it }

        val app = context.applicationContext
        val attrs = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        // 3.4.5：强制关闭 32bit float 输出。
        // Media3 1.5.1 DefaultAudioSink.configure() 在 shouldUseFloatOutput(pcmEncoding)
        // （enableFloatOutput && 24/32bit 高分辨率 PCM）为真时，只挂
        // toFloatPcmAvailableAudioProcessors，完全跳过 audioProcessorChain.getAudioProcessors()。
        // 于是 setAudioProcessors() 里的 GainAudioProcessor / DownsampleAudioProcessor
        // 对 Hi-Res 曲目从不 configure —— 3.4.4 真机日志「次级增益链路处理 0 帧、
        // 配置次数=0、格式=未配置」就是这么来的，渐变实际完全没生效。
        // 关掉 float 后所有曲目都走 int16 PCM 分支，用户处理器链必定生效。
        // 同时显式关闭 offload（offload 也会整条绕过处理器链）。
        // 两个处理器：降采样（192kHz 文件会让 AudioTrack 初始化失败）+
        // PCM 增益（渐变落在音频数据上，不依赖设备 HAL 的 AudioTrack.setVolume）。
        val floatOutput = false
        val downsampleProcessor = DownsampleAudioProcessor(MAX_SAMPLE_RATE)
        val renderersFactory = object : DefaultRenderersFactory(app) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(floatOutput)
                    .setAudioOffloadSupportProvider(offloadDisabled)
                    .setAudioProcessors(arrayOf(downsampleProcessor, convolutionProcessor, eqProcessor, gainProcessor, bassMaxProcessor))
                    .build()
            }
        }.setEnableDecoderFallback(true)

        val exo = ExoPlayer.Builder(app, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory(app))
            .build()
        this.downsampleProcessor = downsampleProcessor
        exo.setAudioAttributes(
            attrs,
            /* handleAudioFocus = */
            !com.mucar.player.data.Prefs.allowSimultaneousPlay,
        )
        exo.setHandleAudioBecomingNoisy(true)
        // WakeLock 按曲目类型切（1.4.30 省电）：本地文件只需 WAKE_MODE_LOCAL
        // （只防 CPU 睡眠），在线流才 WAKE_MODE_NETWORK（额外锁 WiFi，
        // 耗电明显）。切歌时在下面监听里动态调整。
        exo.setWakeMode(C.WAKE_MODE_LOCAL)

        exo.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                val scheme = mediaItem?.localConfiguration?.uri?.scheme?.lowercase()
                val network = scheme == "http" || scheme == "https" ||
                    scheme == "mumusic-online"
                exo.setWakeMode(
                    if (network) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL,
                )
            }

            override fun onEvents(player: Player, events: Player.Events) {
                val sid = exo.audioSessionId
                if (sid > 0) effects.attach(sid)
            }
        })

        instance = exo
        PlayStatsTracker.attach(exo)
        return exo
    }

    fun release() {
        gainProcessor.snapTo(1f)
        gainProcessor.reset()
        effects.release()
        instance?.release()
        instance = null
        downsampleProcessor = null
    }
}
