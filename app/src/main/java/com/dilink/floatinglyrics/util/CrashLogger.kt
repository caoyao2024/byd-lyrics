package com.dilink.floatinglyrics.util

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lightweight uncaught exception recorder that persists the latest crash stack trace
 * into app-private storage so users can view and copy it from the diagnostics dialog.
 */
object CrashLogger {
    private const val CRASH_FILE = "last_crash.txt"

    fun install(context: Context) {
        val appCtx = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val content = buildString {
                    appendLine("时间：$ts | 线程：${thread.name}")
                    appendLine("设备：${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}/API ${Build.VERSION.SDK_INT})")
                    append(sw.toString().take(4000))
                }
                File(appCtx.filesDir, CRASH_FILE).writeText(content)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun readLastCrash(context: Context): String? {
        return runCatching {
            val file = File(context.applicationContext.filesDir, CRASH_FILE)
            if (file.exists() && file.length() > 0L) file.readText() else null
        }.getOrNull()
    }
}
