package com.bustrackr.app.ui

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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bustrackr.app.core.Bus
import com.bustrackr.app.core.Eta
import com.bustrackr.app.core.Metro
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
    val color = if (live) Color(0xFF3DDC97) else Color(0xFFFFB454)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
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
        Modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("∅", fontSize = 32.sp, color = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(8.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun EtaText(eta: Eta?, now: Long, size: Int = 15) {
    if (eta == null) {
        Text("--", fontSize = size.sp, color = MaterialTheme.colorScheme.outline)
        return
    }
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

@Composable
fun BusRow(bus: Bus, now: Long, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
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
                EtaText(bus.eta, now)
                Text(
                    if (bus.distance > 0) "距站 ${bus.distance} m" else "进站中",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
