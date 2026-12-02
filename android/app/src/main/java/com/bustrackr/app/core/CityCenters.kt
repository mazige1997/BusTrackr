package com.bustrackr.app.core

import android.content.Context
import org.json.JSONObject

/**
 * cityId → (lat, lng) 城市中心表，由 DataV 行政区划与车来了城市列表预匹配生成
 * （android/app/src/main/assets/city-centers.json，485/493 城市，约 13KB）。
 * 用于把 GPS 定位就近解析成车来了 cityId。
 */
object CityCenters {

    @Volatile
    private var cache: Map<String, Pair<Double, Double>>? = null

    fun get(context: Context): Map<String, Pair<Double, Double>> {
        cache?.let { return it }
        synchronized(this) {
            cache?.let { return it }
            val map = try {
                val text = context.assets.open("city-centers.json").bufferedReader().use { it.readText() }
                val o = JSONObject(text)
                buildMap {
                    val keys = o.keys()
                    while (keys.hasNext()) {
                        val cityId = keys.next()
                        val p = o.getJSONArray(cityId)
                        put(cityId, p.getDouble(0) to p.getDouble(1))
                    }
                }
            } catch (_: Exception) {
                emptyMap()
            }
            cache = map
            return map
        }
    }

    /** 就近返回车来了 cityId（平方距离足够比较，无需开方）。 */
    fun nearestCity(context: Context, lat: Double, lng: Double): Pair<String, Pair<Double, Double>>? =
        get(context).entries.minByOrNull { (_, c) ->
            val dLat = lat - c.first
            val dLng = lng - c.second
            dLat * dLat + dLng * dLng
        }?.let { (id, c) -> id to c }
}
