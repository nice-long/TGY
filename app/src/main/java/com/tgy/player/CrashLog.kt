package com.tgy.player

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import java.io.File
import java.util.Date

/** Lưu lỗi làm app dừng để lần mở sau xem và sao chép. */
object CrashLog {
    private fun file(c: Context) = File(c.filesDir, "crash.txt")

    fun install(c: Context) {
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { file(c).writeText("${Date()} [${t.name}]\n${e.stackTraceToString().take(6000)}") }
            old?.uncaughtException(t, e)
        }
    }

    /** Hệ thống tắt app (thiếu RAM, treo, lỗi native) thì không có stack trace. */
    private fun systemExit(c: Context): String {
        if (Build.VERSION.SDK_INT < 30) return ""
        val info = c.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(c.packageName, 0, 1).firstOrNull() ?: return ""
        val why = when (info.reason) {
            ApplicationExitInfo.REASON_LOW_MEMORY -> "Thiếu RAM"
            ApplicationExitInfo.REASON_ANR -> "App bị treo (ANR)"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "Lỗi native"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Dùng quá nhiều tài nguyên"
            ApplicationExitInfo.REASON_SIGNALED -> "Bị hệ thống buộc tắt"
            else -> return ""
        }
        val prefs = c.getSharedPreferences("tgy_crash", Context.MODE_PRIVATE)
        if (prefs.getLong("seen", 0L) == info.timestamp) return ""
        prefs.edit().putLong("seen", info.timestamp).apply()
        return "${Date(info.timestamp)}: $why. ${info.description.orEmpty()}"
    }

    fun showLast(a: Activity) {
        val f = file(a)
        val text = runCatching { if (f.exists()) f.readText() else systemExit(a) }.getOrDefault("")
        if (text.isBlank()) return
        f.delete()
        AlertDialog.Builder(a)
            .setTitle("Lần trước app bị dừng")
            .setMessage(text.take(1500))
            .setPositiveButton("Sao chép") { _, _ ->
                a.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("TGY crash", text))
            }
            .setNegativeButton("Đóng", null)
            .show()
    }
}
