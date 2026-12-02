package com.bustrackr.app.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bustrackr.app.R
import com.bustrackr.app.core.AppViewModel
import com.bustrackr.app.core.LineGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search

@Composable
fun SearchScreen(vm: AppViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val cities = ui.status?.cities.orEmpty()

    Column(Modifier.fillMaxSize()) {
        TextField(
            value = ui.query,
            onValueChange = vm::setQuery,
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            placeholder = { Text(stringResource(R.string.search_hint)) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 12.dp),
        ) {
            items(cities, key = { it.id }) { city ->
                FilterChip(
                    selected = city.id == ui.cityId,
                    onClick = { vm.setCity(city.id) },
                    label = { Text(city.name, style = MaterialTheme.typography.labelMedium) },
                )
            }
        }
        Spacer(Modifier.height(4.dp))

        when {
            ui.searching -> LoadingRow()
            ui.query.isBlank() -> QuickStart(ui.cityId, vm::setQuery)
            ui.search == null -> EmptyHint("没有找到相关线路或站点")
            else -> {
                val result = ui.search!!
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    if (result.lines.isNotEmpty()) {
                        item { SectionTitle("线路 · ${result.lines.size}") }
                        items(result.lines, key = { it.lineNo + it.lineId }) { line ->
                            LineCard(line, vm::selectLine)
                        }
                    }
                    if (result.stations.isNotEmpty()) {
                        item { SectionTitle("站点 · ${result.stations.size}") }
                        items(result.stations.take(20), key = { it.id }) { st ->
                            ResultCard(
                                title = st.name,
                                subtitle = "站点 · 点击查看途经线路",
                                onClick = { vm.openStop(st.physicalId ?: st.id, st.name) },
                            )
                        }
                    }
                    if (result.pois.isNotEmpty()) {
                        item { SectionTitle("地名") }
                        items(result.pois.take(10), key = { it.name + it.address }) { poi ->
                            ResultCard(
                                title = poi.name,
                                subtitle = listOf(poi.district, poi.address).filter { it.isNotBlank() }.joinToString(" · "),
                                onClick = { vm.setQuery(poi.name) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickStart(cityId: String, onQuery: (String) -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        SectionTitle("试试这些")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val words = if (cityId == "034") listOf("71", "rmgc", "人民广场", "静安寺") else listOf("1路", "广场", "火车站", "rmgc")
            items(words, key = { it }) { word ->
                SuggestionChip(onClick = { onQuery(word) }, label = { Text(word) })
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(
            "支持汉字、拼音首字母与线路号搜索。\n点击站点可查看多物理站台与地铁换乘。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LineCard(line: LineGroup, onClick: (String) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        onClick = { onClick(line.lineId) },
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(line.name.ifBlank { line.lineNo }, style = MaterialTheme.typography.titleLarge)
                Text(
                    "${line.startSn} → ${line.endSn}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            if (line.directions.size > 1) {
                Text("双向", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun ResultCard(title: String, subtitle: String, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        onClick = onClick,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
