package com.webvideocaster.tv

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.webvideocaster.tv.receiver.CastConnectBridge
import com.webvideocaster.tv.receiver.TvReceiverService
import com.webvideocaster.tv.ui.TvApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        TvReceiverService.start(this)
        CastConnectBridge.get(this).handleIntent(intent)
        setContent {
            TvApp()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        CastConnectBridge.get(this).handleIntent(intent)
    }
}
