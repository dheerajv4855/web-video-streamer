package com.webvideocaster.app

import android.app.Application
import com.webvideocaster.core.adblock.AdBlockRuntime

class WebVideoCasterApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AdBlockRuntime.get(this)
    }
}
