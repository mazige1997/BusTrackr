package com.bustrackr.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
    // 唯一的秒级时钟：只驱动读取 LocalNow 的最小组合（ETA 文本/车辆卡），页面其余部分不被每秒重组
    val now by produceState(initialValue = System.currentTimeMillis()) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }

    CompositionLocalProvider(LocalNow provides now) {
        // 系统返回键：线路详情 → 站点详情 → 选点模式 → 底部标签逐级返回，避免直接退出应用
        BackHandler(
            enabled = ui.detail != null || ui.stopName.isNotBlank() || ui.planPick >= 0 || ui.tab != 0,
        ) {
            when {
                ui.detail != null -> vm.closeLine()
                ui.stopName.isNotBlank() -> vm.closeStop()
                ui.planPick >= 0 -> vm.cancelPlanPick()
                else -> vm.setTab(0)
            }
        }
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("追客 BusTrackr", style = MaterialTheme.typography.titleLarge)
                            Text(
                                if (ui.status?.isLive == true) "实时公交 · 数据同步中" else "实时公交",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                    ),
                    actions = {
                        SourceBadge(ui.status)
                        IconButton(onClick = vm::toggleTheme) {
                            Icon(
                                if (ui.theme == "dark") Icons.Filled.LightMode else Icons.Filled.DarkMode,
                                contentDescription = if (ui.theme == "dark") "切换浅色主题" else "切换深色主题",
                            )
                        }
                    },
                )
            },
            bottomBar = {
                // 有覆盖层（站点详情 / 线路详情）时隐藏底栏
                if (ui.stopName.isBlank() && ui.detail == null) {
                    NavigationBar {
                        val items = listOf(
                            Icons.Filled.NearMe to "附近",
                            Icons.Filled.AltRoute to "规划",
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
            },
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                when (ui.tab) {
                    0 -> NearbyScreen(vm)
                    1 -> PlanScreen(vm)
                    else -> AboutScreen(vm)
                }
                // 站点详情覆盖层：右侧滑入（closing 期间保留画面播退出动画）
                AnimatedVisibility(
                    visible = ui.stopName.isNotBlank() && ui.detail == null && !ui.stopClosing,
                    enter = slideInHorizontally { it } + fadeIn(),
                    exit = slideOutHorizontally { it } + fadeOut(),
                ) {
                    Box(Modifier.fillMaxSize()) { StopDetailScreen(vm) }
                }
                // 线路详情覆盖层：右侧滑入
                AnimatedVisibility(
                    visible = ui.detail != null && !ui.lineClosing,
                    enter = slideInHorizontally { it } + fadeIn(),
                    exit = slideOutHorizontally { it } + fadeOut(),
                ) {
                    Box(Modifier.fillMaxSize()) { LineScreen(vm) }
                }
                // 错误提示：底部淡入，不遮内容
                AnimatedVisibility(
                    visible = ui.error.isNotBlank(),
                    enter = slideInVertically { it / 2 } + fadeIn(),
                    exit = slideOutVertically { it / 2 } + fadeOut(),
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    Snackbar(
                        modifier = Modifier.padding(12.dp),
                        action = { TextButton(onClick = vm::dismissError) { Text("关闭") } },
                    ) { Text(ui.error) }
                }
            }
        }
    }
}
