package com.bustrackr.app.core

import org.json.JSONArray
import org.json.JSONObject

private fun JSONObject.arr(key: String): List<JSONObject> {
    val a: JSONArray = optJSONArray(key) ?: return emptyList()
    return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
}

private fun JSONObject.str(key: String, def: String = ""): String = optString(key, def) ?: def
private fun JSONObject.integer(key: String, def: Int = 0): Int = optInt(key, def)
private fun JSONObject.long(key: String, def: Long = 0): Long = optLong(key, def)
private fun JSONObject.double(key: String, def: Double = 0.0): Double = optDouble(key, def)

data class City(val id: String, val name: String, val pinyin: String) {
    constructor(o: JSONObject) : this(o.str("cityId"), o.str("cityName"), o.str("pinyin"))
}

data class Status(
    val mode: String,
    val reason: String,
    val cities: List<City>,
    val cityCount: Int,
    val tick: Long,
    val forceMock: Boolean,
) {
    constructor(o: JSONObject) : this(
        o.str("mode", "unknown"),
        o.str("reason"),
        o.arr("cities").map(::City),
        o.integer("cityCount"),
        o.long("tick"),
        o.optBoolean("forceMock"),
    )

    val isLive: Boolean get() = mode == "live"
}

data class Direction(val direction: Int, val lineId: String, val startSn: String, val endSn: String, val firstTime: String, val lastTime: String) {
    constructor(o: JSONObject) : this(
        o.integer("direction"), o.str("lineId"), o.str("startSn"), o.str("endSn"),
        o.str("firstTime", "--"), o.str("lastTime", "--"),
    )
}

data class LineGroup(
    val name: String,
    val lineNo: String,
    val lineId: String,
    val startSn: String,
    val endSn: String,
    val isSubway: Boolean,
    val directions: List<Direction>,
) {
    constructor(o: JSONObject) : this(
        o.str("name"), o.str("lineNo"), o.str("lineId"), o.str("startSn"), o.str("endSn"),
        o.optBoolean("isSubway"),
        o.arr("directions").map(::Direction),
    )
}

data class Metro(val name: String, val lineNo: String, val color: String?) {
    constructor(o: JSONObject) : this(o.str("name"), o.str("lineNo"), o.optString("color").ifBlank { null })
}

data class Eta(val travelTime: Long, val arrivalTime: Long, val displayTime: String) {
    constructor(o: JSONObject) : this(o.long("travelTime"), o.long("arrivalTime"), o.str("displayTime", "即将到站"))
}

data class Bus(
    val id: String,
    val licence: String,
    val order: Int,
    val speed: Double,
    val capacity: Int,
    val distance: Long,
    val stopsAway: Double,
    val nextStop: String,
    val progress: Double,
    val eta: Eta?,
) {
    constructor(o: JSONObject) : this(
        o.str("busId"), o.str("licence"), o.integer("order"), o.double("speed"),
        o.integer("capacity"), o.long("distanceToWaitStn"), o.double("stopsAway"),
        o.str("nextStop"), o.double("progress"),
        o.optJSONObject("eta")?.let(::Eta),
    )
}

data class Station(
    val order: Int,
    val id: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val physicalId: String?,
    val metros: List<Metro>,
    /** true 表示坐标已是 GCJ-02（搜索接口），false 为 WGS-84（线路详情）。 */
    val gcj: Boolean,
) {
    constructor(o: JSONObject) : this(
        o.integer("order"), o.str("sId"), o.str("sn"),
        // 线路详情用 wgsLat/wgsLng，搜索接口用 lat/lng（含 gpsType 标注）
        if (o.has("wgsLat")) o.double("wgsLat") else o.double("lat"),
        if (o.has("wgsLng")) o.double("wgsLng") else o.double("lng"),
        o.optString("physicalStId").ifBlank { null }, o.arr("metros").map(::Metro),
        !o.has("wgsLat") && o.str("gpsType") == "gcj",
    )
}

data class LineInfo(
    val id: String,
    val name: String,
    val lineNo: String,
    val direction: Int,
    val startSn: String,
    val endSn: String,
    val firstTime: String,
    val lastTime: String,
    val price: String,
    val stationsNum: Int,
) {
    constructor(o: JSONObject) : this(
        o.str("lineId"), o.str("name"), o.str("lineNo"), o.integer("direction"),
        o.str("startSn"), o.str("endSn"),
        o.str("firstTime", "--"), o.str("lastTime", "--"), o.str("price", "--"), o.integer("stationsNum"),
    )
}

