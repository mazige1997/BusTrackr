package com.bustrackr.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bustrackr.app.R
import com.bustrackr.app.core.AppViewModel
import com.bustrackr.app.core.City
import com.bustrackr.app.core.LineGroup

/** 搜索框 + 城市切换（嵌入附近页顶部）。 */
@Composable
fun SearchBar(vm: AppViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val cities = ui.status?.cities.orEmpty()
    var showCityPicker by remember { mutableStateOf(false) }

    TextField(
        value = ui.query,
        onValueChange = vm::setQuery,
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        placeholder = { Text(stringResource(R.string.search_hint)) },
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    )
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(horizontal = 12.dp),
    ) {
        itemsIndexed(cities) { _, city ->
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
}

/** 搜索结果列表（线路 / 站点 / 地名），自带 LazyColumn，勿嵌套。 */
@Composable
fun SearchResults(vm: AppViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    when {
        ui.searching -> LoadingRow()
        ui.search == null -> EmptyHint("没有找到相关线路或站点")
        else -> {
            val result = ui.search!!
            if (result.lines.isEmpty() && result.stations.isEmpty() && result.pois.isEmpty()) {
                EmptyHint("没有找到相关线路或站点")
                return
            }
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                if (result.lines.isNotEmpty()) {
                    item { SectionTitle("线路 · ${result.lines.size}") }
                    itemsIndexed(result.lines) { _, line ->
                        LineCard(line, vm::selectLine)
                    }
                }
                if (result.stations.isNotEmpty()) {
                    item { SectionTitle("站点 · ${result.stations.size}") }
                    itemsIndexed(result.stations.take(20)) { _, st ->
                        ResultCard(
                            title = st.name,
                            subtitle = "站点 · 点击查看途经线路",
                            onClick = { vm.openStop(st.physicalId ?: st.id, "", st.name) },
                        )
                    }
                }
                if (result.pois.isNotEmpty()) {
                    item { SectionTitle("地名") }
                    itemsIndexed(result.pois.take(10)) { _, poi ->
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

/** 全量城市选择：支持城市名/拼音过滤，双源合计约 747 城。 */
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
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    if (fullCities.isEmpty()) {
                        item { Text("正在加载城市列表…", style = MaterialTheme.typography.bodyMedium) }
                    }
                    itemsIndexed(shown) { _, city ->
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
private fun LineCard(line: LineGroup, onClick: (String) -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        onClick = { onClick(line.lineId) },
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            // 线路号徽章
            val badgeNo = line.lineNo.ifBlank { line.name }
            if (badgeNo.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        badgeNo.take(6),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(line.name.ifBlank { line.lineNo }, style = MaterialTheme.typography.titleMedium)
                Text(
                    "${line.startSn} → ${line.endSn}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            if (line.isSubway) {
                Text("地铁", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            } else if (line.directions.size > 1) {
                Text("双向", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
private fun ResultCard(title: String, subtitle: String, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        onClick = onClick,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
