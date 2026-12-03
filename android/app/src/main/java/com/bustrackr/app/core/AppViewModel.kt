package com.bustrackr.app.core

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UiState(
    val theme: String = "system",
    val status: Status? = null,
    val cityId: String = "053",
    val query: String = "",
    val search: SearchResult? = null,
    val searching: Boolean = false,
    val selectedLineId: String? = null,
    val detail: LineDetail? = null,
    val targetOrder: Int = 1,
    val reverseId: String? = null,
    val routeMode: Int = 0, // 0 纵向轨道，1 站点时间轴，2 站点路线图，3 时刻表
    val tab: Int = 0, // 0 附近，1 关于
    val nearby: List<NearbyStop> = emptyList(),
    val stopName: String = "",
    val stopPhysicalId: String = "",
    val stopNamesake: String = "",
    val platforms: List<Platform> = emptyList(),
    val busy: Boolean = false,
    // 覆盖层关闭动画期间的冻结标志：数据延迟清理，避免退出动画闪空白
    val stopClosing: Boolean = false,
    val lineClosing: Boolean = false,
    val error: String = "",
    val hasLocation: Boolean = false,
    val nearbyHint: String = "",
    val lastLat: Double? = null,
    val lastLng: Double? = null,
    val fullCities: List<City> = emptyList(),
    val routePoints: List<RoutePoint> = emptyList(),
    val realtime: RealtimeInfo? = null,
    val timetable: Timetable? = null,
    val timetableLoading: Boolean = false,
    // 到站提醒：提醒提前分钟数 + 当前生效的提醒（一次触发后自动清除）
    val reminderMinutes: Int = 2,
    val reminderLineId: String? = null,
    val reminderStopName: String = "",
    // 路线规划：起终点、策略与结果（planPick: -1 无 0 选起点 1 选终点）
    val planOrigin: PlanPlace? = null,
    val planDest: PlanPlace? = null,
    val planStrategy: Int = 0,
    val planExcludeRail: Boolean = false,
    val planLoading: Boolean = false,
    val planResult: List<TransitPlan> = emptyList(),
    /** 方案数据源标识（"mygolbs"=掌上公交，空=车来了）：决定策略区差异（掌上公交无铁路方案） */
    val planSource: String = "",
    /** 方案首段实时预告（掌上公交源）：方案下标 → 预告文本 */
    val planReal: Map<Int, String> = emptyMap(),
    val planNote: String = "",
    val planHint: String = "",
    val planPick: Int = -1,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = Repository()
    private val prefs = app.getSharedPreferences("bustrackr", Application.MODE_PRIVATE)
    private val _ui = MutableStateFlow(
        UiState(
            theme = prefs.getString("theme", "system") ?: "system",
            cityId = prefs.getString("cityId", "053") ?: "053",
            reminderMinutes = prefs.getInt("reminderMinutes", 2),
        )
    )
    val ui: StateFlow<UiState> = _ui.asStateFlow()
    val nativeVersion: String = RustBridge.version

    /** 会话级标记：定位权限只自动询问一次，避免反复弹窗。 */
    var locationAsked = false

    private var searchJob: Job? = null
    private var closeJob: Job? = null

    init {
        AppLogger.log(app, "app", "启动 Rust=${RustBridge.version}")
        refresh()
    }

    private fun fail(e: Throwable) {
        AppLogger.log(getApplication(), "error", "请求失败: ${e.message}")
        _ui.update { it.copy(busy = false, searching = false, error = e.message ?: "请求失败") }
    }

    fun dismissError() = _ui.update { it.copy(error = "") }

    fun setCity(id: String) {
        prefs.edit().putString("cityId", id).apply()
        _ui.update {
            it.copy(
                cityId = id, query = "", search = null, nearby = emptyList(),
                platforms = emptyList(), stopName = "", stopPhysicalId = "", stopNamesake = "",
                lastLat = null, lastLng = null, nearbyHint = "",
                planOrigin = null, planDest = null, planResult = emptyList(),
                planNote = "", planHint = "", planPick = -1, planReal = emptyMap(),
            )
        }
        launchSafe { loadNearby() }
    }

    fun setQuery(text: String) {
        _ui.update { it.copy(query = text) }
        searchJob?.cancel()
        if (text.isBlank()) {
            _ui.update { it.copy(search = null, searching = false) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(220)
            _ui.update { it.copy(searching = true) }
            try {
                val result = repo.search(_ui.value.cityId, text.trim())
                _ui.update { it.copy(search = result, searching = false, error = "") }
            } catch (e: Throwable) {
                fail(e)
            }
        }
    }

    fun setTab(tab: Int) {
        _ui.update { it.copy(tab = tab) }
        if (tab == 0) launchSafe { loadNearby() }
    }

    fun setRouteMode(mode: Int) = _ui.update { it.copy(routeMode = mode) }

    // ===== 到站提醒 =====

    fun setReminderMinutes(m: Int) {
        prefs.edit().putInt("reminderMinutes", m).apply()
        _ui.update { it.copy(reminderMinutes = m) }
    }

    /** 同一线路再次点击即取消提醒；一次触发后自动清除。 */
    fun toggleReminder(lineId: String, stopName: String) {
        if (_ui.value.reminderLineId == lineId) {
            _ui.update { it.copy(reminderLineId = null, reminderStopName = "") }
            AppLogger.log(getApplication(), "notify", "取消提醒 line=$lineId")
        } else {
            _ui.update { it.copy(reminderLineId = lineId, reminderStopName = stopName) }
            AppLogger.log(getApplication(), "notify", "设置提醒 line=$lineId stop=$stopName 提前=${_ui.value.reminderMinutes}分")
        }
    }

    /** 站点详情刷新后检查：该线路最近一班车的预计到达时间。 */
    private fun checkStopReminder(platforms: List<Platform>) {
        val state = _ui.value
        val lineId = state.reminderLineId ?: return
        val line = platforms.asSequence().flatMap { it.lines.asSequence() }.firstOrNull { it.lineId == lineId } ?: return
        val sec = line.buses.minOfOrNull { it.travelTime } ?: return
        if (sec in 0L..state.reminderMinutes * 60L) {
            fireReminder(line.name, line.endSn, (sec / 60L).toInt().coerceAtLeast(1))
        }
    }

    /** 线路页刷新后检查：车辆 ETA 毫秒差。 */
    private fun checkLineReminder(detail: LineDetail) {
        val state = _ui.value
        val lineId = state.reminderLineId ?: return
        if (detail.line.id != lineId) return
        val now = System.currentTimeMillis()
        val ms = detail.buses.mapNotNull { it.eta?.arrivalTime }.minOfOrNull { it - now } ?: return
        if (ms in 1..state.reminderMinutes * 60_000L) {
            fireReminder(detail.line.name, detail.line.endSn, (ms / 60_000L).toInt().coerceAtLeast(1))
        }
    }

    private fun fireReminder(lineName: String, endSn: String, minutes: Int) {
        val state = _ui.value
        val stopName = state.reminderStopName.ifBlank { "候车站" }
        Notify.post(
            getApplication(),
            "🚌 $lineName 即将到站",
            "开往「$endSn」方向，约 $minutes 分钟后到达 $stopName",
        )
        AppLogger.log(getApplication(), "notify", "已提醒 line=$lineName stop=$stopName 提前=$minutes 分")
        _ui.update { it.copy(reminderLineId = null, reminderStopName = "") }
    }

    fun toggleTheme() {
        val next = when (_ui.value.theme) {
            "light" -> "dark"
            "dark" -> "system"
            else -> "light"
        }
        prefs.edit().putString("theme", next).apply()
        _ui.update { it.copy(theme = next) }
    }

    fun setForceMock(value: Boolean) = launchSafe {
        try {
            AppLogger.log(getApplication(), "source", "forceMock=$value")
            val status = repo.status(value)
            _ui.update { it.copy(status = status, error = "") }
            refreshData()
        } catch (e: Throwable) {
            fail(e)
        }
    }

    fun selectLine(lineId: String) = launchSafe {
        try {
            closeJob?.cancel()
            _ui.update {
                it.copy(
                    busy = true, selectedLineId = lineId, error = "", routePoints = emptyList(),
                    realtime = null, timetable = null, timetableLoading = false, lineClosing = false,
                )
            }
            val detail = repo.lineDetail(_ui.value.cityId, lineId)
            _ui.update {
                it.copy(
                    detail = detail,
                    targetOrder = detail.targetOrder,
                    reverseId = detail.reverseId,
                    busy = false,
                )
            }
            // 站点路线图为可选内容，失败静默（保持全景轨道可用）
            launchSafe {
                try {
                    val pts = repo.lineRoute(_ui.value.cityId, lineId)
                    AppLogger.log(getApplication(), "route", "line=$lineId points=${pts.size}")
                    _ui.update { it.copy(routePoints = pts) }
                } catch (_: Throwable) {
                }
            }
        } catch (e: Throwable) {
            fail(e)
        }
    }

    /** 关闭线路覆盖层：先标记关闭（退出动画期间保留画面），动画结束后清理数据。 */
    fun closeLine() {
        _ui.update { it.copy(lineClosing = true) }
        closeJob?.cancel()
        closeJob = viewModelScope.launch {
            delay(400)
            _ui.update {
                if (it.lineClosing) it.copy(
                    selectedLineId = null, detail = null, routePoints = emptyList(),
                    realtime = null, timetable = null, timetableLoading = false, lineClosing = false,
                ) else it
            }
        }
    }

    fun selectStation(order: Int) = launchSafe {
        _ui.update { it.copy(targetOrder = order) }
        val id = _ui.value.selectedLineId ?: return@launchSafe
        try {
            val rt = repo.realtime(_ui.value.cityId, id, order)
            _ui.update { state ->
                state.copy(
                    detail = state.detail?.copy(buses = rt.buses, targetOrder = order),
                    realtime = rt,
                )
            }
            // 切换候车站同样走一次提醒检测，避免只在 15 秒整点刷新时才触发
            _ui.value.detail?.let { checkLineReminder(it) }
        } catch (e: Throwable) {
            fail(e)
        }
    }

    /** 切到"时刻表"标签时按需拉取一次。 */
    fun loadTimetable() = launchSafe {
        val id = _ui.value.selectedLineId ?: return@launchSafe
        val state = _ui.value
        if (state.timetable != null || state.timetableLoading) return@launchSafe
        _ui.update { it.copy(timetableLoading = true) }
        try {
            val line = state.detail?.line
            val tt = repo.timetable(state.cityId, id, line?.lineNo ?: "", line?.direction ?: 0)
            AppLogger.log(getApplication(), "timetable", "line=$id mode=${tt.mode} rows=${tt.rows.size}")
            _ui.update { it.copy(timetable = tt, timetableLoading = false) }
        } catch (e: Throwable) {
            AppLogger.log(getApplication(), "timetable", "line=$id 失败: ${e.message}")
            _ui.update { it.copy(timetableLoading = false) }
        }
    }

    fun reverseLine() {
        val id = _ui.value.reverseId ?: return
        selectLine(id)
    }

    fun openStop(physicalId: String, namesakeId: String, name: String) = launchSafe {
        try {
            closeJob?.cancel()
            _ui.update {
                it.copy(
                    busy = true, stopName = name, stopPhysicalId = physicalId, stopNamesake = namesakeId,
                    stopClosing = false, error = "",
                )
            }
            val state = _ui.value
            val platforms = repo.stopDetail(state.cityId, physicalId, namesakeId, state.lastLat, state.lastLng)
            AppLogger.log(getApplication(), "stop", "站=$name phy=$physicalId 平台=${platforms.size}")
            _ui.update { it.copy(platforms = platforms, busy = false) }
            checkStopReminder(platforms)
        } catch (e: Throwable) {
            fail(e)
        }
    }

    /** 关闭站点详情覆盖层：先标记关闭（退出动画期间保留画面），动画结束后清理数据。 */
    fun closeStop() {
        _ui.update { it.copy(stopClosing = true) }
        closeJob?.cancel()
        closeJob = viewModelScope.launch {
            delay(400)
            _ui.update {
                if (it.stopClosing) it.copy(
                    stopName = "", stopPhysicalId = "", stopNamesake = "", platforms = emptyList(), stopClosing = false,
                ) else it
            }
        }
    }

    /**
     * 页面可见时由 Activity 每 15 秒调用一次。
     * silent=true 用于后台定时刷新：失败只记日志，不弹错误条、不清数据（避免网络抖动反复打扰）。
     */
    fun refresh(silent: Boolean = false) = launchSafe {
        try {
            val status = repo.status()
            AppLogger.log(
                getApplication(), "status",
                "mode=${status.mode} reason=${status.reason} hotCities=${status.cities.size}",
            )
            _ui.update { it.copy(status = status, error = "") }
            refreshData()
        } catch (e: Throwable) {
            AppLogger.log(getApplication(), "error", "刷新失败(${if (silent) "静默" else "提示"}): ${e.message}")
            if (!silent) fail(e)
        }
    }

    private suspend fun refreshData() {
        val state = _ui.value
        when {
            state.selectedLineId != null && state.detail != null -> {
                val detail = repo.lineDetail(state.cityId, state.selectedLineId!!, state.targetOrder)
                _ui.update { it.copy(detail = detail) }
                checkLineReminder(detail)
            }
            state.tab == 0 && state.stopName.isBlank() && state.query.isBlank() -> loadNearby()
            state.stopName.isNotBlank() && state.stopPhysicalId.isNotBlank() && !state.busy -> {
                try {
                    val fresh = repo.stopDetail(state.cityId, state.stopPhysicalId, state.stopNamesake, state.lastLat, state.lastLng)
                    // 基于最新状态原子更新：上游偶发返回空时不覆盖既有数据，避免站点详情"闪没"
                    _ui.update { cur ->
                        if (fresh.isNotEmpty() || cur.platforms.isEmpty()) cur.copy(platforms = fresh)
                        else cur
                    }
                    if (fresh.isEmpty()) {
                        AppLogger.log(getApplication(), "stop", "刷新返回空，保留既有平台数据")
                    }
                    checkStopReminder(_ui.value.platforms)
                } catch (e: Throwable) {
                    // 刷新失败不打断当前详情页，仅记录
                    AppLogger.log(getApplication(), "stop", "刷新站点失败: ${e.message}（保留既有数据）")
                }
            }
        }
    }

    private suspend fun loadNearby(lat: Double? = null, lng: Double? = null) {
        val state = _ui.value
        // 优先会话坐标，其次内置中心表（车来了 + 掌上公交共 747 城）
        val center = Repository.CENTERS[state.cityId]
            ?: CityCenters.get(getApplication())[state.cityId]
        val la = lat ?: state.lastLat ?: center?.first
        val ln = lng ?: state.lastLng ?: center?.second
        if (la == null || ln == null) {
            // 非内置城市且定位尚未就绪：不再硬编造上海中心发无效请求（会返回 distance=-1 的错误结果）
            AppLogger.log(getApplication(), "nearby", "city=${state.cityId} 无可用坐标，等待定位回填")
            _ui.update { it.copy(nearby = emptyList(), nearbyHint = "正在等待定位…") }
            return
        }
        try {
            val stops = repo.nearby(state.cityId, la, ln)
            AppLogger.log(
                getApplication(), "nearby",
                "city=${state.cityId} lat=$la lng=$ln stops=${stops.size} top=${stops.firstOrNull()?.let { "${it.name}/${it.distance}m" } ?: "-"}",
            )
            _ui.update { it.copy(nearby = stops) }
        } catch (e: Throwable) {
            fail(e)
        }
    }

    /** 定位权限授予后取当前坐标（缓存 2 分钟内直接用，否则等一次 GPS/网络刷新），就近选数据源城市。 */
    fun useDeviceLocation() = launchSafe {
        val loc = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            LocationHelper.current(getApplication())
        }
        if (loc == null) {
            AppLogger.log(getApplication(), "location", "未取得定位（权限或开关缺失），回退城市中心")
            _ui.update { it.copy(hasLocation = false, nearbyHint = "无法获取定位（可能未开启 GPS），已使用城市中心") }
            loadNearby()
            return@launchSafe
        }
        val (lat, lng) = loc
        val nearest = CityCenters.nearestCity(getApplication(), lat, lng)
        AppLogger.log(getApplication(), "location", "gps lat=$lat lng=$lng nearest=${nearest?.first ?: "-"}")
        if (nearest != null && nearest.first != _ui.value.cityId) {
            prefs.edit().putString("cityId", nearest.first).apply()
            _ui.update {
                it.copy(
                    cityId = nearest.first, query = "", search = null,
                    platforms = emptyList(), stopName = "", stopPhysicalId = "", stopNamesake = "",
                    nearby = emptyList(),
                )
            }
        }
        _ui.update { it.copy(hasLocation = true, nearbyHint = "", lastLat = lat, lastLng = lng) }
        loadNearby(lat, lng)
    }

    /** 拒绝定位时回退城市中心。 */
    fun useCityCenter() = launchSafe {
        AppLogger.log(getApplication(), "location", "用户未授权定位，回退城市中心")
        _ui.update { it.copy(hasLocation = false, nearbyHint = "未授权定位，已使用城市中心", lastLat = null, lastLng = null) }
        loadNearby()
    }

    /** 城市选择器需要时拉一次全量城市列表（双源合计约 747 城）。 */
    fun ensureCitiesLoaded() = launchSafe {
        if (_ui.value.fullCities.isNotEmpty()) return@launchSafe
        try {
            val all = repo.cities()
            AppLogger.log(getApplication(), "cities", "全量城市 ${all.size} 个")
            _ui.update { it.copy(fullCities = all) }
        } catch (e: Throwable) {
            fail(e)
        }
    }

    // ===== 路线规划 =====

    fun startPlanPick(target: Int) {
        _ui.update { it.copy(planPick = target, query = "", search = null) }
    }

    fun cancelPlanPick() {
        _ui.update { it.copy(planPick = -1, query = "", search = null) }
    }

    /** 从搜索结果（站点/POI）选定起点或终点，两端齐备后自动请求规划。 */
    fun pickPlanPlace(name: String, lat: Double, lng: Double, gcj: Boolean) {
        val target = _ui.value.planPick
        if (target != 0 && target != 1) return
        val place = PlanPlace(name, lat, lng, gcj)
        _ui.update {
            val next = if (target == 0) it.copy(planOrigin = place, planPick = -1)
            else it.copy(planDest = place, planPick = -1)
            next.copy(query = "", search = null)
        }
        requestPlan()
    }

    /** 起点用手机定位；无定位时尝试现场取一次，仍失败则提示手动选择。 */
    fun setPlanOriginHere() = launchSafe {
        var coords = _ui.value.lastLat?.let { lat -> _ui.value.lastLng?.let { lng -> lat to lng } }
        if (coords == null) {
            val loc = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                LocationHelper.current(getApplication())
            }
            if (loc == null) {
                _ui.update { it.copy(planHint = "无法获取定位，可搜索地名手动选择起点") }
                return@launchSafe
            }
            coords = loc.first to loc.second
            _ui.update { it.copy(hasLocation = true, lastLat = loc.first, lastLng = loc.second) }
        }
        val (la, ln) = coords
        _ui.update { it.copy(planOrigin = PlanPlace("我的位置", la, ln, gcj = false), planHint = "") }
        requestPlan()
    }

    fun swapPlanEnds() {
        _ui.update { it.copy(planOrigin = it.planDest, planDest = it.planOrigin) }
        requestPlan()
    }

    fun setPlanStrategy(strategy: Int) {
        _ui.update { it.copy(planStrategy = strategy) }
        requestPlan()
    }

    fun setPlanExcludeRail(value: Boolean) {
        _ui.update { it.copy(planExcludeRail = value) }
        requestPlan()
    }

    fun clearPlan() {
        _ui.update {
            it.copy(
                planOrigin = null, planDest = null, planResult = emptyList(),
                planNote = "", planHint = "", planPick = -1, planReal = emptyMap(), query = "", search = null,
            )
        }
    }

    /** 两端齐备即发起规划；失败弹错误条，不打扰既有结果。 */
    private fun requestPlan() {
        val st = _ui.value
        val origin = st.planOrigin ?: return
        val dest = st.planDest ?: return
        viewModelScope.launch {
            _ui.update { it.copy(planLoading = true, planResult = emptyList(), planNote = "", planReal = emptyMap()) }
            try {
                val r = repo.plan(st.cityId, origin, dest, st.planStrategy, st.planExcludeRail)
                AppLogger.log(
                    getApplication(), "plan",
                    "o=${origin.name} d=${dest.name} s=${st.planStrategy} rail=${st.planExcludeRail} plans=${r.plans.size} excluded=${r.excluded} src=${r.source}",
                )
                _ui.update {
                    it.copy(
                        planLoading = false,
                        planResult = r.plans,
                        planSource = r.source,
                        planNote = buildString {
                            if (r.excluded > 0) append("已按“不坐高铁”过滤 ${r.excluded} 个方案。")
                            append(r.note)
                        },
                    )
                }
                refreshPlanReal()
            } catch (e: Throwable) {
                AppLogger.log(getApplication(), "error", "规划失败: ${e.message}")
                _ui.update { it.copy(planLoading = false) }
                fail(e)
            }
        }
    }

    /** 拉取各方案首段的实时预告（仅掌上公交源方案带 realQuery），并发刷新。 */
    fun refreshPlanReal() {
        val st = _ui.value
        val targets = st.planResult.withIndex().filter { it.value.realQuery != null }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            val pairs = targets.mapNotNull { (idx, plan) ->
                val q = plan.realQuery ?: return@mapNotNull null
                async {
                    try {
                        val items = repo.planReal(st.cityId, q)
                        val text = items.firstOrNull()?.text?.takeIf { it.isNotBlank() }
                            ?: return@async null
                        idx to text
                    } catch (_: Throwable) {
                        // 单个方案实时失败不打扰整体
                        null
                    }
                }
            }.awaitAll().filterNotNull()
            if (pairs.isNotEmpty()) _ui.update { it.copy(planReal = pairs.toMap()) }
        }
    }

    private fun launchSafe(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: Throwable) {
                fail(e)
            }
        }
    }
}
