package com.decouvertes.decoviews.logging

import android.os.Environment
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*
import javax.inject.Inject
import javax.inject.Singleton

/**
 * PRODUCTION LOGGING ENGINE
 * Unified logger for DecoView project.
 * Files stored in internal app storage to ensure write access.
 */
@Singleton
class ProductionLogger @Inject constructor(@dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context) {
    private val logDir = File(context.getExternalFilesDir("Telemetry"), "DecoView")
    
    // Updated file names to match user's requested naming convention
    private val diagnosticLogFile = File(logDir, "DecoView_Diagnostic_Log.txt")
    private val crashLogFile = File(logDir, "DecoView_Crash_Report.txt")
    
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault())

    init {
        try {
            if (!logDir.exists()) {
                logDir.mkdirs()
            }
            Timber.i("PRODUCTION LOGGER: Initialized at ${logDir.absolutePath}")
        } catch (e: Exception) {
            Timber.e(e, "PRODUCTION LOGGER: Directory creation failed")
        }
    }

    /**
     * Records Camera and High-Speed Serial events into the diagnostic log.
     */
    @Synchronized
    fun logCamera(message: String, error: Throwable? = null) {
        writeToFile(diagnosticLogFile, "[CAMERA_DEBUG] $message", error)
    }

    /**
     * Records Bluetooth and MAVLink Telemetry events into the diagnostic log.
     */
    @Synchronized
    fun logTelemetry(message: String, error: Throwable? = null) {
        writeToFile(diagnosticLogFile, "[MAVLINK_DEBUG] $message", error)
    }

    /**
     * Specialized crash logging for critical failures.
     */
    @Synchronized
    fun logCrash(message: String, error: Throwable) {
        writeToFile(crashLogFile, "[CRITICAL_CRASH] $message", error)
    }

    private fun writeToFile(file: File, message: String, error: Throwable?) {
        try {
            val timestamp = dateFormat.format(Date())
            val errorDetails = error?.let { "\nSTACK TRACE:\n${it.stackTraceToString()}" } ?: ""
            val fullEntry = "$timestamp | $message$errorDetails\n"
            
            FileOutputStream(file, true).use { stream ->
                stream.write(fullEntry.toByteArray())
                stream.flush()
            }
        } catch (e: Exception) {
            Timber.e(e, "PRODUCTION LOGGER: Failed to write to ${file.name}")
        }
    }
}
