package com.mucar.player.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/**
 * 首页问候天气：粗略定位 + Open-Meteo 当前天气（免费、无 key）。
 *
 * 隐私与克制：只用 ACCESS_COARSE_LOCATION，只在首页问候区展示一行；
 * 拒绝授权就只显示问候，不反复弹窗（问过一次记标记）。
 * 缓存 1 小时落 Prefs；无网/失败回退上次缓存，没有缓存则不显示天气行。
 */
object WeatherStore {

    data class Weather(
        val tempC: Int,
        val code: Int,          // WMO weather code
        val city: String?,
        val fetchedAt: Long,
    )

    private const val CACHE_KEY = "weatherCacheV1"
    private const val ASKED_KEY = "weatherPermAsked"
    private const val TTL_MS = 60L * 60 * 1000

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context, Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED

    /** 是否已经请求过定位权限（只问一次，拒绝后不再打扰）。 */
    fun permissionAsked(): Boolean = Prefs.rawString(ASKED_KEY) == "1"

    fun markPermissionAsked() = Prefs.setRawString(ASKED_KEY, "1")

    /** 天气缓存字节数（缓存管理统计用）。 */
    fun cacheBytes(): Long =
        Prefs.rawString(CACHE_KEY)?.toByteArray(Charsets.UTF_8)?.size?.toLong() ?: 0L

    /** 清天气缓存；定位授权标记保留，不会因此重新弹窗要权限。 */
    fun clearCache() = Prefs.removeRaw(CACHE_KEY)

    /** 上次缓存（可能过期）；无缓存返回 null。 */
    fun cached(): Weather? {
        val raw = Prefs.rawString(CACHE_KEY) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            Weather(
                tempC = o.getInt("temp"),
                code = o.getInt("code"),
                city = o.optString("city").takeIf { it.isNotBlank() },
                fetchedAt = o.getLong("at"),
            )
        }.getOrNull()
    }

    private fun save(w: Weather) {
        Prefs.setRawString(
            CACHE_KEY,
            JSONObject()
                .put("temp", w.tempC)
                .put("code", w.code)
                .put("city", w.city ?: "")
                .put("at", w.fetchedAt)
                .toString(),
        )
    }

    /**
     * 取天气：缓存未过期直接用；过期则定位+拉取，失败回退旧缓存。
     * 无定位权限返回旧缓存（可能为 null），不抛异常。
     */
    suspend fun load(context: Context): Weather? {
        val cache = cached()
        if (cache != null && System.currentTimeMillis() - cache.fetchedAt < TTL_MS) return cache
        if (!hasPermission(context)) return cache
        val fresh = runCatching { fetch(context.applicationContext) }.getOrNull()
        if (fresh != null) save(fresh)
        return fresh ?: cache
    }

    private suspend fun fetch(context: Context): Weather? {
        val loc = lastKnown(context) ?: requestOnce(context) ?: return null
        val url = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=${loc.latitude}&longitude=${loc.longitude}" +
            "&current=temperature_2m,weather_code&timezone=auto"
        val json = withContext(Dispatchers.IO) { httpGet(url) } ?: return null
        val current = JSONObject(json).optJSONObject("current") ?: return null
        val temp = current.optDouble("temperature_2m", Double.NaN)
        if (temp.isNaN()) return null
        return Weather(
            tempC = temp.roundToInt(),
            code = current.optInt("weather_code", -1),
            city = reverseCity(context, loc),
            fetchedAt = System.currentTimeMillis(),
        )
    }

    private fun httpGet(url: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 6_000
                setRequestProperty("User-Agent", "MuMusic (local music player; android)")
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    /** 各 provider 的 lastKnown 取最新一个（粗略定位足够）。 */
    private fun lastKnown(context: Context): Location? {
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        return runCatching {
            lm.getProviders(true)
                .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                .maxByOrNull { it.time }
        }.getOrNull()
    }

    /** lastKnown 为空时单次定位，8 秒超时放弃（不阻塞首页）。 */
    private suspend fun requestOnce(context: Context): Location? {
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val provider = listOf(
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
            LocationManager.GPS_PROVIDER,
        ).firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
            ?: return null
        return withTimeoutOrNull(8_000) {
            suspendCancellableCoroutine { cont ->
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        runCatching { lm.removeUpdates(this) }
                        if (cont.isActive) cont.resume(location)
                    }

                    @Deprecated("deprecated in API 29")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                    override fun onProviderEnabled(provider: String) {}
                    override fun onProviderDisabled(provider: String) {}
                }
                cont.invokeOnCancellation { runCatching { lm.removeUpdates(listener) } }
                runCatching {
                    @Suppress("MissingPermission")
                    lm.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
                }.onFailure { if (cont.isActive) cont.resume(null) }
            }
        }
    }

    /** 系统 Geocoder 反查城市名；无后端（部分国行 ROM）时静默返回 null。 */
    private suspend fun reverseCity(context: Context, loc: Location): String? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context, Locale.CHINESE)
        val address = if (Build.VERSION.SDK_INT >= 33) {
            withTimeoutOrNull(4_000) {
                suspendCancellableCoroutine { cont ->
                    runCatching {
                        geocoder.getFromLocation(loc.latitude, loc.longitude, 1) { list ->
                            if (cont.isActive) cont.resume(list.firstOrNull())
                        }
                    }.onFailure { if (cont.isActive) cont.resume(null) }
                }
            }
        } else {
            withContext(Dispatchers.IO) {
                @Suppress("DEPRECATION")
                runCatching {
                    geocoder.getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()
                }.getOrNull()
            }
        } ?: return null
        return (address.locality ?: address.subAdminArea ?: address.adminArea)
            ?.removeSuffix("市")
            ?.takeIf { it.isNotBlank() }
    }

    /** WMO weather code → 中文状况。 */
    fun conditionText(code: Int): String = when (code) {
        0 -> "晴"
        1 -> "晴间多云"
        2 -> "多云"
        3 -> "阴"
        45, 48 -> "雾"
        51, 53, 55 -> "毛毛雨"
        56, 57 -> "冻毛毛雨"
        61 -> "小雨"
        63 -> "中雨"
        65 -> "大雨"
        66, 67 -> "冻雨"
        71 -> "小雪"
        73 -> "中雪"
        75 -> "大雪"
        77 -> "雪粒"
        80, 81, 82 -> "阵雨"
        85, 86 -> "阵雪"
        95 -> "雷阵雨"
        96, 99 -> "雷阵雨伴冰雹"
        else -> ""
    }
}