data class LineDetail(
    val line: LineInfo,
    val stations: List<Station>,
    val buses: List<Bus>,
    val reverse: Direction?,
    val reverseId: String?,
    val targetOrder: Int,
    val empty: Boolean,
    val hint: String,
) {
    constructor(o: JSONObject) : this(
        LineInfo(o.optJSONObject("line") ?: JSONObject()),
        (o.arr("stations")).map(::Station),
        o.arr("buses").map(::Bus).sortedBy { it.distance },
        o.optJSONObject("reverseDirection")?.let(::Direction),
        o.optJSONObject("reverseDirection")?.optString("lineId")?.ifBlank { null },
        o.integer("targetOrder").coerceAtLeast(1),
        o.optBoolean("empty"),
        o.str("hint"),
    )
}

data class RealtimeInfo(val buses: List<Bus>, val realData: Boolean, val note: String) {
    constructor(o: JSONObject) : this(
        o.arr("buses").map(::Bus).sortedBy { it.distance },
        o.optBoolean("realData"),
        o.optString("note"),
    )
}

/** 时刻表：scheduled=按时刻表发车（分时段组），interval=间隔发车；行内容已格式化。 */
data class Timetable(val mode: String, val title: String, val tip: String, val note: String, val rows: List<String>) {
    constructor(o: JSONObject) : this(
        o.str("mode", "unknown"),
        o.str("title"),
        o.str("tip"),
        o.str("note"),
        timetableRows(o),
    )
}

/** Kotlin 不允许在委托构造参数里内联 lambda，抽成顶层函数。rows 为内核规范化后的分时段组。 */
private fun timetableRows(o: JSONObject): List<String> {
    val arr: JSONArray = o.optJSONArray("rows") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val e = arr.optJSONObject(i) ?: return@mapNotNull null
        val f = e.optString("fTime")
        val t = e.optString("eTime")
        val tips = e.optString("tips")
        val times: JSONArray = e.optJSONArray("times") ?: JSONArray()
        val timeList = (0 until times.length()).mapNotNull { times.optString(it).takeIf { s -> s.isNotBlank() } }
        buildString {
            append("$f – $t")
            if (tips.isNotBlank()) append("（$tips）")
            if (timeList.isNotEmpty()) append("\n${timeList.joinToString("　")}")
        }
    }
}

data class StopBus(val id: String, val travelTime: Long, val distance: Long, val capacity: Int) {
    constructor(o: JSONObject) : this(
        o.str("busId"), o.long("travelTime"), o.long("distanceToDest"), o.integer("capacity"),
    )
}

data class StopLine(
    val lineId: String,
    val name: String,
    val startSn: String,
    val endSn: String,
    val firstTime: String,
    val lastTime: String,
    val direction: Int,
    val price: String,
    val targetOrder: Int,
    val buses: List<StopBus>,
) {
    constructor(o: JSONObject) : this(
        o.str("lineId"), o.str("name"), o.str("startSn"), o.str("endSn"),
        o.str("firstTime", "--"), o.str("lastTime", "--"),
        o.integer("direction"), o.str("price", "--"),
        o.integer("targetOrder"), o.arr("buses").map(::StopBus),
    )
}

data class Platform(
    val id: String,
    val name: String,
    val distance: Long,
    val note: String,
    val lines: List<StopLine>,
    val metros: List<Metro>,
) {
    constructor(o: JSONObject) : this(
        o.str("sId"), o.str("sn"), o.long("distance"), o.str("note"),
        o.arr("lines").map(::StopLine), o.arr("metros").map(::Metro),
    )
}

data class NearbyStop(
    val id: String,
    val name: String,
    val distance: Long,
    val isSubway: Boolean,
    val physicalId: String?,
    val namesakeId: String?,
    val lines: List<StopLine>,
    val metros: List<Metro>,
) {
    constructor(o: JSONObject) : this(
        o.str("sId"), o.str("sn"), o.long("distance"),
        o.optBoolean("isSubway"),
        o.optString("physicalStId").ifBlank { null },
        o.optString("namesakeStId").ifBlank { null },
        o.arr("lines").map(::StopLine),
        o.arr("subwayLines").map { Metro(it.str("name"), it.str("shortName"), it.optString("color").ifBlank { null }) },
    )
}

