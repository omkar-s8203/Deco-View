package com.decouvertes.decoviews.logging

import android.content.Context
import android.os.Environment
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*

/**
 * Standard diagnostic logger that writes all significant app events to a text file.
 */
class FileLoggingTree(private val context: Context) : Timber.DebugTree() {

    private val logFileName = "DecoView_Diagnostic_Log.txt"
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())

    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        try {
            // FIX: Use getExternalFilesDir to avoid "Permission denied" on Android 10+
            val logDir = context.getExternalFilesDir("Logs") ?: return
            if (!logDir.exists()) logDir.mkdirs()

            val logFile = File(logDir, logFileName)
            val timestamp = dateFormat.format(Date())
            val priorityStr = when (priority) {
                2 -> "VERB"
                3 -> "DEBUG"
                4 -> "INFO"
                5 -> "WARN"
                6 -> "ERROR"
                7 -> "CRIT"
                else -> "UNKN"
            }

            var logLine = "$timestamp [$priorityStr] ${tag ?: "APP"}: $message\n"
            if (t != null) {
                logLine += "EXCEPTION: ${t.javaClass.simpleName}\n${t.stackTraceToString()}\n"
            }

            FileOutputStream(logFile, true).use { outputStream ->
                outputStream.write(logLine.toByteArray())
            }
        } catch (e: Exception) {
            // Fallback to standard Log if file write fails
            android.util.Log.e("FileLoggingTree", "Failed to write log to file", e)
        }
    }
}
