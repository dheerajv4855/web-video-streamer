package com.zapvideostreamer.app

import android.app.PictureInPictureParams
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.zapvideostreamer.app.browser.BrowserApp
import com.zapvideostreamer.app.browser.DeepLinkParser
import com.zapvideostreamer.app.ui.StartupBanner
import com.zapvideostreamer.app.ui.theme.ZapVideoStreamerTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val deepLink = mutableStateOf<String?>(null)
    private var videoFullscreen = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        deepLink.value = DeepLinkParser.extractHttpUrl(intent?.dataString)
        setContent {
            ZapVideoStreamerTheme {
                var showStartupBanner by remember { mutableStateOf(true) }
                var bannerSecondsRemaining by remember { mutableIntStateOf(STARTUP_BANNER_SECONDS) }
                LaunchedEffect(showStartupBanner) {
                    if (showStartupBanner) {
                        for (remaining in STARTUP_BANNER_SECONDS downTo 1) {
                            bannerSecondsRemaining = remaining
                            delay(1_000L)
                        }
                        showStartupBanner = false
                    }
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    BrowserApp(
                        deepLink = deepLink.value,
                        onDeepLinkConsumed = { deepLink.value = null },
                        onFullscreenChanged = { active ->
                            videoFullscreen = active
                            updatePipParams()
                        },
                    )
                    if (showStartupBanner) {
                        StartupBanner(
                            secondsRemaining = bannerSecondsRemaining,
                            onDismiss = { showStartupBanner = false },
                        )
                    }
                }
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

    companion object {
        private const val STARTUP_BANNER_SECONDS = 5
    }
}
