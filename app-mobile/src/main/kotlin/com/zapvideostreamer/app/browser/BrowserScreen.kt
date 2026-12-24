package com.zapvideostreamer.app.browser

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zapvideostreamer.app.R
import com.zapvideostreamer.core.adblock.shields.SiteHost
import com.zapvideostreamer.core.playlist.MediaPlayability
import com.zapvideostreamer.core.playlist.MediaStreamType
import com.zapvideostreamer.core.sniff.AutoplayGuardScriptBuilder
import com.zapvideostreamer.core.sniff.MediaProbeScriptBuilder
import com.zapvideostreamer.core.sniff.MediaSnifferJsBridge

@Suppress("FunctionNaming", "LongMethod", "CyclomaticComplexMethod")
@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    isActive: Boolean,
    onNavigate: (String) -> Unit,
    onOpenShields: (String) -> Unit,
    onFullscreenChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val browserState by viewModel.browserState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val mediaStreams by viewModel.mediaStreams.collectAsStateWithLifecycle()
    val favoriteMedia by viewModel.favoriteMedia.collectAsStateWithLifecycle()
    val receiverCastState by viewModel.receiverCastState.collectAsStateWithLifecycle()
    val activeTab = browserState.activeTab
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val savedStates = remember { mutableMapOf<String, Bundle>() }
    var lastRenderedTabId by remember { mutableStateOf<String?>(null) }
    var addressInput by rememberSaveable { mutableStateOf(activeTab.url) }
    var addressFocused by remember { mutableStateOf(false) }
    var menuExpanded by remember { mutableStateOf(false) }
    var findActive by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var findTotal by remember { mutableIntStateOf(0) }
    var findIndex by remember { mutableIntStateOf(-1) }
    val defaultUserAgent = remember { WebSettings.getDefaultUserAgent(context) }
    val mediaCount =
        remember(mediaStreams, favoriteMedia) {
            val playableStreams =
                mediaStreams.filterNot {
                    it.type == MediaStreamType.SUBTITLE || it.playability == MediaPlayability.UNPLAYABLE
                }
            val playableFavorites =
                favoriteMedia.filterNot {
                    it.type == MediaStreamType.SUBTITLE || it.playability == MediaPlayability.UNPLAYABLE
                }
            (playableStreams.map { it.url } + playableFavorites.map { it.url }).distinct().size
        }
    val shareChooserTitle = stringResource(R.string.browser_share_chooser)
    val mediaProbeScript = remember { MediaProbeScriptBuilder.build() }
    val autoplayGuardScript = remember { AutoplayGuardScriptBuilder.build() }

    val webViewClient =
        remember {
            BrowserWebViewClient(
                controller = viewModel.adBlockController,
                onPageStartedCallback = { view, url ->
                    viewModel.onPageStarted(url)
                    view?.evaluateJavascript(autoplayGuardScript, null)
                    view?.evaluateJavascript(mediaProbeScript, null)
                },
                onPageFinishedCallback = { view, url ->
                    view?.evaluateJavascript(autoplayGuardScript, null)
                    view?.evaluateJavascript(mediaProbeScript, null)
                    viewModel.onPageFinished(
                        url = url.orEmpty(),
                        title = view?.title.orEmpty(),
                        canGoBack = view?.canGoBack() == true,
                        canGoForward = view?.canGoForward() == true,
                    )
                },
                onErrorCallback = { message -> viewModel.onPageError(message) },
                onNavStateCallback = { canBack, canForward ->
                    viewModel.updateNavigationState(canBack, canForward)
                },
                onMediaRequestCallback = { url, headers, method ->
                    viewModel.onMediaNetworkRequest(url, headers, method)
                },
            )
        }
    val chromeClient = remember { BrowserWebChromeClient(onProgress = { viewModel.onPageProgress(it) }) }
    val webView =
        remember {
            WebView(context).apply {
                layoutParams =
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                val webSettings = getSettings()
                webSettings.domStorageEnabled = true
                webSettings.useWideViewPort = true
                webSettings.loadWithOverviewMode = true
                webSettings.builtInZoomControls = true
                webSettings.displayZoomControls = false
                webSettings.setSupportZoom(true)
                webSettings.mediaPlaybackRequiresUserGesture = true
                webSettings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                webSettings.userAgentString = viewModel.resolveUserAgent(defaultUserAgent)
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                addJavascriptInterface(
                    MediaSnifferJsBridge { payload ->
                        viewModel.onMediaJsReport(payload, viewModel.browserState.value.activeTab.url)
                    },
                    MediaProbeScriptBuilder.BRIDGE_NAME,
                )
                webViewClient.attach(this)
                webChromeClient = chromeClient
                setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                    val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
                    viewModel.enqueueDownload(url, fileName, mimeType, userAgent)
                }
            }
        }

    DisposableEffect(Unit) {
        onDispose {
            webViewClient.dispose()
            webView.destroy()
        }
    }

    LaunchedEffect(browserState.activeTabId) {
        val newId = browserState.activeTabId
        val tab = browserState.tabs.firstOrNull { it.id == newId } ?: return@LaunchedEffect
        val previousId = lastRenderedTabId
        if (previousId != null && previousId != newId) {
            val state = Bundle()
            webView.saveState(state)
            savedStates[previousId] = state
        }
        lastRenderedTabId = newId
        val saved = savedStates[newId]
        if (saved != null) {
            if (webView.restoreState(saved) == null) {
                webView.loadUrl(tab.url.ifBlank { settings.homePage })
            }
        } else {
            webView.loadUrl(tab.url.ifBlank { settings.homePage })
        }
    }

    LaunchedEffect(browserState.tabs.map { it.id }) {
        val liveIds = browserState.tabs.map { it.id }.toSet()
        savedStates.keys.retainAll(liveIds)
    }

    LaunchedEffect(activeTab.url) {
        if (!addressFocused) addressInput = activeTab.url
    }

    var lastAppliedUserAgent by remember { mutableStateOf<Pair<UserAgentMode, String>?>(null) }
    LaunchedEffect(settings.userAgentMode, settings.customUserAgent) {
        val target = viewModel.resolveUserAgent(defaultUserAgent)
        if (webView.settings.userAgentString != target) {
            webView.settings.userAgentString = target
            if (lastAppliedUserAgent != null) webView.reload()
        }
        lastAppliedUserAgent = settings.userAgentMode to settings.customUserAgent
    }

    LaunchedEffect(findActive) {
        if (findActive) {
            webView.setFindListener { total, activeIndex, _ ->
                findTotal = total
                findIndex = activeIndex
            }
        } else {
            webView.clearMatches()
            webView.setFindListener(null)
            findTotal = 0
            findIndex = -1
        }
    }
    LaunchedEffect(findQuery, findActive) {
        if (findActive) {
            if (findQuery.isBlank()) {
                webView.clearMatches()
                findTotal = 0
                findIndex = -1
            } else {
                webView.findAllAsync(findQuery)
            }
        }
    }

    val customView by chromeClient.customView.collectAsStateWithLifecycle()
    DisposableEffect(customView) {
        val activeView = customView
        onFullscreenChanged(activeView != null)
        if (activeView != null) {
            activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            activity?.window?.let { window ->
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    hide(WindowInsetsCompat.Type.systemBars())
                    systemBarsBehavior =
                        WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }
        } else {
            restoreFullscreenWindow(activity)
        }
        onDispose {
            (activeView?.parent as? ViewGroup)?.removeView(activeView)
            if (activeView != null) {
                onFullscreenChanged(false)
                restoreFullscreenWindow(activity)
            }
        }
    }

    BackHandler(enabled = isActive && customView != null) {
        chromeClient.hideCustomView()
    }
    BackHandler(enabled = isActive && customView == null && activeTab.canGoBack) {
        webView.goBack()
    }

    fun submitAddress() {
        val target = viewModel.resolveAddress(addressInput) ?: return
        viewModel.updateActiveTab { it.copy(url = target, errorMessage = null) }
        webView.loadUrl(target)
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    fun shareCurrentPage() {
        val url = activeTab.url
        if (url.isBlank()) return
        val intent =
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, url)
            }
        runCatching {
            context.startActivity(Intent.createChooser(intent, shareChooserTitle))
        }.onFailure { error ->
            if (error !is ActivityNotFoundException) throw error
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .background(MaterialTheme.colorScheme.background),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = { webView.goBack() },
                        enabled = activeTab.canGoBack,
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.browser_back),
                        )
                    }
                    OutlinedTextField(
                        value = addressInput,
                        onValueChange = { addressInput = it },
                        modifier =
                            Modifier
                                .weight(1f)
                                .onFocusChanged { addressFocused = it.isFocused },
                        singleLine = true,
                        placeholder = {
                            Text(
                                text = stringResource(R.string.browser_address_hint),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    if (activeTab.isLoading) webView.stopLoading() else webView.reload()
                                },
                            ) {
                                Icon(
                                    imageVector =
                                        if (activeTab.isLoading) {
                                            Icons.Default.Close
                                        } else {
                                            Icons.Default.Refresh
                                        },
                                    contentDescription =
                                        stringResource(
                                            if (activeTab.isLoading) {
                                                R.string.browser_stop
                                            } else {
                                                R.string.browser_reload
                                            },
                                        ),
                                )
                            }
                        },
                        textStyle = MaterialTheme.typography.bodyMedium,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { submitAddress() }),
                    )
                    Box {
                        IconButton(onClick = { menuExpanded = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.browser_menu))
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.browser_new_tab)) },
                                onClick = {
                                    menuExpanded = false
                                    viewModel.openNewTab()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.browser_new_private_tab)) },
                                onClick = {
                                    menuExpanded = false
                                    viewModel.openNewTab(isPrivate = true)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.browser_find_in_page)) },
                                onClick = {
                                    menuExpanded = false
                                    findActive = true
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.browser_share)) },
                                onClick = {
                                    menuExpanded = false
                                    shareCurrentPage()
                                },
                            )
                            val isDesktop = settings.userAgentMode == UserAgentMode.DESKTOP
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(R.string.browser_desktop_site) +
                                            if (isDesktop) " ✓" else "",
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    viewModel.setDesktopSiteEnabled(!isDesktop)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.browser_download_link)) },
                                onClick = {
                                    menuExpanded = false
                                    val url = activeTab.url
                                    if (url.startsWith("http")) {
                                        val fileName = URLUtil.guessFileName(url, null, null)
                                        viewModel.enqueueDownload(url, fileName, null, defaultUserAgent)
                                        onNavigate("downloads")
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.browser_downloads)) },
                                onClick = {
                                    menuExpanded = false
                                    onNavigate("downloads")
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.browser_history)) },
                                onClick = {
                                    menuExpanded = false
                                    onNavigate("history")
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.browser_bookmarks)) },
                                onClick = {
                                    menuExpanded = false
                                    onNavigate("bookmarks")
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.browser_cast_devices)) },
                                onClick = {
                                    menuExpanded = false
                                    onNavigate("devices")
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.browser_media)) },
                                onClick = {
                                    menuExpanded = false
                                    onNavigate("media")
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.browser_site_shields)) },
                                onClick = {
                                    menuExpanded = false
                                    onOpenShields(SiteHost.key(activeTab.url).ifBlank { "example.com" })
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.browser_site_data)) },
                                onClick = {
                                    menuExpanded = false
                                    onNavigate("site_data")
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.browser_clear_site_data)) },
                                onClick = {
                                    menuExpanded = false
                                    val host = SiteHost.key(activeTab.url)
                                    if (host.isNotBlank()) {
                                        viewModel.clearSiteData(host)
                                        webView.reload()
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.browser_settings)) },
                                onClick = {
                                    menuExpanded = false
                                    onNavigate("settings")
                                },
                            )
                        }
                    }
                }
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = { webView.goForward() },
                        enabled = activeTab.canGoForward,
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = stringResource(R.string.browser_forward),
                        )
                    }
                    IconButton(onClick = { webView.loadUrl(settings.homePage) }) {
                        Icon(Icons.Default.Home, contentDescription = stringResource(R.string.browser_home))
                    }
                    val isBookmarked = bookmarks.any { it.url == activeTab.url }
                    IconButton(
                        onClick = { viewModel.toggleBookmark(activeTab.url, activeTab.title) },
                        enabled = activeTab.url.startsWith("http"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Star,
                            contentDescription =
                                stringResource(
                                    if (isBookmarked) {
                                        R.string.browser_bookmark_remove
                                    } else {
                                        R.string.browser_bookmark_add
                                    },
                                ),
                            tint =
                                if (isBookmarked) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                        )
                    }
                    TextButton(onClick = { onNavigate("tabs") }) {
                        Icon(Icons.AutoMirrored.Filled.List, contentDescription = null)
                        Text(
                            text =
                                stringResource(
                                    R.string.browser_tabs,
                                    browserState.tabs.size,
                                ),
                        )
                    }
                    if (mediaCount > 0) {
                        IconButton(onClick = { onNavigate("media") }) {
                            BadgedBox(
                                badge = {
                                    Badge {
                                        Text(mediaCount.toString())
                                    }
                                },
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_play_arrow),
                                    contentDescription = stringResource(R.string.browser_media),
                                )
                            }
                        }
                    }
                    if (receiverCastState.active) {
                        IconButton(onClick = { onNavigate("remote") }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_cast),
                                contentDescription = stringResource(R.string.browser_remote_controls),
                            )
                        }
                    }
                    if (activeTab.isPrivate) {
                        Text(
                            text = stringResource(R.string.browser_private),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 8.dp),
                        )
                    }
                }
                if (activeTab.isLoading) {
                    LinearProgressIndicator(
                        progress = { activeTab.progress.coerceIn(0, 100) / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (findActive) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        OutlinedTextField(
                            value = findQuery,
                            onValueChange = { findQuery = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = { Text(stringResource(R.string.browser_find_hint)) },
                        )
                        Text(
                            text = stringResource(R.string.browser_find_matches, findIndex + 1, findTotal),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        TextButton(onClick = { webView.findNext(false) }) {
                            Text(stringResource(R.string.browser_find_previous))
                        }
                        TextButton(onClick = { webView.findNext(true) }) {
                            Text(stringResource(R.string.browser_find_next))
                        }
                        IconButton(onClick = { findActive = false }) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.browser_find_close))
                        }
                    }
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        factory = { webView },
                        modifier = Modifier.fillMaxSize(),
                    )
                    activeTab.errorMessage?.let { message ->
                        Column(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.background)
                                    .padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = stringResource(R.string.browser_error_title),
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                            Button(onClick = { webView.reload() }) {
                                Text(stringResource(R.string.browser_retry))
                            }
                        }
                    }
                }
            }
        }

        if (customView != null) {
            val view = customView
            Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                AndroidView(
                    factory = { ctx ->
                        android.widget.FrameLayout(ctx).apply {
                            (view?.parent as? ViewGroup)?.removeView(view)
                            if (view != null) {
                                addView(
                                    view,
                                    android.widget.FrameLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    ),
                                )
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                IconButton(
                    onClick = { chromeClient.hideCustomView() },
                    modifier =
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(16.dp)
                            .background(Color(0x66000000), CircleShape),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_fullscreen_exit),
                        contentDescription = stringResource(R.string.browser_fullscreen_exit),
                        tint = Color.White,
                    )
                }
            }
        }
    }
}

private fun restoreFullscreenWindow(activity: Activity?) {
    activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    activity?.window?.let { window ->
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat
            .getInsetsController(window, window.decorView)
            .show(WindowInsetsCompat.Type.systemBars())
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
