package com.bustrackr.app.core

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 文件日志，默认开启（关于页可关）。
 *
 * 双写策略：
 * - 权威副本：应用专属目录 Android/data/com.bustrackr.app/files/logs/（永远可写，无需权限）
 * - 用户副本：公共 Download/BusTrackr/ 目录——API 29+ 走 MediaStore（无需权限），
 *   API 26-28 直接写文件（需 WRITE_EXTERNAL_STORAGE）。方便用户在文件管理器里直接取走。
 *
 * 日志本身永不抛异常，任何失败静默降级到只写应用目录。
 */
object AppLogger {

    private const val PREF = "bustrackr"
    private const val KEY_ENABLED = "logEnabled"
    private const val SUB_DIR = "BusTrackr"

    /** 限制 Download 副本的重写频率，避免高频日志触发 MediaStore 压力。 */
    private var lastSyncMs = 0L
    private const val SYNC_INTERVAL_MS = 3_000L

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, value).apply()
        if (value) log(context, "logger", "日志已开启")
    }

    /** 权威日志目录（应用专属，永远可写）。 */
    fun dir(context: Context): File? =
        context.getExternalFilesDir("logs")

    /** Download 目录中的日志显示路径（尽力而为，仅供展示）。 */
    fun downloadDirHint(): String = "Download/$SUB_DIR/bustrackr-${today()}.log"

    @Synchronized
    fun log(context: Context, tag: String, msg: String) {
        if (!isEnabled(context)) return
        try {
            val dir = dir(context) ?: return
            if (!dir.exists()) dir.mkdirs()
            val day = today()
            val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            val file = File(dir, "bustrackr-$day.log")
            file.appendText("$time [$tag] $msg\n")
            syncToDownload(context, file, day)
        } catch (_: Exception) {
            // 日志本身不能引发崩溃
        }
    }

    fun todayFile(context: Context): File? {
        val f = File(dir(context) ?: return null, "bustrackr-${today()}.log")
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

    private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    /** 权威文件内容镜像到公共 Download 目录（节流）。 */
    private fun syncToDownload(context: Context, source: File, day: String) {
        val now = System.currentTimeMillis()
        if (now - lastSyncMs < SYNC_INTERVAL_MS) return
        lastSyncMs = now
        val content = try {
            source.readText()
        } catch (_: Exception) {
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            syncViaMediaStore(context, content, day)
        } else {
            syncViaFile(content, day)
        }
    }

    /** API 29+：MediaStore.Downloads，无需任何存储权限。 */
    private fun syncViaMediaStore(context: Context, content: String, day: String) {
        try {
            val name = "bustrackr-$day.log"
            val resolver = context.contentResolver
            val uri: Uri? = resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                arrayOf(name, "Download/$SUB_DIR/"),
                null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    Uri.withAppendedPath(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        c.getLong(0).toString(),
                    )
                } else null
            }
            if (uri != null) {
                resolver.openOutputStream(uri, "wt")?.use { os ->
                    os.write(content.toByteArray(Charsets.UTF_8))
                    os.flush()
                }
            } else {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/$SUB_DIR")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val newUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
                resolver.openOutputStream(newUri)?.use { os ->
                    os.write(content.toByteArray(Charsets.UTF_8))
                    os.flush()
                }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(newUri, values, null, null)
            }
        } catch (_: Exception) {
            // Download 副本失败不影响主日志
        }
    }

    /** API 26-28：直接写公共 Download（需要 WRITE_EXTERNAL_STORAGE 授权）。 */
    private fun syncViaFile(content: String, day: String) {
        try {
            val download = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val dir = File(download, SUB_DIR)
            if (!dir.exists()) dir.mkdirs()
            File(dir, "bustrackr-$day.log").writeText(content, Charsets.UTF_8)
        } catch (_: Exception) {
            // 未授权或存储不可用时静默跳过
        }
    }
}
