package com.bustrackr.app.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import com.bustrackr.app.core.StopLine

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

    LazyColumn(Modifier.fillMaxSize()) {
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
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                onClick = { vm.openStop(stop.physicalId ?: stop.id, stop.namesakeId ?: "", stop.name) },
            ) {
                Column(Modifier.padding(14.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stop.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Text("${stop.distance} m", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

@Composable
fun HubScreen(vm: AppViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    LazyColumn(Modifier.fillMaxSize()) {
        if (ui.stopName.isNotBlank()) {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("枢纽 · ${ui.stopName}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.openStop("", "", "") }) { Text("返回") }
                }
            }
            if (ui.platforms.isEmpty()) {
                item { EmptyHint("该站点暂无多站台数据") }
            }
            itemsIndexed(ui.platforms) { _, platform ->
                PlatformCard(platform)
            }
        } else {
            item { SectionTitle("多站台枢纽 · ${ui.hubs.size}") }
            itemsIndexed(ui.hubs) { _, hub ->
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    onClick = { vm.openStop(hub.physicalId, "", hub.name) },
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(hub.name, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlatformCard(platform: Platform) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(platform.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text("${platform.distance} m", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (platform.note.isNotBlank()) {
                Text(platform.note, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            MetroChips(platform.metros)
            Spacer(Modifier.height(6.dp))
            platform.lines.forEach { line -> LineRow(line) }
        }
    }
}

@Composable
private fun LineRow(line: StopLine) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(line.name, style = MaterialTheme.typography.titleMedium)
            Text("${line.startSn} → ${line.endSn}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val next = line.buses.filter { it.travelTime > 0 }.minByOrNull { it.travelTime }
        Text(
            next?.let { "${it.travelTime / 60}分" } ?: "暂无车",
            style = MaterialTheme.typography.labelMedium,
            color = if (next != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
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
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp)) {
                    Text("数据源：${ui.status?.mode ?: "连接中"}", style = MaterialTheme.typography.titleMedium)
                    Text(ui.status?.reason ?: "正在探测车来了接口…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp)) {
                    Text("外观", style = MaterialTheme.typography.titleMedium)
                    Text("当前：${when (ui.theme) { "light" -> "浅色"; "dark" -> "深色"; else -> "跟随系统" }}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = vm::toggleTheme) { Text("切换主题") }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        item {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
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
            Text("实时数据来自车来了公开接口，仅供学习与技术交流。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
        }
    }
}
