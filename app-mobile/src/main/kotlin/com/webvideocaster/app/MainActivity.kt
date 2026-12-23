package com.webvideocaster.app

import android.app.PictureInPictureParams
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import com.webvideocaster.app.browser.BrowserApp
import com.webvideocaster.app.browser.DeepLinkParser
import com.webvideocaster.app.ui.theme.WebVideoCasterTheme

class MainActivity : ComponentActivity() {
    private val deepLink = mutableStateOf<String?>(null)
    private var videoFullscreen = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        deepLink.value = DeepLinkParser.extractHttpUrl(intent?.dataString)
        setContent {
            WebVideoCasterTheme {
                BrowserApp(
                    deepLink = deepLink.value,
                    onDeepLinkConsumed = { deepLink.value = null },
                    onEnterPip = { enterBrowserPip() },
                    onFullscreenChanged = { active ->
                        videoFullscreen = active
                        updatePipParams()
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        DeepLinkParser.extractHttpUrl(intent.dataString)?.let { deepLink.value = it }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (videoFullscreen && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            enterBrowserPip()
        }
    }

    private fun updatePipParams() {
        val builder = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(videoFullscreen)
        }
        setPictureInPictureParams(builder.build())
    }

    private fun enterBrowserPip() {
        if (
            runCatching {
                enterPictureInPictureMode(
                    PictureInPictureParams.Builder()
                        .setAspectRatio(Rational(16, 9))
                        .build(),
                )
            }.isFailure
        ) {
            return
        }
    }
}
