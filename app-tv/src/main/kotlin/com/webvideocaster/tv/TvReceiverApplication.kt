package com.webvideocaster.tv

import android.app.Application
import com.webvideocaster.core.common.logging.LogLevel
import com.webvideocaster.tv.receiver.CastConnectBridge
import com.webvideocaster.tv.receiver.TvDiagnostics
import com.webvideocaster.tv.receiver.TvReceiverRuntime

class TvReceiverApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        TvReceiverRuntime.get(this)
        CastConnectBridge.get(this)
        TvDiagnostics.get(this).log(LogLevel.INFO, "Application", "started")
    }
}
