package com.k1romusic.limio

import android.app.Application
import android.content.ComponentCallbacks2
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import com.k1romusic.limio.ui.LimioImageCache
import com.k1romusic.limio.util.LimioLogger
import com.k1romusic.limio.util.LimioTelemetry

class LimioApp : Application() {
    @OptIn(ExperimentalFoundationApi::class)
    override fun onCreate() {
        super.onCreate()
        // Compose 1.9.5 Pausable Composition + Automatic Nested Prefetch: spreads off-screen shelf
        // composition across idle frames instead of stalling a single 16.6ms TV frame during vertical glides!
        ComposeFoundationFlags.isPausableCompositionInPrefetchEnabled = true
        ComposeFoundationFlags.isAutomaticNestedPrefetchEnabled = true
        LimioLogger.init(this)
        LimioTelemetry.init(this)
        LimioImageCache.configureForDevice(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            LimioLogger.setForegroundState(false)
        }
        @Suppress("DEPRECATION")
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> {
                LimioImageCache.trimMemory(aggressive = true)
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                LimioImageCache.trimMemory(aggressive = false)
            }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        LimioImageCache.trimMemory(aggressive = true)
    }
}
