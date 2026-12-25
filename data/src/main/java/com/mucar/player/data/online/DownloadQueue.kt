package com.mucar.player.data.online

import android.content.Context
import com.mucar.player.data.AppLog
import com.mucar.player.data.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * 下载队列管理器（进程内单例）：并发调度 + 暂停/继续/重试/取消 + 持久化。
 * 真正下载走 [OnlineDownloader.download]；暂停 = 取消协程并保留 .part，
 * 继续时重新解析直链并带 Range 续传。队列落 Prefs，重启后恢复未完成任务。
 */
object DownloadQueueManager {
    private const val TAG = "下载队列"
    private const val PREF_KEY = "downloadQueueV1"
    private const val MAX_TASKS = 100

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val jobs = mutableMapOf<String, Job>()
    private val jobSpecs = mutableMapOf<String, OnlineDownloader.DownloadJob>()
    @Volatile private var appContext: Context? = null
    @Volatile private var restored = false
    @Volatile private var networkCallbackRegistered = false

    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    /** 任务完成/失败回调（AppRoot 设置：刷新曲库 + Toast）。在主线程调用。 */
    @Volatile var onTaskFinished: ((DownloadTask, Boolean, String) -> Unit)? = null

    val concurrency: Int get() = DownloadQueueLogic.normalizeConcurrency(Prefs.downloadConcurrency)

    fun setConcurrency(v: Int) {
        Prefs.downloadConcurrency = DownloadQueueLogic.normalizeConcurrency(v)
        pump()
    }

