package com.bustrackr.app.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Tram
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bustrackr.app.core.AppViewModel
import com.bustrackr.app.core.LocationHelper
import com.bustrackr.app.core.PlanPlace
import com.bustrackr.app.core.PlanSegment
import com.bustrackr.app.core.TransitPlan
import java.util.Locale

/**
 * 路线规划页：选起终点 → 公交+地铁方案列表。
 * 策略对应上游：推荐=0 时间短=3 步行少=2 换乘少=1；"不坐高铁"在内核按线路名过滤。
 */
@Composable
fun PlanScreen(vm: AppViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // 进入规划页同样需要定位（与附近页共享"只问一次"标记，避免反复弹窗）
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.any { it }) vm.useDeviceLocation()
    }
    LaunchedEffect(Unit) {
        if (!vm.locationAsked && !ui.hasLocation) {
            vm.locationAsked = true
            if (LocationHelper.hasPermission(context)) {
                vm.useDeviceLocation()
            } else {
                permissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    )
                )
            }
        }
    }

    // 有实时预告的方案（掌上公交源）每 30 秒自动刷新首段车辆预告
    LaunchedEffect(ui.planResult) {
        if (ui.planResult.any { it.realQuery != null }) {
            while (true) {
                kotlinx.coroutines.delay(30_000)
                vm.refreshPlanReal()
            }
        }
    }

    // 选点模式：搜索地名/站点后一键设为起点或终点
    if (ui.planPick >= 0) {
        PlanPlacePicker(vm)
        return
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item { PlaceCard(vm, ui.planOrigin, ui.planDest) }
        item { StrategyCard(vm) }
        if (ui.planHint.isNotBlank()) {
            item {
                Text(
                    ui.planHint,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
        when {
            ui.planLoading -> item { LoadingRow("正在规划公交方案…") }
            ui.planOrigin == null || ui.planDest == null ->
                item { EmptyHint("选择起点和终点，为你规划公交 · 地铁方案") }
            ui.planResult.isEmpty() -> item { EmptyHint("没有找到合适的公交方案") }
            else -> itemsIndexed(ui.planResult) { index, plan ->
                PlanCard(index, plan, ui.planReal[index], vm)
            }
        }
        if (ui.planNote.isNotBlank() && ui.planResult.isNotEmpty()) {
            item {
                Text(
                    ui.planNote,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/** 起终点选择卡：两行地点 + 交换 / 定位起点 / 清空。 */
@Composable
private fun PlaceCard(vm: AppViewModel, origin: PlanPlace?, dest: PlanPlace?) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            PlaceRow(
                label = "起点",
                name = origin?.name,
                onClick = { vm.startPlanPick(0) },
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 30.dp)
                    .height(1.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant)
            )
            PlaceRow(
                label = "终点",
                name = dest?.name,
                onClick = { vm.startPlanPick(1) },
            )
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = vm::setPlanOriginHere) {
                    Icon(Icons.Filled.MyLocation, contentDescription = null, Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("我的位置", style = MaterialTheme.typography.labelLarge)
                }
                TextButton(onClick = vm::swapPlanEnds) {
                    Icon(Icons.Filled.SwapVert, contentDescription = "交换起终点", Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("交换", style = MaterialTheme.typography.labelLarge)
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = vm::clearPlan) {
                    Icon(Icons.Filled.Close, contentDescription = "清空", Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("清空", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun PlaceRow(label: String, name: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.size(26.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    label.first().toString(),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(
            name ?: "点击选择$label",
            style = MaterialTheme.typography.bodyLarge,
            color = if (name != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 策略选择：推荐 / 时间短 / 步行少 / 换乘少 + 不坐高铁开关，始终"现在出发"。 */
@Composable
private fun StrategyCard(vm: AppViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // 展示顺序与小程序一致：时间短 / 步行少 / 换乘少，推荐作为默认
                listOf(0 to "推荐", 3 to "时间短", 2 to "步行少", 1 to "换乘少").forEach { (s, label) ->
                    FilterChip(
                        selected = ui.planStrategy == s,
                        onClick = { vm.setPlanStrategy(s) },
                        label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                    )
                }
            }
            // 掌上公交源为纯公交数据，"不坐高铁"无意义则隐藏
            if (ui.planSource != "mygolbs") {
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("不坐高铁", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "过滤含高铁 / 城际 / 市域铁路的方案",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = ui.planExcludeRail, onCheckedChange = { vm.setPlanExcludeRail(it) })
                }
            }
            Text(
                "现在出发 · 基于实时路况估算时间",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** 选点模式：搜索框 + 站点/地名列表，点击即设为起点或终点。 */
@Composable
private fun PlanPlacePicker(vm: AppViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val isOrigin = ui.planPick == 0

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = ui.query,
                onValueChange = vm::setQuery,
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                placeholder = {
                    Text(if (isOrigin) "输入起点地名或站名" else "输入终点地名或站名")
                },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 4.dp),
            )
            TextButton(
                onClick = vm::cancelPlanPick,
                modifier = Modifier.padding(end = 8.dp),
            ) { Text("取消") }
        }
        if (isOrigin && ui.hasLocation) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                shape = MaterialTheme.shapes.medium,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                onClick = vm::setPlanOriginHere,
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Filled.MyLocation,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text("使用我的当前位置", color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
        when {
            ui.query.isBlank() -> EmptyHint("输入关键字搜索地点，点击设为${if (isOrigin) "起点" else "终点"}")
            ui.searching -> LoadingRow()
            ui.search == null -> EmptyHint("没有找到相关地点")
            else -> {
                val result = ui.search!!
                val stations = result.stations.filter { it.lat != 0.0 || it.lng != 0.0 }
                if (stations.isEmpty() && result.pois.isEmpty()) {
                    EmptyHint("没有可设为${if (isOrigin) "起点" else "终点"}的地点，试试换个关键词")
                    return
                }
                LazyColumn(Modifier.fillMaxSize()) {
                    if (stations.isNotEmpty()) {
                        item { SectionTitle("公交站") }
                        itemsIndexed(stations.take(20)) { _, st ->
                            ResultCard(
                                title = st.name,
                                subtitle = "公交站 · 点击设为${if (isOrigin) "起点" else "终点"}",
                                onClick = { vm.pickPlanPlace(st.name, st.lat, st.lng, st.gcj) },
                            )
                        }
                    }
                    if (result.pois.isNotEmpty()) {
                        item { SectionTitle("地名地标") }
                        itemsIndexed(result.pois.take(15)) { _, poi ->
                            ResultCard(
                                title = poi.name,
                                subtitle = listOf(poi.district, poi.address)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · ")
                                    .ifBlank { "点击设为${if (isOrigin) "起点" else "终点"}" },
                                onClick = { vm.pickPlanPlace(poi.name, poi.lat, poi.lng, gcj = true) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 一个方案卡：总耗时 + 步行/换乘摘要，点开看分段明细。 */
@Composable
private fun PlanCard(index: Int, plan: TransitPlan, realText: String?, vm: AppViewModel) {
    var expanded by remember(plan) { mutableStateOf(index == 0) }
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        onClick = { expanded = !expanded },
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    plan.durationText.ifBlank { "${plan.duration / 60} 分钟" },
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                if (plan.tag.isNotBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            plan.tag,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    if (expanded) "收起 ▲" else "展开 ▼",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                buildString {
                    append("步行 ${fmtMeters(plan.walk)}")
                    append(" · 换乘 ${maxOf(plan.transfers - 1, 0)} 次")
                    if (plan.stationNum.isNotBlank()) append(" · 乘车 ${plan.stationNum}")
                    if (plan.distance > 0) append(" · 全程 ${fmtMeters(plan.distance)}")
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!realText.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        "首段 " + realText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
            if (expanded) {
                Spacer(Modifier.height(10.dp))
                plan.segments.forEachIndexed { i, seg ->
                    SegmentRow(seg, vm)
                    if (i < plan.segments.lastIndex) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 24.dp)
                                .height(1.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant)
                        )
                    }
                }
            }
        }
    }
}

/** 分段行：步行（含导航步骤）或乘车（点击进线路详情看实时车辆）。 */
@Composable
private fun SegmentRow(seg: PlanSegment, vm: AppViewModel) {
    if (seg.walk) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
            Icon(
                Icons.Filled.DirectionsWalk,
                contentDescription = "步行",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    buildString {
                        append("步行 ${fmtMeters(seg.distance)}")
                        if (seg.duration > 0) append(" · 约 ${seg.duration / 60} 分")
                        if (seg.to.isNotBlank()) append(" · 前往 ${seg.to}")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                seg.steps.take(4).forEach { step ->
                    Text(
                        step,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        return
    }
    val clickable = seg.lineId.isNotBlank()
    Row(
        Modifier.fillMaxWidth()
            .then(if (clickable) Modifier.clickable { vm.selectLine(seg.lineId) } else Modifier)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (seg.metro) Icons.Filled.Tram else Icons.Filled.DirectionsBus,
            contentDescription = if (seg.metro) "地铁" else "公交",
            tint = segColor(seg.color),
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(seg.name, style = MaterialTheme.typography.titleMedium)
                if (seg.metro) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "地铁",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (clickable) {
                    Spacer(Modifier.weight(1f))
                    Text(
                        "实时 ›",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Text(
                "${seg.from} → ${seg.to}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildString {
                    if (seg.viaStops > 0) append("乘坐 ${seg.viaStops} 站")
                    if (seg.duration > 0) append(" · 约 ${seg.duration / 60} 分")
                    if (seg.firstTime.isNotBlank()) append(" · 运营 ${seg.firstTime}-${seg.lastTime}")
                    if (seg.fare.isNotBlank()) append(" · ${seg.fare}")
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (seg.arrivalTip.isNotBlank()) {
                Text(
                    "首车 ${seg.arrivalTip}到上车站",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (seg.alts.isNotEmpty()) {
                Text(
                    "或乘：" + seg.alts.joinToString(" / "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 上游线路色 "r,g,b" → Color；无效值回退 App 主蓝。 */
private fun segColor(rgb: String): Color {
    val parts = rgb.split(",").mapNotNull { it.trim().toIntOrNull() }
    return if (parts.size == 3 && parts.all { it in 0..255 }) {
        Color(red = parts[0], green = parts[1], blue = parts[2])
    } else {
        Color(0xFF2563EB)
    }
}

private fun fmtMeters(m: Long): String = when {
    m <= 0 -> "0 m"
    m >= 1000 -> String.format(Locale.CHINESE, "%.1f km", m / 1000.0)
    else -> "$m m"
}
