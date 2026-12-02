package com.bustrackr.app.core

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 轻量文件日志，默认开启（关于页可关）。
 * 写入 app 专属外部目录：Android/data/com.bustrackr.app/files/logs/，
 * 无需存储权限，卸载即清理；用户可用文件管理器直接取走。
 */
object AppLogger {

    private const val PREF = "bustrackr"
    private const val KEY_ENABLED = "logEnabled"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, value).apply()
        if (value) log(context, "logger", "日志已开启")
    }

    fun dir(context: Context): File? =
        context.getExternalFilesDir("logs")

    @Synchronized
    fun log(context: Context, tag: String, msg: String) {
        if (!isEnabled(context)) return
        try {
            val dir = dir(context) ?: return
            if (!dir.exists()) dir.mkdirs()
            val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            File(dir, "bustrackr-$day.log").appendText("$time [$tag] $msg\n")
        } catch (_: Exception) {
            // 日志本身不能引发崩溃
        }
    }

    fun todayFile(context: Context): File? {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val f = File(dir(context) ?: return null, "bustrackr-$day.log")
        return if (f.exists()) f else null
    }

    /** 把当天日志复制到剪贴板，便于用户直接粘贴给我调试。 */
    fun copyTodayToClipboard(context: Context): Boolean {
        val text = try {
            todayFile(context)?.readText().orEmpty()
        } catch (_: Exception) {
            ""
        }
        if (text.isBlank()) return false
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        cm.setPrimaryClip(ClipData.newPlainText("BusTrackr log", text))
        return true
    }
}
