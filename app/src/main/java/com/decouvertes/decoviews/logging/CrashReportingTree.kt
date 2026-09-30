package com.decouvertes.decoviews.logging

import android.content.Context
import android.os.Environment
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*

/**
 * A specialized Timber Tree that specifically targets CRITICAL and ERROR logs,
 * writing full stack traces to a dedicated crash report file.
 */
class CrashReportingTree(private val context: Context) : Timber.Tree() {

    private val reportFileName = "DecoView_Crash_Report.txt"
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())

    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        // Only log to this file if it's an Error (6) or Crash (7)
        if (priority < 6 && t == null) return

        try {
            // FIX: Use getExternalFilesDir to avoid "Permission denied" on Android 10+
            val logDir = context.getExternalFilesDir("Crashes") ?: return
            if (!logDir.exists()) logDir.mkdirs()

            val logFile = File(logDir, reportFileName)
            val timestamp = dateFormat.format(Date())
            
            val logHeader = "\n\n=== CRASH/ERROR REPORT [$timestamp] ===\n"
            val logBody = "TAG: ${tag ?: "UNKNOWN"}\nMESSAGE: $message\n"
            val stackTrace = t?.let { "EXCEPTION: ${it.javaClass.simpleName}\nSTACKTRACE:\n${it.stackTraceToString()}\n" } ?: "NO STACKTRACE AVAILABLE\n"
            
            val fullLog = logHeader + logBody + stackTrace

            FileOutputStream(logFile, true).use { out ->
                out.write(fullLog.toByteArray())
            }
        } catch (e: Exception) {
            android.util.Log.e("CrashReportingTree", "Failed to write crash report", e)
        }
    }
}
