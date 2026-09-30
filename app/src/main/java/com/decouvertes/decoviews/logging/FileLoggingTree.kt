package com.decouvertes.decoviews.logging

import android.content.Context
import android.util.Log
import com.decouvertes.decoviews.BuildConfig
import timber.log.Timber

/**
 * Standard diagnostic logger that writes all significant app events to a text file.
 * Writing happens on a background thread (see [AsyncLogWriter]); release builds skip
 * verbose/debug lines.
 */
class FileLoggingTree(private val context: Context) : Timber.DebugTree() {

    private val logFileName = "DecoView_Diagnostic_Log.txt"

    override fun isLoggable(tag: String?, priority: Int): Boolean =
        BuildConfig.DEBUG || priority >= Log.INFO

    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        val priorityStr = when (priority) {
            2 -> "VERB"
            3 -> "DEBUG"
            4 -> "INFO"
            5 -> "WARN"
            6 -> "ERROR"
            7 -> "CRIT"
            else -> "UNKN"
        }

        var logLine = "${AsyncLogWriter.timestamp()} [$priorityStr] ${tag ?: "APP"}: $message\n"
        if (t != null) {
            logLine += "EXCEPTION: ${t.javaClass.simpleName}\n${t.stackTraceToString()}\n"
        }
        AsyncLogWriter.append(context, "Logs", logFileName, logLine)
    }
}
