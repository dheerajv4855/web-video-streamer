package com.zapvideostreamer.tv

import android.app.Application
import com.zapvideostreamer.core.common.logging.LogLevel
import com.zapvideostreamer.tv.receiver.CastConnectBridge
import com.zapvideostreamer.tv.receiver.TvDiagnostics
import com.zapvideostreamer.tv.receiver.TvReceiverRuntime

class TvReceiverApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        TvReceiverRuntime.get(this)
        CastConnectBridge.get(this)
        TvDiagnostics.get(this).log(LogLevel.INFO, "Application", "started")
    }
}
