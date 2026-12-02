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
) {
    constructor(o: JSONObject) : this(
        o.integer("order"), o.str("sId"), o.str("sn"), o.double("wgsLat"), o.double("wgsLng"),
        o.optString("physicalStId").ifBlank { null }, o.arr("metros").map(::Metro),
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

data class Poi(val name: String, val address: String, val district: String) {
    constructor(o: JSONObject) : this(o.str("name"), o.str("address"), o.str("district"))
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
