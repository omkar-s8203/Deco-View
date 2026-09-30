package com.decouvertes.decoviews.ui.components

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.decouvertes.decoviews.ui.video.VideoViewModel
import com.decouvertes.decoviews.util.MediaStorageUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber

@Composable
fun VideoPreviewRenderer(
    viewModel: VideoViewModel,
    modifier: Modifier = Modifier,
    onBitmapCaptureRequest: ((() -> Bitmap?) -> Unit)? = null,
    onPhotoResult: (saved: Boolean) -> Unit = {}
) {
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }
    val context = LocalContext.current

    // Observe the capture trigger from the ViewModel
    val takePhotoTrigger by viewModel.takePhotoTrigger.collectAsState()
    val currentOnPhotoResult by rememberUpdatedState(onPhotoResult)

    LaunchedEffect(takePhotoTrigger) {
        if (takePhotoTrigger > 0L) {
            // Grab the frame on the main thread, encode and write it off the main thread
            val bitmap = textureViewRef?.bitmap
            if (bitmap == null) {
                Timber.w("Cannot take photo: TextureView is null or not ready.")
                currentOnPhotoResult(false)
            } else {
                val saved = withContext(Dispatchers.IO) {
                    MediaStorageUtils.savePhotoToGallery(context, bitmap)
                }
                currentOnPhotoResult(saved)
            }
        }
    }

    // Provide the capture function back to the parent if needed
    LaunchedEffect(textureViewRef) {
        onBitmapCaptureRequest?.invoke { textureViewRef?.bitmap }
    }

    DisposableEffect(Unit) {
        onDispose {
            viewModel.setSurface(null)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        AndroidView(
            factory = { context ->
                TextureView(context).apply {
                    textureViewRef = this
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                            val surface = Surface(st)
                            viewModel.setSurface(surface)
                        }

                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}

                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                            viewModel.setSurface(null)
                            return true
                        }

                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                    }
                }
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}
