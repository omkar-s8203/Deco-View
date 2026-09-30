package com.decouvertes.decoviews

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import com.decouvertes.decoviews.logging.CrashReportingTree
import com.decouvertes.decoviews.logging.FileLoggingTree
import dagger.hilt.android.HiltAndroidApp
import timber.log.Timber

@HiltAndroidApp
class DecoViewsApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        
        if (BuildConfig.DEBUG) {
            Timber.plant(Timber.DebugTree())
        }
        
        // OpenStreetMap's tile policy requires an identifying User-Agent; keep the
        // tile cache inside the app's own cache dir (no storage permission needed)
        org.osmdroid.config.Configuration.getInstance().apply {
            userAgentValue = BuildConfig.APPLICATION_ID
            osmdroidBasePath = java.io.File(cacheDir, "osmdroid")
            osmdroidTileCache = java.io.File(cacheDir, "osmdroid/tiles")
        }

        Timber.plant(FileLoggingTree(this))
        Timber.plant(CrashReportingTree(this))
        
        Timber.i("DECOVIEW FPV: System Initialized.")
    }

    /**
     * Configure Coil to support video thumbnails globally
     */
    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .components {
                add(VideoFrameDecoder.Factory())
            }
            .crossfade(true)
            .build()
    }
}
