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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bustrackr.app.R
import com.bustrackr.app.core.AppViewModel
import com.bustrackr.app.core.City
import com.bustrackr.app.core.LineGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search

@Composable
fun SearchScreen(vm: AppViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val cities = ui.status?.cities.orEmpty()
    var showCityPicker by remember { mutableStateOf(false) }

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
            item {
                FilterChip(
                    selected = cities.none { it.id == ui.cityId },
                    onClick = { showCityPicker = true },
                    label = {
                        Text(
                            if (cities.none { it.id == ui.cityId }) "当前城市" else "全部城市",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    },
                )
            }
        }
        Spacer(Modifier.height(4.dp))

        if (showCityPicker) {
            CityPickerDialog(
                currentId = ui.cityId,
                fullCities = ui.fullCities,
                onDismiss = { showCityPicker = false },
                onSelect = {
                    showCityPicker = false
                    vm.setCity(it)
                },
                onOpen = vm::ensureCitiesLoaded,
            )
        }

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

/** 全量城市选择：支持城市名/拼音过滤，覆盖车来了全部 493 城。 */
@Composable
private fun CityPickerDialog(
    currentId: String,
    fullCities: List<City>,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
    onOpen: () -> Unit,
) {
    var filter by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
        title = { Text("选择城市（${fullCities.size}）") },
        text = {
            Column {
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    singleLine = true,
                    placeholder = { Text("输入城市名或拼音，如：黄冈 / huanggang") },
                    modifier = Modifier.fillMaxWidth(),
                )
                LaunchedEffect(Unit) { onOpen() }
                val shown = remember(fullCities, filter) {
                    if (filter.isBlank()) fullCities
                    else {
                        val q = filter.trim().lowercase()
                        fullCities.filter { it.name.contains(q) || it.pinyin.lowercase().startsWith(q) || it.pinyin.lowercase().contains(q) }
                    }
                }
                LazyColumn(Modifier.fillMaxWidth().height(420.dp)) {
                    if (fullCities.isEmpty()) {
                        item { Text("正在加载城市列表…", style = MaterialTheme.typography.bodyMedium) }
                    }
                    items(shown, key = { it.id }) { city ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(city.id) }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                city.name,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (city.id == currentId) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                city.pinyin,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
    )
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
