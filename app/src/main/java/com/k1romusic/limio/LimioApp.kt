package com.k1romusic.limio

import android.app.Application
import android.content.ComponentCallbacks2
import androidx.compose.foundation.ComposeFoundationFlags
import androidx.compose.foundation.ExperimentalFoundationApi
import com.k1romusic.limio.BuildConfig
import com.k1romusic.limio.player.LimioTorrentStreamer
import com.k1romusic.limio.ui.LimioImageCache
import com.k1romusic.limio.util.LimioLogger
import com.k1romusic.limio.util.LimioTelemetry

class LimioApp : Application() {
    @OptIn(ExperimentalFoundationApi::class)
    override fun onCreate() {
        super.onCreate()
        // Compose 1.9.5 Pausable Composition spreads off-screen shelf composition across idle frames.
        // In Lite (2 GB) edition, disable aggressive nested prefetch so hidden shelves do not inflate heap!
        ComposeFoundationFlags.isPausableCompositionInPrefetchEnabled = true
        ComposeFoundationFlags.isAutomaticNestedPrefetchEnabled = !BuildConfig.IS_LITE_EDITION
        LimioLogger.init(this)
        LimioTelemetry.init(this)
        LimioImageCache.configureForDevice(this)
        LimioTorrentStreamer.purgeOrphanBuffersOnStartup(this)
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
