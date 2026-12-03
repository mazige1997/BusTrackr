package com.bustrackr.app

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.bustrackr.app.core.AppLogger
import com.bustrackr.app.core.AppViewModel
import com.bustrackr.app.ui.App
import com.bustrackr.app.ui.BusTrackrTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLogger()
        setContent {
            val theme by vm.ui.collectAsStateWithLifecycle()
            BusTrackrTheme(theme.theme) {
                val owner = LocalLifecycleOwner.current
                LaunchedEffect(owner) {
                    owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        // 进入前台先立即刷新（从后台回来不用等 15 秒），之后静默定时轮询
                        vm.refresh(silent = true)
                        while (isActive) {
                            delay(15_000)
                            vm.refresh(silent = true)
                        }
                    }
                }
                App(vm)
            }
        }
    }

    /**
     * 任何未捕获异常（Compose 组合错误、线程回调等）都先写入日志文件再交给系统处理，
     * 这样闪退时 Download/BusTrackr 日志里会留下完整堆栈，便于远程定位。
     */
    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val stack = Log.getStackTraceString(throwable).take(8_000)
            AppLogger.log(this, "crash", "线程=${thread.name} 异常=${throwable.javaClass.name}\n$stack")
            previous?.uncaughtException(thread, throwable)
        }
    }
}
