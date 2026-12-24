package com.zapvideostreamer.app.browser

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.zapvideostreamer.app.casting.DevicesScreen
import com.zapvideostreamer.app.shields.ShieldsScreen

@Suppress("FunctionNaming", "LongMethod", "CyclomaticComplexMethod")
@Composable
fun BrowserApp(
    deepLink: String?,
    onDeepLinkConsumed: () -> Unit,
    onFullscreenChanged: (Boolean) -> Unit,
) {
    val viewModel: BrowserViewModel = viewModel()
    val receiverCastState by viewModel.receiverCastState.collectAsStateWithLifecycle()
    var route by rememberSaveable { mutableStateOf("browser") }
    var shieldsSite by rememberSaveable { mutableStateOf("example.com") }

    LaunchedEffect(deepLink) {
        if (!deepLink.isNullOrBlank()) {
            viewModel.openNewTab(deepLink)
            route = "browser"
            onDeepLinkConsumed()
        }
    }

    var handledCastSessionKey by rememberSaveable { mutableStateOf(receiverCastState.sessionKey) }
    LaunchedEffect(receiverCastState.active, receiverCastState.sessionKey) {
        val active = receiverCastState.active
        val sessionKey = receiverCastState.sessionKey
        if (active && sessionKey != handledCastSessionKey) {
            handledCastSessionKey = sessionKey
            route = "remote"
        } else if (!active && route == "remote") {
            route = "browser"
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        BrowserScreen(
            viewModel = viewModel,
            isActive = route == "browser",
            onNavigate = { destination -> route = destination },
            onOpenShields = { site ->
                shieldsSite = site
                route = "shields"
            },
            onFullscreenChanged = onFullscreenChanged,
        )
        when (route) {
            "tabs" -> TabsScreen(viewModel = viewModel, onBack = { route = "browser" })
            "history" -> HistoryScreen(viewModel = viewModel, onBack = { route = "browser" })
            "bookmarks" -> BookmarksScreen(viewModel = viewModel, onBack = { route = "browser" })
            "downloads" -> DownloadsScreen(viewModel = viewModel, onBack = { route = "browser" })
            "media" -> MediaScreen(viewModel = viewModel, onBack = { route = "browser" })
            "remote" -> RemotePlayerScreen(viewModel = viewModel, onBack = { route = "browser" })
            "devices" -> DevicesScreen(onBack = { route = "browser" })
            "site_data" -> SiteDataScreen(viewModel = viewModel, onBack = { route = "browser" })
            "settings" ->
                SettingsScreen(
                    viewModel = viewModel,
                    onBack = { route = "browser" },
                    onOpenShields = { site ->
                        shieldsSite = site
                        route = "shields"
                    },
                    onOpenSiteData = { route = "site_data" },
                )
            "shields" ->
                ShieldsScreen(
                    initialSite = shieldsSite,
                    onBack = { route = "browser" },
                )
        }
    }
}
