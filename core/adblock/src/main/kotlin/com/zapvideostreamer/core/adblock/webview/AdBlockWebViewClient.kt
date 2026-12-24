package com.zapvideostreamer.core.adblock.webview

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.zapvideostreamer.core.adblock.AdBlockController
import com.zapvideostreamer.core.adblock.engine.RequestTypeClassifier
import com.zapvideostreamer.core.adblock.inject.PageInjectionScriptBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.ByteArrayInputStream

open class AdBlockWebViewClient(
    private val controller: AdBlockController,
) : WebViewClient() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var currentPageUrl: String? = null

    private val jsBridge = AdBlockJsBridge(controller) { currentPageUrl }

    @SuppressLint("SetJavaScriptEnabled")
    fun attach(webView: WebView) {
        webView.addJavascriptInterface(jsBridge, PageInjectionScriptBuilder.BRIDGE_NAME)
        webView.webViewClient = this
        webView.settings.javaScriptEnabled = true
    }

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?,
    ): WebResourceResponse? = request?.let(::handleRequest)

    private fun handleRequest(request: WebResourceRequest): WebResourceResponse? {
        val url = request.url?.toString().orEmpty()
        val isHttp = url.startsWith("http://") || url.startsWith("https://")
        return if (!isHttp) {
            null
        } else {
            val requestType =
                RequestTypeClassifier.classify(
                    url = url,
                    headers = request.requestHeaders,
                    isMainFrame = request.isForMainFrame,
                )
            val decision =
                controller.evaluateNetworkRequest(
                    NetworkRequest(
                        url = url,
                        sourceUrl = currentPageUrl.orEmpty(),
                        requestType = requestType,
                        method = request.method ?: "GET",
                        isMainFrame = request.isForMainFrame,
                    ),
                )
            if (decision.blocked) blockedResponse() else null
        }
    }

    override fun shouldOverrideUrlLoading(
        view: WebView?,
        request: WebResourceRequest?,
    ): Boolean = request?.let { handleNavigation(view, it) } ?: false

    private fun handleNavigation(
        view: WebView?,
        request: WebResourceRequest,
    ): Boolean {
        val url = request.url?.toString() ?: return false
        val decision = controller.evaluateNavigation(url, currentPageUrl, request.isForMainFrame)
        return when {
            !decision.allowed -> true
            decision.rewrittenUrl != null && decision.rewrittenUrl != url -> {
                view?.loadUrl(decision.rewrittenUrl)
                true
            }
            else -> false
        }
    }

    override fun onPageStarted(
        view: WebView?,
        url: String?,
        favicon: Bitmap?,
    ) {
        super.onPageStarted(view, url, favicon)
        currentPageUrl = url
        val targetView = view ?: return
        val pageUrl = url ?: return
        scope.launch {
            val script = withContext(Dispatchers.Default) { controller.buildPageInjectionScript(pageUrl) }
            if (script.isNotBlank() && currentPageUrl == pageUrl) {
                targetView.evaluateJavascript(script, null)
            }
        }
    }

    override fun onPageFinished(
        view: WebView?,
        url: String?,
    ) {
        super.onPageFinished(view, url)
        currentPageUrl = url ?: currentPageUrl
    }

    fun dispose() {
        scope.cancel()
    }

    private fun blockedResponse(): WebResourceResponse =
        WebResourceResponse(
            "text/plain",
            "utf-8",
            ByteArrayInputStream(ByteArray(0)),
        )
}

class AdBlockJsBridge(
    private val controller: AdBlockController,
    private val pageUrlProvider: () -> String?,
) {
    @JavascriptInterface
    fun getGenericSelectors(
        classesJson: String,
        idsJson: String,
    ): String {
        val pageUrl = pageUrlProvider().orEmpty()
        if (pageUrl.isBlank()) return "[]"
        val classes = parseStringArray(classesJson)
        val ids = parseStringArray(idsJson)
        val selectors = controller.hiddenClassIdSelectors(pageUrl, classes, ids)
        return JSONArray(selectors).toString()
    }

    @JavascriptInterface
    fun recordCosmeticHidden(count: Int) {
        if (count <= 0) return
        controller.recordCosmeticHidden(pageUrlProvider(), count)
    }

    private fun parseStringArray(raw: String): List<String> {
        if (raw.length > MAX_JSON_LENGTH) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            val limit = minOf(array.length(), MAX_ITEMS)
            (0 until limit).mapNotNull { index ->
                if (array.isNull(index)) null else array.optString(index).takeIf { it.isNotEmpty() }
            }
        }.getOrDefault(emptyList())
    }

    companion object {
        private const val MAX_ITEMS = 2000
        private const val MAX_JSON_LENGTH = 256 * 1024
    }
}
