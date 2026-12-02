package com.bustrackr.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bustrackr.app.core.AppViewModel
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(vm: AppViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val now by produceState(initialValue = System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }

    CompositionLocalProvider(LocalNow provides now) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("追客 BusTrackr") },
                    actions = {
                        SourceBadge(ui.status)
                        TextButton(onClick = vm::toggleTheme) {
                            Text(if (ui.theme == "dark") "浅色" else "深色")
                        }
                    },
                )
            },
            bottomBar = if (ui.detail == null) {
                {
                    NavigationBar {
                        val items = listOf(
                            Icons.Filled.Search to "搜索",
                            Icons.Filled.Place to "附近",
                            Icons.Filled.List to "枢纽",
                            Icons.Filled.Settings to "关于",
                        )
                        items.forEachIndexed { index, (icon, label) ->
                            NavigationBarItem(
                                selected = ui.tab == index,
                                onClick = { vm.setTab(index) },
                                icon = { Icon(icon, contentDescription = label) },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            } else null,
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                when (ui.tab) {
                    0 -> SearchScreen(vm)
                    1 -> NearbyScreen(vm)
                    2 -> HubScreen(vm)
                    else -> AboutScreen(vm)
                }
                if (ui.detail != null) {
                    LineScreen(vm, now)
                }
                if (ui.error.isNotBlank()) {
                    Snackbar(
                        modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
                        action = { TextButton(onClick = vm::dismissError) { Text("关闭") } },
                    ) { Text(ui.error) }
                }
            }
        }
    }
}
