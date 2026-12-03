package com.bustrackr.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bustrackr.app.core.AppViewModel
import com.bustrackr.app.core.LineDetail
import com.bustrackr.app.core.Station

@Composable
fun LineScreen(vm: AppViewModel) {
    val uiState by vm.ui.collectAsStateWithLifecycle()
    val detail = uiState.detail ?: return
    val target = uiState.targetOrder
    val line = detail.line

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = vm::closeLine) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
            }
            Column(Modifier.weight(1f)) {
                Text(line.name, style = MaterialTheme.typography.titleLarge)
                Text(
                    "${line.startSn} → ${line.endSn}" + if (line.lineNo.isNotBlank() && line.lineNo != line.name) " · ${line.lineNo}" else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    buildString {
                        append("首班 ${line.firstTime} · 末班 ${line.lastTime}")
                        if (line.price.isNotBlank() && line.price != "--") append(" · 票价 ${line.price}")
                        if (line.stationsNum > 0) append(" · 共 ${line.stationsNum} 站")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                detail.reverse?.let { rev ->
                    Text(
                        "对向：${rev.startSn} → ${rev.endSn} · 首班 ${rev.firstTime} · 末班 ${rev.lastTime}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                        maxLines = 1,
                    )
                }
            }
            if (uiState.reverseId != null) {
                TextButton(vm::reverseLine, "换向")
            }
            // 到站提醒铃铛：作用于当前候车站
            BellButton(
                active = uiState.reminderLineId == line.id,
                onToggle = {
                    val stopName = detail.stations.firstOrNull { it.order == uiState.targetOrder }?.name ?: ""
                    vm.toggleReminder(line.id, stopName)
                },
            )
        }

        val mode = uiState.routeMode
        TabRow(selectedTabIndex = mode) {
            listOf("纵向轨道", "站点时间轴", "站点路线图", "时刻表").forEachIndexed { index, label ->
                Tab(selected = mode == index, onClick = { vm.setRouteMode(index) }, text = { Text(label) })
            }
        }

        SectionTitle("候车站 · 点击切换") {
            Text("${detail.stations.size} 站", style = MaterialTheme.typography.labelSmall)
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 12.dp),
        ) {
            // 实时数据下 sId 可能为空或重复，用下标做 key 防 "Key was already used" 崩溃
            itemsIndexed(detail.stations) { _, st ->
                FilterChip(
                    selected = st.order == target,
                    onClick = { vm.selectStation(st.order) },
                    label = { Text(st.name, style = MaterialTheme.typography.labelMedium, maxLines = 1) },
                )
            }
        }

        when (mode) {
            3 -> TimetableView(vm, Modifier.fillMaxWidth().weight(1f))
            2 -> RouteMapView(detail, uiState.routePoints, target, Modifier.fillMaxWidth().weight(1f))
            else -> {
                Box(Modifier.fillMaxWidth().weight(0.52f).padding(vertical = 8.dp)) {
                    if (mode == 0) TrackView(detail, target) else TimelineView(detail, target)
                }

                SectionTitle("车队雷达 · ${detail.buses.size} 辆") {
                    IconButton(onClick = { vm.refresh(silent = true) }, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Filled.Refresh, contentDescription = "刷新", modifier = Modifier.size(18.dp))
                    }
                }
                uiState.realtime?.let { rt ->
                    Text(
                        "数据源：${if (rt.realData) "上游实时定位" else "预测"}${if (rt.note.isNotBlank()) " · ${rt.note}" else ""}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                LazyColumn(Modifier.fillMaxSize().weight(0.48f)) {
                    // busId 在实时数据下可能为空/重复，用下标做 key 防 Compose 崩溃
                    itemsIndexed(detail.buses) { _, bus ->
                        BusRow(bus, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

/** 小号文字按钮，节省横向空间。 */
@Composable
private fun TextButton(onClick: () -> Unit, label: String) {
    androidx.compose.material3.TextButton(onClick = onClick) { Text(label) }
}

/** 时刻表视图：内核已规范化为"时段（间隔）：班次…"行。 */
@Composable
private fun TimetableView(vm: AppViewModel, modifier: Modifier = Modifier) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadTimetable() }

    if (ui.timetableLoading && ui.timetable == null) {
        LoadingRow("正在加载时刻表…")
        return
    }
    val tt = ui.timetable
    if (tt == null) {
        EmptyHint("上游暂无该线路的时刻表数据")
        return
    }
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Text(
            tt.title.ifBlank {
                when (tt.mode) {
                    "scheduled" -> "首站发车预测"
                    "interval" -> "间隔发车"
                    else -> "时刻表"
                }
            },
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        if (tt.rows.isEmpty()) {
            if (tt.note.isNotBlank()) {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Text(
                        tt.note,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            } else {
                EmptyHint("上游暂无具体班次数据")
            }
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(tt.rows) { _, row ->
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            // 首行"06:00 – 10:00（大于30分钟/班）"，次行班次列表
                            val lines = row.split("\n")
                            Text(
                                lines.firstOrNull() ?: "",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            if (lines.size > 1) {
                                Text(
                                    lines[1],
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (tt.tip.isNotBlank()) {
            Text(
                tt.tip,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        }
    }
}

/** 纵向轨道：站点自上而下排列，车辆圆点位于相邻两站之间。 */
@Composable
private fun TrackView(detail: LineDetail, target: Int) {
    val rowHeight = 52.dp
    val primary = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outlineVariant
    val secondary = MaterialTheme.colorScheme.secondary
    val surface = MaterialTheme.colorScheme.onSurface

    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        detail.stations.forEachIndexed { i, st ->
            val selected = st.order == target
            Row(Modifier.height(rowHeight), verticalAlignment = Alignment.CenterVertically) {
                Canvas(Modifier.width(24.dp).fillMaxHeight()) {
                    val cx = size.width / 2f
                    drawLine(outline, Offset(cx, 0f), Offset(cx, size.height), strokeWidth = 4f)
                    // 车辆：progress ∈ [i, i+1) 时画在本行轨道上，t 为向下一站的进度
                    detail.buses.forEach { bus ->
                        val p = bus.progress.toFloat()
                        if (p >= i && p < i + 1) {
                            val t = p - i
                            drawCircle(secondary, radius = 9f, Offset(cx, size.height / 2f + t * size.height))
                        }
                    }
                    drawCircle(
                        color = if (selected) primary else surface,
                        radius = if (selected) 11f else 6f,
                        center = Offset(cx, size.height / 2f),
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        st.name,
                        style = if (selected) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                        color = if (selected) primary else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                    val sub = when {
                        selected -> "当前候车站"
                        st.metros.isNotEmpty() -> "地铁 ${st.metros.joinToString("、") { it.lineNo }}"
                        else -> ""
                    }
                    if (sub.isNotBlank()) {
                        Text(
                            sub,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Text(
                    "${st.order}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun TimelineView(detail: LineDetail, target: Int) {
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        itemsIndexed(detail.stations) { _, st: Station ->
            val selected = st.order == target
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                onClick = { /* 候车站切换在上方芯片区完成 */ },
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(24.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("${st.order}", style = MaterialTheme.typography.labelMedium, color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(st.name, style = MaterialTheme.typography.titleSmall)
                        if (st.metros.isNotEmpty()) {
                            Text("地铁 ${st.metros.joinToString("、") { it.lineNo }}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** 站点路线图：把车来了线路走向折线 + 站点 + 车辆投影到本地画布，无瓦片、无地图库。
 *  支持双指缩放（1–10 倍）与单指拖动；站点带名称标注。 */
@Composable
private fun RouteMapView(
    detail: LineDetail,
    points: List<com.bustrackr.app.core.RoutePoint>,
    target: Int,
    modifier: Modifier = Modifier,
) {
    if (points.isEmpty()) {
        EmptyHint("正在加载线路走向…")
        return
    }
    val primary = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outlineVariant
    val secondary = MaterialTheme.colorScheme.secondary
    val onSurface = MaterialTheme.colorScheme.onSurface

    val lats = buildList {
        points.forEach { add(it.lat) }
        detail.stations.forEach { add(it.lat) }
    }
    val lngs = buildList {
        points.forEach { add(it.lng) }
        detail.stations.forEach { add(it.lng) }
    }
    val minLat = (lats.min() - 0.002).toFloat()
    val maxLat = (lats.max() + 0.002).toFloat()
    val minLng = (lngs.min() - 0.002).toFloat()
    val maxLng = (lngs.max() + 0.002).toFloat()

    // 缩放/平移状态：换线路（points 变化）时自动复位
    var scale by remember(points) { mutableFloatStateOf(1f) }
    var pan by remember(points) { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    // 站名标注画笔（随主题变化重建）
    val labelSize = with(LocalDensity.current) { 12.dp.toPx() }
    val labelPaint = remember(onSurface, labelSize) {
        android.graphics.Paint().apply {
            color = onSurface.toArgb()
            textSize = labelSize
            isAntiAlias = true
            textAlign = android.graphics.Paint.Align.LEFT
        }
    }

    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Canvas(
            Modifier.fillMaxWidth().weight(1f)
                .clipToBounds()
                .onSizeChanged { canvasSize = it }
                .pointerInput(Unit) {
                    detectTransformGestures { _, drag, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 10f)
                        // graphicsLayer 以画布中心为缩放原点：平移范围随之等比限幅
                        val half = (scale - 1f)
                        val maxX = canvasSize.width / 2f * half
                        val maxY = canvasSize.height / 2f * half
                        pan = Offset(
                            (pan.x + drag.x).coerceIn(-maxX, maxX),
                            (pan.y + drag.y).coerceIn(-maxY, maxY),
                        )
                    }
                }
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = pan.x
                    translationY = pan.y
                }
        ) {
            val w = size.width
            val h = size.height
            val spanLat = (maxLat - minLat).coerceAtLeast(1e-5f)
            val spanLng = (maxLng - minLng).coerceAtLeast(1e-5f)
            // 等比投影，取较短边的缩放因子
            val scaleFit = minOf(w / spanLng, h / spanLat)
            val offX = (w - spanLng * scaleFit) / 2f
            val offY = (h - spanLat * scaleFit) / 2f
            fun px(lat: Float, lng: Float): Offset =
                Offset(offX + (lng - minLng) * scaleFit, offY + (maxLat - lat) * scaleFit)

            // 走向折线
            val path = androidx.compose.ui.graphics.Path()
            points.forEachIndexed { i, p ->
                val o = px(p.lat.toFloat(), p.lng.toFloat())
                if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
            }
            drawPath(path, color = outline, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 5f))

            // 站点
            detail.stations.forEach { st ->
                val o = px(st.lat.toFloat(), st.lng.toFloat())
                drawCircle(
                    color = if (st.order == target) primary else onSurface,
                    radius = if (st.order == target) 11f else 6f,
                    center = o,
                )
            }

            // 站名标注（原生 canvas，随缩放图层同步放大）
            drawIntoCanvas { canvas ->
                detail.stations.forEach { st ->
                    val o = px(st.lat.toFloat(), st.lng.toFloat())
                    canvas.nativeCanvas.drawText(
                        st.name,
                        o.x + 12f,
                        o.y + labelSize / 3f,
                        labelPaint,
                    )
                }
            }

            // 车辆：接口不返回坐标，由 progress 在相邻站点间线性插值
            val stations = detail.stations
            if (stations.size >= 2) {
                detail.buses.forEach { bus ->
                    val p = bus.progress.toFloat().coerceIn(0f, (stations.size - 1).toFloat())
                    val i = p.toInt().coerceAtMost(stations.size - 2)
                    val t = p - i
                    val a = stations[i]
                    val b = stations[i + 1]
                    val la = a.lat + (b.lat - a.lat) * t
                    val ln = a.lng + (b.lng - a.lng) * t
                    drawCircle(color = secondary, radius = 8f, center = px(la.toFloat(), ln.toFloat()))
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp)).background(primary))
            Text(" 候选站  ", style = MaterialTheme.typography.labelSmall)
            Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp)).background(onSurface))
            Text(" 其他站  ", style = MaterialTheme.typography.labelSmall)
            Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp)).background(secondary))
            Text(" 车辆  ", style = MaterialTheme.typography.labelSmall)
            if (scale > 1.01f) {
                Text(
                    "复位",
                    style = MaterialTheme.typography.labelSmall,
                    color = primary,
                    modifier = Modifier.clickable { scale = 1f; pan = Offset.Zero },
                )
            }
        }
    }
}
