package com.bustrackr.app.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bustrackr.app.core.AppLogger
import com.bustrackr.app.core.AppViewModel
import com.bustrackr.app.core.LocationHelper
import com.bustrackr.app.core.Platform
import com.bustrackr.app.core.StopBus
import com.bustrackr.app.core.StopLine

/** 附近页：顶部搜索框 + 附近站点列表。输入关键字后整页切换为搜索结果。 */
@Composable
fun NearbyScreen(vm: AppViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.any { it }) vm.useDeviceLocation() else vm.useCityCenter()
    }

    LaunchedEffect(Unit) {
        if (vm.locationAsked || ui.hasLocation) return@LaunchedEffect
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

    if (ui.query.isNotBlank()) {
        SearchResults(vm)
        return
    }

    LazyColumn(Modifier.fillMaxSize()) {
        item { SearchBar(vm) }
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "附近站点 · ${ui.nearby.size}",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { vm.useDeviceLocation() }) { Text(if (ui.hasLocation) "刷新定位" else "使用定位") }
            }
            if (ui.nearbyHint.isNotBlank()) {
                Text(
                    ui.nearbyHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        if (ui.nearby.isEmpty()) {
            item { EmptyHint("正在查找附近的候车站…") }
        }
        // 实时数据下 sId 可能重复，用下标做 key 防 Compose 崩溃
        itemsIndexed(ui.nearby) { _, stop ->
            // 最近一班车的预计到站时间（各线路车辆的最小值），无预测时不显示
            val soonest = stop.lines.asSequence()
                .flatMap { it.buses.asSequence() }
                .map { it.travelTime }
                .filter { it > 0 }
                .minOrNull()
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                onClick = { vm.openStop(stop.physicalId ?: stop.id, stop.namesakeId ?: "", stop.name) },
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stop.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        if (soonest != null) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    "最近班车 ${soonest / 60} 分",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        if (stop.distance > 0) {
                            Text("${stop.distance} m", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    MetroChips(stop.metros)
                    Spacer(Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(stop.lines.take(8)) { _, line ->
                            FilterChip(
                                selected = false,
                                onClick = { vm.selectLine(line.lineId) },
                                label = { Text(line.name, style = MaterialTheme.typography.labelMedium) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 站点详情覆盖层：多站台 + 每条线路的首末班 / 车辆信息，点线路看路线图。 */
@Composable
fun StopDetailScreen(vm: AppViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = vm::closeStop) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
            }
            Column(Modifier.weight(1f)) {
                Text(ui.stopName, style = MaterialTheme.typography.titleLarge)
                Text(
                    "${ui.platforms.size} 个站台",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (ui.busy) {
                CircularProgressIndicator(Modifier.padding(end = 16.dp).size(18.dp), strokeWidth = 2.dp)
            }
        }

        if (ui.platforms.isEmpty()) {
            if (ui.busy) LoadingRow() else EmptyHint("该站点暂无站台数据")
        }
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(ui.platforms) { _, platform ->
                PlatformCard(vm, platform)
            }
        }
    }
}

@Composable
private fun PlatformCard(vm: AppViewModel, platform: Platform) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(platform.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                // 上游 phyStnDetail 的 distance 常为异常大数（如 12534524），只显示合理值（站台间 <2km）
                if (platform.distance in 1..2000) {
                    Text("${platform.distance} m", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (platform.note.isNotBlank()) {
                Text(platform.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            MetroChips(platform.metros)
            Spacer(Modifier.height(6.dp))
            platform.lines.forEach { line -> StopLineCard(vm, line) }
        }
    }
}

/** 单条线路：方向、首末班、车辆信息、到站提醒铃铛；点击进入线路页看站点路线图。 */
@Composable
private fun StopLineCard(vm: AppViewModel, line: StopLine) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val reminderOn = ui.reminderLineId == line.lineId
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        onClick = { vm.selectLine(line.lineId) },
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(line.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text("路线图 ›", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                BellButton(
                    active = reminderOn,
                    onToggle = { vm.toggleReminder(line.lineId, ui.reminderStopName.ifBlank { ui.stopName }) },
                )
            }
            if (reminderOn) {
                Text(
                    "已设置：到站前 ${ui.reminderMinutes} 分钟弹通知提醒",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                "${line.startSn} → ${line.endSn}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                buildString {
                    append("首班 ${line.firstTime.ifBlank { "--" }} · 末班 ${line.lastTime.ifBlank { "--" }}")
                    if (line.price.isNotBlank() && line.price != "--") append(" · 票价 ${line.price}")
                    if (line.targetOrder > 0) append(" · 本站第 ${line.targetOrder} 站")
                    append(" · ${if (line.direction == 1) "返程方向" else "去程方向"}")
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (line.buses.isEmpty()) {
                Text(
                    "暂无车辆信息",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                )
            } else {
                line.buses.forEach { bus -> BusInfoRow(bus) }
            }
        }
    }
}

/** 车辆信息行：到站时间、距离、满载率。 */
@Composable
private fun BusInfoRow(bus: StopBus) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val min = bus.travelTime / 60
        val eta = when {
            // travelTime=0 且无距离：多为上游无预测数据，不能误报"即将到站"
            bus.travelTime <= 0 && bus.distance <= 0 -> "暂无到站预测"
            bus.travelTime <= 0 -> "即将到站"
            else -> "约 $min 分到站"
        }
        Text(
            eta,
            style = MaterialTheme.typography.labelLarge,
            color = if (bus.travelTime in 1..120) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            buildString {
                if (bus.distance > 0) append("距本站 ${bus.distance} m")
                if (bus.capacity in 1..100) {
                    if (isNotBlank()) append(" · ")
                    append("满载率 ${bus.capacity}%")
                }
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun AboutScreen(vm: AppViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var logCopied by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Spacer(Modifier.height(12.dp))
            Text("追客 BusTrackr", style = MaterialTheme.typography.headlineMedium)
            Text("Material 3 · Jetpack Compose · Rust", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(18.dp))
        }
        item {
            Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp)) {
                    Text("数据源：${ui.status?.mode ?: "连接中"}", style = MaterialTheme.typography.titleMedium)
                    Text(ui.status?.reason ?: "正在探测实时公交数据源（车来了 / 掌上公交）…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "接口已收录 ${ui.status?.cityCount ?: 0} 个城市（搜索页“全部城市”可查看）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("仅用模拟数据", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Switch(checked = ui.status?.forceMock == true, onCheckedChange = { vm.setForceMock(it) })
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        item {
            Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp)) {
                    Text("到站提醒", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "在站点详情点线路右侧 🔔 设置提醒，班车到站前自动弹系统通知。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(1, 2, 3, 5).forEach { m ->
                            FilterChip(
                                selected = ui.reminderMinutes == m,
                                onClick = { vm.setReminderMinutes(m) },
                                label = { Text("${m}分") },
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Text("提前", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (ui.reminderLineId != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "当前提醒：${ui.reminderStopName}（触发一次后自动取消）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        item {
            Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp)) {
                    Text("外观", style = MaterialTheme.typography.titleMedium)
                    Text("当前：${when (ui.theme) { "light" -> "浅色"; "dark" -> "深色"; else -> "跟随系统" }}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = vm::toggleTheme) { Text("切换主题") }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        item {
            Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp)) {
                    Text("日志", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "定位与接口调试日志，默认开启。保存在公共 Download 目录（文件管理器可直接取走）：",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        AppLogger.downloadDirHint(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("记录日志", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Switch(
                            checked = AppLogger.isEnabled(context),
                            onCheckedChange = {
                                AppLogger.setEnabled(context, it)
                                logCopied = false
                            },
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { logCopied = AppLogger.copyTodayToClipboard(context) }) {
                            Text("复制今日日志")
                        }
                        if (logCopied) {
                            Text(
                                "已复制到剪贴板",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        item {
            Text("构建信息", style = MaterialTheme.typography.titleMedium)
            Text("Rust 内核 v${vm.nativeVersion}", style = MaterialTheme.typography.bodyMedium)
            Text("签名：公开调试密钥（见 android/signing/README.md）", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(20.dp))
            Text("实时数据来自车来了与掌上公交公开接口，仅供学习与技术交流。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        }
    }
}
