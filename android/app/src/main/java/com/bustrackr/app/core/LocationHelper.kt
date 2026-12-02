package com.bustrackr.app.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.HandlerThread
import androidx.core.content.ContextCompat
import kotlin.coroutines.resume

/** 只用系统 LocationManager 定位，无 Play Services 依赖，低端机友好。 */
object LocationHelper {

    private const val FRESH_MS = 120_000L // 2 分钟内的缓存坐标视为新鲜
    private const val FIX_TIMEOUT_MS = 8_000L

    fun hasPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private data class Fix(val lat: Double, val lng: Double, val ageMs: Long)

    /** 最近已知位置及其龄期；WGS84 坐标系，与车来了接口 gpstype=wgs 一致。 */
    private fun lastKnown(context: Context): Fix? {
        if (!hasPermission(context)) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return null
        var best: Location? = null
        for (provider in listOf(
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER,
            LocationManager.PASSIVE_PROVIDER,
        )) {
            try {
                val loc = lm.getLastKnownLocation(provider) ?: continue
                if (best == null || loc.time > best!!.time) best = loc
            } catch (_: SecurityException) {
                // 权限被系统撤销
            } catch (_: IllegalArgumentException) {
                // 设备无此 provider
            }
        }
        val loc = best ?: return null
        val ageMs = (System.currentTimeMillis() - loc.time).coerceIn(0, Long.MAX_VALUE)
        return Fix(loc.latitude, loc.longitude, ageMs)
    }

    /**
     * 取当前坐标：缓存新鲜（<2 分钟）直接用；否则监听 GPS/网络等一次刷新，
     * 最多等 [timeoutMs]，超时回退缓存坐标。
     */
    suspend fun current(context: Context, timeoutMs: Long = FIX_TIMEOUT_MS): Pair<Double, Double>? {
        val cached = lastKnown(context)
        if (cached != null && cached.ageMs < FRESH_MS) return cached.lat to cached.lng

        return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            if (lm == null || !hasPermission(context)) {
                cont.resume(cached?.let { it.lat to it.lng })
                return@suspendCancellableCoroutine
            }
            val thread = HandlerThread("bustrackr-loc")
            thread.start()
            val listener = LocationListener { loc ->
                if (cont.isActive) cont.resume(loc.latitude to loc.longitude)
            }
            val finish = Runnable {
                try {
                    lm.removeUpdates(listener)
                } catch (_: Exception) {
                }
                thread.quitSafely()
                if (cont.isActive) cont.resume(cached?.let { it.lat to it.lng })
            }
            val handler = Handler(thread.looper)
            handler.postDelayed(finish, timeoutMs)
            cont.invokeOnCancellation {
                handler.removeCallbacks(finish)
                try {
                    lm.removeUpdates(listener)
                } catch (_: Exception) {
                }
                thread.quitSafely()
            }
            for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                try {
                    lm.requestLocationUpdates(provider, 0L, 0f, listener, thread.looper)
                } catch (_: SecurityException) {
                } catch (_: IllegalArgumentException) {
                }
            }
        }
    }
}
