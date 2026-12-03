package com.bustrackr.app.core

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/** org.json 没有 orEmpty：把可空 JSONArray 安全转成 JSONObject 列表。 */
private fun JSONArray?.objects(): List<JSONObject> =
    this?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()

/** 只负责把 JNI 返回的 JSON 转成模型；无网络库、无反射。 */
class Repository {

    suspend fun status(forceMock: Boolean? = null): Status {
        val q = forceMock?.let { "forceMock=${if (it) 1 else 0}" }.orEmpty()
        return Status(RustBridge.call("/api/status", q))
    }

    /** 全量城市列表（车来了 493 + 掌上公交独有约 246，含县级行政区）。 */
    suspend fun cities(): List<City> =
        RustBridge.call("/api/cities").optJSONArray("cities").objects().map(::City)

    /** 线路走向轨迹（含站点锚点），用于绘制站点路线图。 */
    suspend fun lineRoute(cityId: String, lineId: String): List<RoutePoint> =
        RustBridge.call("/api/line/${enc(lineId)}/route", "cityId=$cityId")
            .optJSONArray("points").objects().map(::RoutePoint)

    suspend fun search(cityId: String, keyword: String): SearchResult =
        SearchResult(RustBridge.call("/api/search", "cityId=$cityId&q=${enc(keyword)}"))

    suspend fun lineDetail(cityId: String, lineId: String, targetOrder: Int = 0): LineDetail {
        val q = "cityId=$cityId&targetOrder=$targetOrder"
        return LineDetail(RustBridge.call("/api/line/${enc(lineId)}", q))
    }

    /** 实时车辆：realData 表示上游为真实定位，否则为预测；note 为上游行为说明。 */
    suspend fun realtime(cityId: String, lineId: String, targetOrder: Int): RealtimeInfo {
        val q = "cityId=$cityId&targetOrder=$targetOrder"
        return RealtimeInfo(RustBridge.call("/api/line/${enc(lineId)}/realtime", q))
    }

    /** 线路时刻表（按时刻表发车 / 间隔发车）。 */
    suspend fun timetable(cityId: String, lineId: String, lineNo: String, direction: Int): Timetable {
        val q = "cityId=$cityId&lineId=${enc(lineId)}&lineNo=${enc(lineNo)}&direction=$direction"
        return Timetable(RustBridge.call("/api/timetable", q))
    }

    suspend fun nearby(cityId: String, lat: Double, lng: Double): List<NearbyStop> {
        val json = RustBridge.call("/api/nearby", "cityId=$cityId&lat=$lat&lng=$lng&limit=8")
        return (json.optJSONArray("stops") ?: JSONArray()).let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map(::NearbyStop)
        }
    }

    /**
     * 公交换乘规划（车来了数据源）。
     * strategy: 0=推荐 1=换乘少 2=步行少 3=时间短；起终点坐标由内核统一纠偏为 GCJ-02。
     */
    suspend fun plan(
        cityId: String,
        origin: PlanPlace,
        dest: PlanPlace,
        strategy: Int,
        excludeRail: Boolean,
    ): PlanResult {
        val q = buildString {
            append("cityId=$cityId")
            append("&on=${enc(origin.name)}&olat=${origin.lat}&olng=${origin.lng}&otype=${if (origin.gcj) "gcj" else "wgs"}")
            append("&dn=${enc(dest.name)}&dlat=${dest.lat}&dlng=${dest.lng}&dtype=${if (dest.gcj) "gcj" else "wgs"}")
            append("&strategy=$strategy&excludeRail=${if (excludeRail) 1 else 0}")
        }
        return PlanResult(RustBridge.call("/api/plan", q))
    }

    /** 方案首段实时预告（掌上公交源 CMD112）。 */
    suspend fun planReal(cityId: String, q: PlanRealQuery): List<PlanRealItem> {
        val qs = "cityId=$cityId&line=${enc(q.line)}&dir=${enc(q.dir)}&order=${enc(q.order)}&station=${enc(q.station)}"
        val json = RustBridge.call("/api/plan_real", qs)
        val a = json.optJSONArray("items") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map(::PlanRealItem)
    }

    suspend fun stopDetail(
        cityId: String,
        physicalId: String,
        namesakeId: String = "",
        lat: Double? = null,
        lng: Double? = null,
    ): List<Platform> {
        val q = buildString {
            append("cityId=$cityId")
            if (namesakeId.isNotBlank()) append("&namesakeStId=${enc(namesakeId)}")
            if (lat != null && lng != null) append("&lat=$lat&lng=$lng&geo_lat=$lat&geo_lng=$lng")
        }
        val json = RustBridge.call("/api/stop/${enc(physicalId)}", q)
        return (json.optJSONArray("stations") ?: JSONArray()).let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map(::Platform)
        }
    }

    companion object {
        private fun enc(v: String): String = URLEncoder.encode(v, "UTF-8")

        /** 离线定位用的城市中心，实时接口可用时由 nearby 覆盖。 */
        val CENTERS: Map<String, Pair<Double, Double>> = mapOf(
            "053" to (38.0450 to 114.4900),
            "034" to (31.2304 to 121.4737),
            "027" to (39.9087 to 116.3975),
            "155" to (30.2762 to 120.1642),
        )
    }
}
