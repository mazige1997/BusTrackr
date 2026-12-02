package com.bustrackr.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.activity.compose.setContent
import com.bustrackr.app.core.AppViewModel
import com.bustrackr.app.ui.App
import com.bustrackr.app.ui.BusTrackrTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val theme by vm.ui.collectAsStateWithLifecycle()
            BusTrackrTheme(theme.theme) {
                val owner = LocalLifecycleOwner.current
                LaunchedEffect(owner) {
                    owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        while (isActive) {
                            delay(15_000)
                            vm.refresh()
                        }
                    }
                }
                App(vm)
            }
        }
    }
}