data class Hub(val physicalId: String, val name: String, val cityId: String) {
    constructor(o: JSONObject) : this(o.str("physicalStId"), o.str("sn"), o.str("cityId"))
}

data class Poi(val name: String, val address: String, val district: String, val lat: Double, val lng: Double) {
    constructor(o: JSONObject) : this(o.str("name"), o.str("address"), o.str("district"), o.double("lat"), o.double("lng"))
}

/** 路线规划的起/终点；gcj=true 坐标已是 GCJ-02（地名/POI），false 为 WGS-84（手机 GPS，内核统一纠偏）。 */
data class PlanPlace(val name: String, val lat: Double, val lng: Double, val gcj: Boolean)

/** 规划方案中的一段：步行段（含导航步骤）或乘车段（可跳线路详情）。 */
data class PlanSegment(
    val walk: Boolean,
    val distance: Long,
    val duration: Long,
    val name: String,
    val lineId: String,
    val metro: Boolean,
    val from: String,
    val to: String,
    val viaStops: Int,
    val firstTime: String,
    val lastTime: String,
    val color: String,
    val steps: List<String>,
    val alts: List<String> = emptyList(),
    val arrivalTip: String = "",
    val fare: String = "",
) {
    constructor(o: JSONObject) : this(
        o.str("type") == "walk",
        o.long("distance"), o.long("duration"),
        o.str("name"), o.str("lineId"), o.optBoolean("metro"),
        o.str("from"), o.str("to"), o.integer("viaStops"),
        o.str("first"), o.str("last"), o.str("color"),
        o.arr("steps").map { it.str("text") }.filter { it.isNotBlank() },
        o.strList("alts"),
        o.str("arrivalTip"),
        o.str("fare"),
    )
}

private fun JSONObject.strList(key: String): List<String> {
    val a = optJSONArray(key) ?: return emptyList()
    return (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } }
}

/** 掌上公交源的首段实时刷新参数（CMD112）。 */
data class PlanRealQuery(val line: String, val dir: String, val order: String, val station: String) {
    constructor(o: JSONObject) : this(o.str("line"), o.str("dir"), o.str("order"), o.str("station"))
}

/** 方案首段的实时预告条目（如 "29路 8站 · 12分钟"）。 */
data class PlanRealItem(val name: String, val text: String) {
    constructor(o: JSONObject) : this(o.str("name"), o.str("text"))
}

/** 一个完整换乘方案；transfers 为乘车段数，实际换乘次数 = transfers - 1。 */
data class TransitPlan(
    val duration: Long,
    val walk: Long,
    val distance: Long,
    val tag: String,
    val transfers: Int,
    val segments: List<PlanSegment>,
    val durationText: String = "",
    val stationNum: String = "",
    val realQuery: PlanRealQuery? = null,
) {
    constructor(o: JSONObject) : this(
        o.long("duration"), o.long("walk"), o.long("distance"),
        o.str("tag"), o.integer("transfers"), o.arr("segments").map(::PlanSegment),
        o.str("durationText"), o.str("stationNum"),
        o.optJSONObject("realQuery")?.takeIf { it.length() > 0 }?.let(::PlanRealQuery),
    )
}

data class PlanResult(val plans: List<TransitPlan>, val excluded: Int, val note: String, val source: String = "") {
    constructor(o: JSONObject) : this(o.arr("plans").map(::TransitPlan), o.integer("excluded"), o.str("note"), o.str("source"))
}

/** 线路走向图的一个轨迹点；stopOrder 非空表示该点同时是站点。 */
data class RoutePoint(val lat: Double, val lng: Double, val stopOrder: Int?) {
    constructor(o: JSONObject) : this(
        o.double("lat"), o.double("lng"),
        o.optInt("stopOrder", -1).takeIf { it >= 0 },
    )
}

data class SearchResult(
    val lines: List<LineGroup>,
    val stations: List<Station>,
    val pois: List<Poi>,
) {
    constructor(o: JSONObject) : this(
        o.arr("lines").map(::LineGroup),
        o.arr("stations").map(::Station),
        o.arr("pois").map(::Poi),
    )
}
