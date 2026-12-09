package com.k1romusic.limio

import android.app.Application
import android.content.ComponentCallbacks2
import com.k1romusic.limio.ui.LimioImageCache
import com.k1romusic.limio.util.LimioLogger
import com.k1romusic.limio.util.LimioTelemetry

class LimioApp : Application() {
    override fun onCreate() {
        super.onCreate()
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
