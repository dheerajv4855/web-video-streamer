package com.zapvideostreamer.app.browser

import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import com.zapvideostreamer.core.adblock.AdBlockController
import com.zapvideostreamer.core.adblock.webview.AdBlockWebViewClient
import com.zapvideostreamer.core.sniff.MediaRequestClassifier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class BrowserWebViewClient(
    controller: AdBlockController,
    private val onPageStartedCallback: (WebView?, String) -> Unit,
    private val onPageFinishedCallback: (WebView?, String?) -> Unit,
    private val onErrorCallback: (String) -> Unit,
    private val onNavStateCallback: (Boolean, Boolean) -> Unit,
    private val onMediaRequestCallback: (String, Map<String, String>, String) -> Unit,
) : AdBlockWebViewClient(controller) {
    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?,
    ): WebResourceResponse? {
        val response = super.shouldInterceptRequest(view, request)
        if (response == null && request != null) {
            val url = request.url?.toString().orEmpty()
            if (shouldSniff(url)) {
                onMediaRequestCallback(
                    url,
                    request.requestHeaders.orEmpty(),
                    request.method ?: "GET",
                )
            }
        }
        return response
    }

    private fun shouldSniff(url: String): Boolean {
        if (url.isEmpty()) return false
        val isHttp = url.startsWith("http://") || url.startsWith("https://")
        val classification =
            if (isHttp &&
                MediaRequestClassifier.isLikelyMediaUrl(url)
            ) {
                MediaRequestClassifier.classify(url)
            } else {
                null
            }
        return classification != null && !classification.isSegment
    }

    override fun onPageStarted(
        view: WebView?,
        url: String?,
        favicon: Bitmap?,
    ) {
        super.onPageStarted(view, url, favicon)
        if (url != null) onPageStartedCallback(view, url)
    }

    override fun onPageFinished(
        view: WebView?,
        url: String?,
    ) {
        super.onPageFinished(view, url)
        onPageFinishedCallback(view, url)
        onNavStateCallback(view?.canGoBack() == true, view?.canGoForward() == true)
    }

    override fun onReceivedError(
        view: WebView?,
        request: WebResourceRequest?,
        error: WebResourceError?,
    ) {
        super.onReceivedError(view, request, error)
        if (request?.isForMainFrame == true) {
            onErrorCallback(error?.description?.toString() ?: "Page load failed")
        }
    }

    override fun doUpdateVisitedHistory(
        view: WebView?,
        url: String?,
        isReload: Boolean,
    ) {
        super.doUpdateVisitedHistory(view, url, isReload)
        onNavStateCallback(view?.canGoBack() == true, view?.canGoForward() == true)
    }
}

class BrowserWebChromeClient(
    private val onProgress: (Int) -> Unit,
) : WebChromeClient() {
    private val _customView = MutableStateFlow<View?>(null)
    val customView: StateFlow<View?> = _customView.asStateFlow()
    private var callback: CustomViewCallback? = null

    override fun onProgressChanged(
        view: WebView?,
        newProgress: Int,
    ) {
        onProgress(newProgress)
    }

    override fun onShowCustomView(
        view: View?,
        callback: CustomViewCallback?,
    ) {
        if (view == null) {
            callback?.onCustomViewHidden()
            return
        }
        this.callback = callback
        _customView.value = view
    }

    override fun onHideCustomView() {
        hideCustomView()
    }

    fun hideCustomView() {
        val current = _customView.value
        _customView.value = null
        (current?.parent as? ViewGroup)?.removeView(current)
        callback?.onCustomViewHidden()
        callback = null
    }
}
