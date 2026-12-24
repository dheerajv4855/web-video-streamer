package com.zapvideostreamer.app

import android.app.Application
import com.zapvideostreamer.app.diagnostics.AppDiagnostics
import com.zapvideostreamer.core.adblock.AdBlockRuntime
import com.zapvideostreamer.core.common.logging.LogLevel

class ZapVideoStreamerApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AdBlockRuntime.get(this)
        AppDiagnostics.get(this).log(LogLevel.INFO, "Application", "started")
    }
}
