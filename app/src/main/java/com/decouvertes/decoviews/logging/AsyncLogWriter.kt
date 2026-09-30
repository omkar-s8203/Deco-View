package com.decouvertes.decoviews.logging

import android.annotation.SuppressLint
import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Appends log lines to files on one low-priority background thread, so logging never
 * blocks the thread that logs (UI, USB video or MAVLink). Files rotate at [MAX_FILE_BYTES]
 * (the previous file is kept as "<name>.1") so logs can't fill the device.
 */
@SuppressLint("LogNotTimber") // Must not log through Timber: the trees call into this writer
object AsyncLogWriter {

    private const val MAX_FILE_BYTES = 5L * 1024 * 1024

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "log-writer").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }

    private val dirs = ConcurrentHashMap<String, File>()

    /** Thread-safe timestamp formatter (SimpleDateFormat is not safe across threads). */
    private val timestampFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

    fun timestamp(): String = timestampFormat.format(LocalDateTime.now())

    /** Queues [text] to be appended to [fileName] in the app's external files dir [subDir]. */
    fun append(context: Context, subDir: String, fileName: String, text: String) {
        val appContext = context.applicationContext
        executor.execute {
            try {
                val dir = dirs.getOrPut(subDir) {
                    (appContext.getExternalFilesDir(subDir) ?: File(appContext.filesDir, subDir)).apply { mkdirs() }
                }
                val file = File(dir, fileName)
                if (file.length() > MAX_FILE_BYTES) {
                    val previous = File(dir, "$fileName.1")
                    previous.delete()
                    file.renameTo(previous)
                }
                FileOutputStream(file, true).use { it.write(text.toByteArray()) }
            } catch (e: Exception) {
                Log.e("AsyncLogWriter", "Failed to write $fileName", e)
            }
        }
    }
}
