package com.decouvertes.decoviews.logging

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * PRODUCTION LOGGING ENGINE
 * Unified logger for DecoView project.
 * Files stored in the app's external files dir (Telemetry/DecoView); writes happen on a
 * background thread so callers on the video/telemetry threads are never blocked.
 */
@Singleton
class ProductionLogger @Inject constructor(@ApplicationContext private val context: Context) {

    private val subDir = "Telemetry/DecoView"

    // Updated file names to match user's requested naming convention
    private val diagnosticLogFile = "DecoView_Diagnostic_Log.txt"
    private val crashLogFile = "DecoView_Crash_Report.txt"

    /**
     * Records Camera and High-Speed Serial events into the diagnostic log.
     */
    fun logCamera(message: String, error: Throwable? = null) {
        write(diagnosticLogFile, "[CAMERA_DEBUG] $message", error)
    }

    /**
     * Records Bluetooth and MAVLink Telemetry events into the diagnostic log.
     */
    fun logTelemetry(message: String, error: Throwable? = null) {
        write(diagnosticLogFile, "[MAVLINK_DEBUG] $message", error)
    }

    /**
     * Specialized crash logging for critical failures.
     */
    fun logCrash(message: String, error: Throwable) {
        write(crashLogFile, "[CRITICAL_CRASH] $message", error)
    }

    private fun write(fileName: String, message: String, error: Throwable?) {
        val errorDetails = error?.let { "\nSTACK TRACE:\n${it.stackTraceToString()}" } ?: ""
        AsyncLogWriter.append(context, subDir, fileName, "${AsyncLogWriter.timestamp()} | $message$errorDetails\n")
    }
}
