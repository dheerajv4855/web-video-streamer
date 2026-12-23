package com.webvideocaster.app

import android.app.Application
import com.webvideocaster.app.diagnostics.AppDiagnostics
import com.webvideocaster.core.adblock.AdBlockRuntime
import com.webvideocaster.core.common.logging.LogLevel

class WebVideoCasterApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AdBlockRuntime.get(this)
        AppDiagnostics.get(this).log(LogLevel.INFO, "Application", "started")
    }
}
