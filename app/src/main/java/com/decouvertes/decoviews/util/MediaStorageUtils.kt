package com.decouvertes.decoviews.util

import android.content.Context
import android.graphics.Bitmap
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

            val saved = GalleryStore.save(context, filename, "image/jpeg", isVideo = false) { out ->
                softwareBitmap.compress(Bitmap.CompressFormat.JPEG, 100, out)
            }
            if (saved) Timber.i("Photo successfully saved to: Pictures/DecoView/$filename")

            softwareBitmap.recycle()
            return saved
        } catch (e: Exception) {
            Timber.e(e, "CRITICAL ERROR: Failed to write photo file.")
            return false
        }
    }
}
