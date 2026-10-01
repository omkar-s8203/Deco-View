package com.decouvertes.decoviews.util

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import timber.log.Timber
import java.io.File
import java.io.OutputStream

/**
 * Saves captures into the shared gallery folders (Pictures/DecoView, Movies/DecoView) and
 * builds the query that finds them again.
 *
 * Android 10+ uses scoped MediaStore inserts (no permission). Android 9 has no
 * RELATIVE_PATH/IS_PENDING columns, so files are written to the public folder directly
 * (needs WRITE_EXTERNAL_STORAGE) and then indexed by the media scanner.
 */
object GalleryStore {

    private const val FOLDER = "DecoView"

    /** Writes a new gallery item with [write]. Returns true when it was saved. */
    fun save(
        context: Context,
        displayName: String,
        mimeType: String,
        isVideo: Boolean,
        write: (OutputStream) -> Boolean
    ): Boolean {
        val publicDir = if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveScoped(context, displayName, mimeType, isVideo, "$publicDir/$FOLDER", write)
        } else {
            saveLegacy(context, displayName, mimeType, publicDir, write)
        }
    }

    private fun saveScoped(
        context: Context,
        displayName: String,
        mimeType: String,
        isVideo: Boolean,
        relativePath: String,
        write: (OutputStream) -> Boolean
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val resolver = context.contentResolver
        val collection = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: run {
            Timber.e("Failed to create MediaStore entry for $displayName")
            return false
        }
        return try {
            val ok = resolver.openOutputStream(uri)?.use(write) ?: false
            if (!ok) throw IllegalStateException("Nothing written")
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } catch (e: Exception) {
            Timber.e(e, "Failed to save $displayName")
            resolver.delete(uri, null, null)
            false
        }
    }

    @Suppress("DEPRECATION") // Public directories are the only option before Android 10
    private fun saveLegacy(
        context: Context,
        displayName: String,
        mimeType: String,
        publicDir: String,
        write: (OutputStream) -> Boolean
    ): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            Timber.e("Storage permission not granted: can't save $displayName")
            return false
        }
        return try {
            val dir = File(Environment.getExternalStoragePublicDirectory(publicDir), FOLDER).apply { mkdirs() }
            val file = File(dir, displayName)
            val ok = file.outputStream().use(write)
            if (!ok) {
                file.delete()
                return false
            }
            MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf(mimeType), null)
            true
        } catch (e: Exception) {
            Timber.e(e, "Failed to save $displayName")
            false
        }
    }

    /** MediaStore selection + argument that matches this app's photos or videos. */
    @Suppress("DEPRECATION") // DATA is the only path column before Android 10
    fun selection(isVideo: Boolean): Pair<String, Array<String>> {
        val folder = (if (isVideo) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES) + "/$FOLDER"
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?" to arrayOf("%$folder%")
        } else {
            "${MediaStore.MediaColumns.DATA} LIKE ?" to arrayOf("%/$folder/%")
        }
    }
}
