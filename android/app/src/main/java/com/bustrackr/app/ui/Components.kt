package com.bustrackr.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bustrackr.app.core.Bus
import com.bustrackr.app.core.Eta
import com.bustrackr.app.core.Metro
import com.bustrackr.app.core.Notify
import com.bustrackr.app.core.Status

/** 全页只有这一处秒级 State，倒计时组件局部重组，列表不会整页重画。 */
val LocalNow = compositionLocalOf { System.currentTimeMillis() }

@Composable
fun SourceBadge(status: Status?) {
    val live = status?.isLive == true
    val label = when (status?.mode) {
        "live" -> "实时"
        "mock" -> "模拟"
        else -> "连接中"
    }
    val color = if (live) Color(0xFF10B981) else Color(0xFFF59E0B)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.height(28.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 10.dp)) {
            Spacer(
                Modifier.size(8.dp).background(color, RoundedCornerShape(4.dp))
            )
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
fun SectionTitle(text: String, trailing: @Composable (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium)
        trailing?.invoke()
    }
}

@Composable
fun LoadingRow(text: String = "正在读取…") {
    Row(
        Modifier.fillMaxWidth().padding(24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun EmptyHint(text: String) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("🚏", fontSize = 34.sp)
        Spacer(Modifier.height(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 到站倒计时：内部读取 LocalNow，每秒只重组本组件，不牵动页面其他部分。 */
@Composable
fun EtaText(eta: Eta?, size: Int = 15) {
    if (eta == null) {
        Text("--", fontSize = size.sp, color = MaterialTheme.colorScheme.outline)
        return
    }
    val now = LocalNow.current
    val remain = eta.arrivalTime - now
    val text = when {
        remain <= 0 -> "已到站"
        remain < 3_600_000 -> "${remain / 60_000}分${String.format("%02d", (remain / 1000) % 60)}秒"
        else -> eta.displayTime
    }
    val color = if (remain in 1..60_000) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Text(
        text,
        fontSize = size.sp,
        color = color,
        fontFamily = FontFamily.Monospace,
        maxLines = 1,
        overflow = TextOverflow.Clip,
    )
}

@Composable
fun MetroChips(metros: List<Metro>) {
    if (metros.isEmpty()) return
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        // 实时数据里地铁名可能重复，用下标做 key 避免 "Key was already used" 崩溃
        itemsIndexed(metros) { index, metro ->
            SuggestionChip(
                onClick = {},
                label = { Text(metro.lineNo.ifBlank { metro.name }, style = MaterialTheme.typography.labelSmall) },
            )
        }
    }
}

/**
 * 到站提醒铃铛：API 33+ 首次开启时申请通知权限，授权成功后再真正开启。
 */
@Composable
fun BellButton(active: Boolean, onToggle: () -> Unit) {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) onToggle() }
    IconButton(onClick = {
        if (!active && Build.VERSION.SDK_INT >= 33 && !Notify.hasPermission(context)) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onToggle()
        }
    }) {
        Icon(
            if (active) Icons.Filled.Notifications else Icons.Outlined.Notifications,
            contentDescription = if (active) "取消到站提醒" else "到站提醒",
            tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 车辆卡：内部读取 LocalNow，秒级刷新只重组本卡片。 */
@Composable
fun BusRow(bus: Bus, modifier: Modifier = Modifier) {
    val now = LocalNow.current
    val soon = bus.eta != null && bus.eta.arrivalTime - now in 1..120_000
    Card(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = if (soon) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(bus.licence.ifBlank { bus.id.takeLast(6) }, style = MaterialTheme.typography.titleMedium)
                Text(
                    buildString {
                        append("下一站 ${bus.nextStop.ifBlank { "—" }} · ${bus.speed.toInt()} km/h")
                        if (bus.stopsAway >= 1) append(" · 相距 ${bus.stopsAway} 站")
                        if (bus.capacity in 1..100) append(" · 满载率 ${bus.capacity}%")
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                EtaText(bus.eta, size = 17)
                Text(
                    if (bus.distance > 0) "距站 ${bus.distance} m" else "进站中",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
