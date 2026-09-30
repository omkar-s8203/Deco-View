package com.decouvertes.decoviews.logging

import android.content.Context
import timber.log.Timber

/**
 * A specialized Timber Tree that specifically targets CRITICAL and ERROR logs,
 * writing full stack traces to a dedicated crash report file (on a background thread).
 */
class CrashReportingTree(private val context: Context) : Timber.Tree() {

    private val reportFileName = "DecoView_Crash_Report.txt"

    override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
        // Only log to this file if it's an Error (6) or Crash (7)
        if (priority < 6 && t == null) return

        val logHeader = "\n\n=== CRASH/ERROR REPORT [${AsyncLogWriter.timestamp()}] ===\n"
        val logBody = "TAG: ${tag ?: "UNKNOWN"}\nMESSAGE: $message\n"
        val stackTrace = t?.let { "EXCEPTION: ${it.javaClass.simpleName}\nSTACKTRACE:\n${it.stackTraceToString()}\n" } ?: "NO STACKTRACE AVAILABLE\n"

        AsyncLogWriter.append(context, "Crashes", reportFileName, logHeader + logBody + stackTrace)
    }
}
