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
import androidx.compose.foundation.lazy.items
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
        }

        SectionTitle("候车站 · 点击切换") {
            Text("${detail.stations.size} 站", style = MaterialTheme.typography.labelSmall)
        }
        LazyRow(
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 12.dp),
        ) {
            items(detail.stations, key = { it.id }) { st ->
                FilterChip(
                    selected = st.order == target,
                    onClick = { vm.selectStation(st.order) },
                    label = { Text(st.name, style = MaterialTheme.typography.labelMedium) },
                )
            }
        }

        Box(Modifier.fillMaxWidth().weight(0.34f).padding(vertical = 8.dp)) {
            if (vm.ui.value.routeMode == 0) TrackView(detail, target) else TimelineView(detail, target)
        }

        SectionTitle("车队雷达 · ${detail.buses.size} 辆") {
            TextButton(onClick = vm::refresh) { Text("刷新") }
        }
        LazyColumn(Modifier.fillMaxSize().weight(0.66f)) {
            items(detail.buses, key = { it.id }) { bus ->
                BusRow(bus, now)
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
        items(detail.stations, key = { it.id }) { st: Station ->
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
