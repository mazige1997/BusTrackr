package com.bustrackr.app.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Kotlin 与 Rust 内核的唯一接口：全部数据逻辑都在 libbustrackr_core.so 里。 */
object RustBridge {
    private val loaded = try {
        System.loadLibrary("bustrackr_core")
        true
    } catch (t: Throwable) {
        false
    }

    private external fun nativeDispatch(path: String, query: String): String
    private external fun nativeVersion(): String

    val version: String
        get() = if (loaded) nativeVersion() else "native-unavailable"

    suspend fun call(path: String, query: String = ""): JSONObject = withContext(Dispatchers.IO) {
        if (!loaded) {
            JSONObject().put("error", "原生内核未加载，请先执行 cargo ndk 构建")
        } else {
            JSONObject(nativeDispatch(path, query))
        }
    }
}
