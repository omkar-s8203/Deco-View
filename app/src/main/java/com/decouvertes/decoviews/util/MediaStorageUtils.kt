package com.decouvertes.decoviews.util

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Environment
import android.provider.MediaStore
import timber.log.Timber

object MediaStorageUtils {
    /** Saves [bitmap] to Pictures/DecoView. Returns true on success. */
    fun savePhotoToGallery(context: Context, bitmap: Bitmap): Boolean {
        val filename = "DecoView_IMG_${System.currentTimeMillis()}.jpg"
        
        try {
            // Safe copy to avoid hardware bitmap or recycled bitmap issues
            val config = if (bitmap.config == Bitmap.Config.HARDWARE) Bitmap.Config.ARGB_8888 else (bitmap.config ?: Bitmap.Config.ARGB_8888)
            val softwareBitmap = bitmap.copy(config, true)

            if (softwareBitmap == null) {
                Timber.e("Failed to copy bitmap for saving.")
                return false
            }
            Watermark.applyTo(context, softwareBitmap)

            val contentValues = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, filename)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                // FIX: Android MediaStore does NOT allow 'Download' for Images. Must use 'Pictures' or 'DCIM'.
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/DecoView")
            }

            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)

            var saved = false
            if (uri != null) {
                resolver.openOutputStream(uri)?.use { out ->
                    saved = softwareBitmap.compress(Bitmap.CompressFormat.JPEG, 100, out)
                    Timber.i("Photo successfully saved to: Pictures/DecoView/$filename")
                }
            } else {
                Timber.e("Failed to create MediaStore entry for photo.")
            }
            
            softwareBitmap.recycle()
            return saved
        } catch (e: Exception) {
            Timber.e(e, "CRITICAL ERROR: Failed to write photo file.")
            return false
        }
    }
}
