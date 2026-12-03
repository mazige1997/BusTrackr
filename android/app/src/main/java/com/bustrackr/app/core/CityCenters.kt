package com.bustrackr.app.core

import android.content.Context
import org.json.JSONObject

/**
 * cityId → (lat, lng) 城市中心表，由 DataV 行政区划与双源城市列表（车来了 + 掌上公交）
 * 预匹配生成（android/app/src/main/assets/city-centers.json，747 城，约 25KB）。
 * "m:城市名" 键为掌上公交独有城市。用于把 GPS 定位就近解析成对应数据源的城市 ID。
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

    /** 就近返回数据源城市 ID（车来的数字 ID 或 "m:" 掌上公交城市）。 */
    fun nearestCity(context: Context, lat: Double, lng: Double): Pair<String, Pair<Double, Double>>? =
        get(context).entries.minByOrNull { (_, c) ->
            val dLat = lat - c.first
            val dLng = lng - c.second
            dLat * dLat + dLng * dLng
        }?.let { (id, c) -> id to c }
}
