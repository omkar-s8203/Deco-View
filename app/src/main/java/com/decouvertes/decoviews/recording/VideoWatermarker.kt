package com.decouvertes.decoviews.recording

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.decouvertes.decoviews.util.Watermark
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import kotlin.coroutines.resume

/**
 * Burns the Decouvertes watermark into a finished recording and publishes it to
 * Movies/DecoView. The live stream is recorded without re-encoding, so the
 * watermark is added afterwards by re-encoding the clip with Media3 Transformer.
 *
 * Runs in its own app-wide scope so processing finishes even if the screen that
 * started it goes away. If watermarking fails, the original clip is saved instead
 * so footage is never lost.
 */
object VideoWatermarker {

    enum class Result { WATERMARKED, SAVED_WITHOUT_WATERMARK, FAILED }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _results = MutableSharedFlow<Result>(extraBufferCapacity = 4)
    val results: SharedFlow<Result> = _results.asSharedFlow()

    private val _activeJobs = MutableStateFlow(0)
    /** Number of clips currently being processed. */
    val activeJobs: StateFlow<Int> = _activeJobs.asStateFlow()

    fun process(context: Context, rawFile: File) {
        val appContext = context.applicationContext
        _activeJobs.update { it + 1 }
        scope.launch {
            val watermarked = File(appContext.cacheDir, "wm_${rawFile.name}")
            val result = try {
                val ok = addWatermark(appContext, rawFile, watermarked)
                val source = if (ok) watermarked else rawFile
                if (publishToGallery(appContext, source, rawFile.name)) {
                    if (ok) Result.WATERMARKED else Result.SAVED_WITHOUT_WATERMARK
                } else {
                    Result.FAILED
                }
            } catch (e: Exception) {
                Timber.e(e, "Video post-processing failed")
                Result.FAILED
            } finally {
                watermarked.delete()
                rawFile.delete()
                _activeJobs.update { it - 1 }
            }
            _results.emit(result)
        }
    }

    // Media3's overlay/effects APIs are marked unstable (may change between releases)
    @OptIn(UnstableApi::class)
    private suspend fun addWatermark(context: Context, input: File, output: File): Boolean {
        val frameWidth = MediaMetadataRetriever().run {
            try {
                setDataSource(input.absolutePath)
                extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            } catch (e: Exception) {
                null
            } finally {
                release()
            }
        } ?: 1280

        val overlay = BitmapOverlay.createStaticBitmapOverlay(
            Watermark.createBadge(context, frameWidth),
            OverlaySettings.Builder()
                // Badge's bottom-right corner sits just inside the frame's bottom-right corner
                .setOverlayFrameAnchor(1f, -1f)
                .setBackgroundFrameAnchor(1f - Watermark.MARGIN_FRACTION * 2, -1f + Watermark.MARGIN_FRACTION * 2)
                .build()
        )
        val edited = EditedMediaItem.Builder(MediaItem.fromUri(input.toURI().toString()))
            .setEffects(Effects(emptyList(), listOf(OverlayEffect(listOf(overlay)))))
            .build()

        // Transformer must be created and driven from a thread with a Looper
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val transformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            Timber.e(exportException, "Watermark export failed")
                            if (cont.isActive) cont.resume(false)
                        }
                    })
                    .build()
                cont.invokeOnCancellation { transformer.cancel() }
                transformer.start(edited, output.absolutePath)
            }
        }
    }

    private fun publishToGallery(context: Context, file: File, displayName: String): Boolean {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/DecoView")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        return try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: throw IllegalStateException("No output stream for $uri")
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            Timber.i("Video saved to Movies/DecoView/$displayName")
            true
        } catch (e: Exception) {
            Timber.e(e, "Failed to publish video")
            resolver.delete(uri, null, null)
            false
        }
    }
}