    /** 启动时恢复持久化队列（幂等）。排队中的任务自动续跑。 */
    fun restore(context: Context) {
        registerNetworkCallback(context)
        synchronized(lock) {
            appContext = context.applicationContext
            if (restored) return
            restored = true
            val raw = Prefs.rawString(PREF_KEY) ?: return
            val list = runCatching {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val uri = o.optString("onlineUri")
                    val ref = OnlineTrack.decode(uri) ?: return@mapNotNull null
                    val status = runCatching {
                        DownloadStatus.valueOf(o.optString("status"))
                    }.getOrDefault(DownloadStatus.Paused)
                    val task = DownloadTask(
                        id = o.optString("id").ifBlank { return@mapNotNull null },
                        key = o.optString("key"),
                        title = o.optString("title"),
                        artist = o.optString("artist"),
                        quality = o.optString("quality", DownloadQuality.DEFAULT),
                        status = DownloadQueueLogic.restoredStatus(status),
                        progress = o.optDouble("progress", 0.0).toFloat().coerceIn(0f, 1f),
                        error = o.optString("error"),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                        onlineUri = uri,
                    )
                    jobSpecs[task.id] = OnlineDownloader.DownloadJob(
                        title = ref.title, artist = ref.artist, album = ref.album,
                        durationMs = ref.durationMs, sourceLabel = ref.sourceLabel,
                        coverUrl = ref.coverUrl, source = ref.toResult(),
                        quality = task.quality,
                    )
                    task
                }
            }.getOrDefault(emptyList())
            _tasks.value = list.takeLast(MAX_TASKS)
            if (list.isNotEmpty()) AppLog.i(TAG, "恢复下载队列 ${list.size} 个任务")
        }
        pump()
    }

    /** 入队。同一首已在排队/下载中返回 false（不重复入队）。 */
    fun enqueue(context: Context, job: OnlineDownloader.DownloadJob): Boolean {
        restore(context)
        val key = job.source.source + "|" + job.source.songId
        synchronized(lock) {
            if (_tasks.value.any { it.key == key && it.isActive }) return false
            // 同曲旧的失败/取消记录被新任务取代，避免列表堆积
            val kept = _tasks.value.filterNot {
                it.key == key && (it.status == DownloadStatus.Failed ||
                    it.status == DownloadStatus.Cancelled)
            }
            val id = key + "|" + System.currentTimeMillis()
            val task = DownloadTask(
                id = id, key = key, title = job.title, artist = job.artist,
                quality = DownloadQuality.normalize(job.quality),
                onlineUri = OnlineTrack.encode(OnlineTrackRef.fromResult(job.source)),
            )
            jobSpecs[id] = job
            _tasks.value = (kept + task).takeLast(MAX_TASKS)
            persistLocked()
        }
        pump()
        return true
    }

    fun pause(id: String) {
        var jobToCancel: Job? = null
        synchronized(lock) {
            val t = _tasks.value.firstOrNull { it.id == id } ?: return
            if (!DownloadQueueLogic.canPause(t.status)) return
            updateLocked(id) { it.copy(status = DownloadStatus.Paused) }
            jobToCancel = jobs.remove(id)
            persistLocked()
        }
        jobToCancel?.cancel()
        pump()
    }

    fun resume(id: String) = requeue(id, DownloadQueueLogic::canResume)

    fun retry(id: String) = requeue(id, DownloadQueueLogic::canRetry)

    private fun requeue(id: String, allowed: (DownloadStatus) -> Boolean) {
        synchronized(lock) {
            val t = _tasks.value.firstOrNull { it.id == id } ?: return
            if (!allowed(t.status)) return
            updateLocked(id) { it.copy(status = DownloadStatus.Queued, error = "") }
            persistLocked()
        }
        pump()
    }

    fun cancel(id: String) {
        var jobToCancel: Job? = null
        synchronized(lock) {
            val t = _tasks.value.firstOrNull { it.id == id } ?: return
            if (!DownloadQueueLogic.canCancel(t.status)) return
            updateLocked(id) { it.copy(status = DownloadStatus.Cancelled) }
            jobToCancel = jobs.remove(id)
            persistLocked()
        }
        jobToCancel?.cancel()
        pump()
    }

    /** 移除记录（下载中的先取消）；同时删 .part 残片。 */
    fun remove(id: String) {
        var jobToCancel: Job? = null
        var spec: OnlineDownloader.DownloadJob? = null
        synchronized(lock) {
            val t = _tasks.value.firstOrNull { it.id == id } ?: return
            jobToCancel = jobs.remove(id)
            spec = jobSpecs.remove(id)
            _tasks.value = _tasks.value.filterNot { it.id == id }
            persistLocked()
            @Suppress("UNUSED_EXPRESSION") t
        }
        jobToCancel?.cancel()
        val ctx = appContext
        val s = spec
        if (ctx != null && s != null) scope.launch { OnlineDownloader.deletePart(ctx, s) }
        pump()
    }

    fun pauseAll() {
        _tasks.value.filter { DownloadQueueLogic.canPause(it.status) }
            .forEach { pause(it.id) }
    }

    fun resumeAll() {
        synchronized(lock) {
            _tasks.value = _tasks.value.map {
                if (it.status == DownloadStatus.Paused) {
                    it.copy(status = DownloadStatus.Queued, error = "")
                } else it
            }
            persistLocked()
        }
        pump()
    }

    fun clearFinished() {
        synchronized(lock) {
            val removed = _tasks.value.filter {
                it.status == DownloadStatus.Done || it.status == DownloadStatus.Cancelled
            }
            removed.forEach { jobSpecs.remove(it.id) }
            _tasks.value = _tasks.value - removed.toSet()
            persistLocked()
        }
    }

    private fun updateLocked(id: String, f: (DownloadTask) -> DownloadTask) {
        _tasks.value = _tasks.value.map { if (it.id == id) f(it) else it }
    }

    private fun persistLocked() {
        runCatching {
            val arr = JSONArray()
            _tasks.value.forEach { t ->
                arr.put(JSONObject()
                    .put("id", t.id).put("key", t.key)
                    .put("title", t.title).put("artist", t.artist)
                    .put("quality", t.quality).put("status", t.status.name)
                    .put("progress", t.progress.toDouble())
                    .put("error", t.error).put("createdAt", t.createdAt)
                    .put("onlineUri", t.onlineUri))
            }
            Prefs.setRawString(PREF_KEY, arr.toString())
        }
    }

    /** 外部触发调度（移动网络下载开关打开时）。 */
    fun pumpNow() = pump()

    /**
     * 网络变化时重新调度：移动网络下载关时排队的任务，
     * 连上 Wi-Fi（非计费）后自动开始，不用用户手动点继续。
     */
    private fun registerNetworkCallback(context: Context) {
        if (networkCallbackRegistered) return
        networkCallbackRegistered = true
        runCatching {
            val cm = context.applicationContext.getSystemService(
                Context.CONNECTIVITY_SERVICE,
            ) as android.net.ConnectivityManager
            cm.registerDefaultNetworkCallback(
                object : android.net.ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: android.net.Network) = pump()
                    override fun onCapabilitiesChanged(
                        network: android.net.Network,
                        caps: android.net.NetworkCapabilities,
                    ) = pump()
                },
            )
        }
    }

    private fun pump() {
        val ctx = appContext ?: return
        // 移动网络下载关 + 当前计费网络：排队任务原地等待（不失败、不丢），
        // 任务行显示等待原因；已在下载的任务不中断。
        if (com.mucar.player.data.CellularNetwork.isDownloadBlocked(ctx)) {
            synchronized(lock) {
                val waiting = _tasks.value.any {
                    it.status == DownloadStatus.Queued &&
                        it.error != com.mucar.player.data.CellularPolicy
                            .DOWNLOAD_WAITING_MESSAGE
                }
                if (waiting) {
                    _tasks.value = _tasks.value.map {
                        if (it.status == DownloadStatus.Queued) {
                            it.copy(
                                error = com.mucar.player.data.CellularPolicy
                                    .DOWNLOAD_WAITING_MESSAGE,
                            )
                        } else it
                    }
                    persistLocked()
                }
            }
            return
        }
        val toStart: List<String>
        synchronized(lock) {
            toStart = DownloadQueueLogic.nextRunnable(_tasks.value, concurrency)
                .filter { it !in jobs && jobSpecs.containsKey(it) }
            toStart.forEach { id ->
                updateLocked(id) { it.copy(status = DownloadStatus.Running, error = "") }
            }
            if (toStart.isNotEmpty()) persistLocked()
        }
        toStart.forEach { id -> startTask(ctx, id) }
    }

    private fun startTask(ctx: Context, id: String) {
        val spec = synchronized(lock) { jobSpecs[id] } ?: return
        val job = scope.launch {
            var lastProgress = -1f
            try {
                val result = OnlineDownloader.download(ctx, spec) { p ->
                    if (p - lastProgress >= 0.01f || p >= 1f) {
                        lastProgress = p
                        synchronized(lock) {
                            updateLocked(id) {
                                if (it.status == DownloadStatus.Running) {
                                    it.copy(progress = p.coerceIn(0f, 1f))
                                } else it
                            }
                        }
                    }
                }
                finish(id, DownloadStatus.Done, progress = 1f, error = "",
                    ok = true,
                    note = if (result.alreadyExisted) "已在本地曲库" else "下载完成，已加入曲库")
            } catch (e: CancellationException) {
                // 暂停/取消已在 pause()/cancel() 里落状态，这里只释放槽位
                synchronized(lock) { jobs.remove(id); persistLocked() }
                pump()
                throw e
            } catch (t: Throwable) {
                val msg = t.message ?: t.javaClass.simpleName
                AppLog.w(TAG, "下载失败 ${spec.title}: $msg")
                finish(id, DownloadStatus.Failed, progress = null, error = msg,
                    ok = false, note = "下载失败：$msg")
            }
        }
        synchronized(lock) { jobs[id] = job }
    }

    private fun finish(
        id: String, status: DownloadStatus, progress: Float?, error: String,
        ok: Boolean, note: String,
    ) {
        val task: DownloadTask?
        synchronized(lock) {
            jobs.remove(id)
            updateLocked(id) {
                // 用户已在完成瞬间点了暂停/取消则尊重用户状态
                if (it.status == DownloadStatus.Paused ||
                    it.status == DownloadStatus.Cancelled
                ) it else it.copy(
                    status = status,
                    progress = progress ?: it.progress,
                    error = error,
                )
            }
            task = _tasks.value.firstOrNull { it.id == id }
            persistLocked()
        }
        if (task != null && task.status == status) {
            val cb = onTaskFinished
            if (cb != null) scope.launch(Dispatchers.Main) { cb(task, ok, note) }
        }
        pump()
    }
}
