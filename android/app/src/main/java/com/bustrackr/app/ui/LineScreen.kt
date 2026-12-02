package com.bustrackr.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bustrackr.app.core.AppViewModel
import com.bustrackr.app.core.LineDetail
import com.bustrackr.app.core.Station

@Composable
fun LineScreen(vm: AppViewModel, now: Long) {
    val detail = vm.ui.value.detail ?: return
    val target = vm.ui.value.targetOrder

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = vm::closeLine) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
            }
            Column(Modifier.weight(1f)) {
                Text(detail.line.name, style = MaterialTheme.typography.titleLarge)
                Text(
                    "${detail.line.startSn} → ${detail.line.endSn}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "首班 ${detail.line.firstTime.ifBlank { "--" }} · 末班 ${detail.line.lastTime.ifBlank { "--" }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (vm.ui.value.reverseId != null) {
                TextButton(onClick = vm::reverseLine) { Text("换向") }
            }
        }

        TabRow(selectedTabIndex = vm.ui.value.routeMode) {
            Tab(
                selected = vm.ui.value.routeMode == 0,
                onClick = { vm.setRouteMode(0) },
                text = { Text("全景轨道") },
            )
            Tab(
                selected = vm.ui.value.routeMode == 1,
                onClick = { vm.setRouteMode(1) },
                text = { Text("站点时间轴") },
            )
            Tab(
                selected = vm.ui.value.routeMode == 2,
                onClick = { vm.setRouteMode(2) },
                text = { Text("站点路线图") },
            )
        }

        SectionTitle("候车站 · 点击切换") {
            Text("${detail.stations.size} 站", style = MaterialTheme.typography.labelSmall)
        }
        LazyRow(
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 12.dp),
        ) {
            // 实时数据下 sId 可能为空或重复，用下标做 key 防 "Key was already used" 崩溃
            itemsIndexed(detail.stations) { _, st ->
                FilterChip(
                    selected = st.order == target,
                    onClick = { vm.selectStation(st.order) },
                    label = { Text(st.name, style = MaterialTheme.typography.labelMedium) },
                )
            }
        }

        Box(Modifier.fillMaxWidth().weight(0.34f).padding(vertical = 8.dp)) {
            when (vm.ui.value.routeMode) {
                0 -> TrackView(detail, target)
                1 -> TimelineView(detail, target)
                else -> RouteMapView(detail, vm.ui.value.routePoints, target)
            }
        }

        SectionTitle("车队雷达 · ${detail.buses.size} 辆") {
            TextButton(onClick = vm::refresh) { Text("刷新") }
        }
        LazyColumn(Modifier.fillMaxSize().weight(0.66f)) {
            // busId 在实时数据下可能为空/重复，用下标做 key 防 Compose 崩溃
            itemsIndexed(detail.buses) { index, bus ->
                BusRow(bus, now, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun TrackView(detail: LineDetail, target: Int) {
    val scroll = rememberScrollState()
    val count = detail.stations.size.coerceAtLeast(2)
    val width = (count * 88).dp
    val primary = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outline
    val secondary = MaterialTheme.colorScheme.secondary
    val surface = MaterialTheme.colorScheme.onSurface

    Box(Modifier.fillMaxWidth().horizontalScroll(scroll)) {
        Column(Modifier.width(width)) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(64.dp)) {
                val y = size.height * 0.7f
                val step = size.width / (count - 1).toFloat()
                drawLine(outline, Offset(0f, y), Offset(size.width, y), strokeWidth = 4f)
                detail.stations.forEachIndexed { i, st ->
                    val selected = st.order == target
                    drawCircle(
                        color = if (selected) primary else surface,
                        radius = if (selected) 11f else 6f,
                        center = Offset(step * i, y),
                    )
                }
                detail.buses.forEach { bus ->
                    val x = (bus.progress.toFloat() / (count - 1).toFloat() * size.width).coerceIn(0f, size.width)
                    drawCircle(secondary, radius = 8f, center = Offset(x, y - 18f))
                }
            }
            Row {
                detail.stations.forEach { st ->
                    Text(
                        st.name,
                        modifier = Modifier.width(88.dp),
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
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
                    else MaterialTheme.colorScheme.surfaceVariant,
                ),
                onClick = { /* 候车站切换在上方芯片区完成 */ },
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(26.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(13.dp))
                            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("${st.order}", style = MaterialTheme.typography.labelMedium, color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(st.name, style = MaterialTheme.typography.titleMedium)
                        if (st.metros.isNotEmpty()) {
                            Text("地铁 ${st.metros.joinToString("、") { it.lineNo }}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** 站点路线图：把车来了线路走向折线 + 站点 + 车辆投影到本地画布，无瓦片、无地图库。 */
@Composable
private fun RouteMapView(detail: LineDetail, points: List<com.bustrackr.app.core.RoutePoint>, target: Int) {
    if (points.isEmpty()) {
        EmptyHint("正在加载线路走向…")
        return
    }
    val primary = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.outline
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

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().weight(1f)) {
            val w = size.width
            val h = size.height
            val spanLat = (maxLat - minLat).coerceAtLeast(1e-5f)
            val spanLng = (maxLng - minLng).coerceAtLeast(1e-5f)
            // 等比投影，取较短边的缩放因子
            val scale = minOf(w / spanLng, h / spanLat)
            val offX = (w - spanLng * scale) / 2f
            val offY = (h - spanLat * scale) / 2f
            fun px(lat: Float, lng: Float): Offset =
                Offset(offX + (lng - minLng) * scale, offY + (maxLat - lat) * scale)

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
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp)).background(primary))
            Text(" 候选站  ", style = MaterialTheme.typography.labelSmall)
            Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp)).background(onSurface))
            Text(" 其他站  ", style = MaterialTheme.typography.labelSmall)
            Box(Modifier.size(10.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(5.dp)).background(secondary))
            Text(" 车辆", style = MaterialTheme.typography.labelSmall)
        }
    }
}
