package com.k1romusic.limio

import android.app.Application
import com.k1romusic.limio.util.LimioLogger

class LimioApp : Application() {
    override fun onCreate() {
        super.onCreate()
        LimioLogger.init(this)
    }
}
