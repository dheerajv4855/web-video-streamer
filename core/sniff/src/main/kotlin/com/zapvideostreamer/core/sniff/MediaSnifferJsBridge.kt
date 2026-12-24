package com.zapvideostreamer.core.sniff

import android.webkit.JavascriptInterface

class MediaSnifferJsBridge(
    private val onReport: (String) -> Unit,
) {
    @JavascriptInterface
    fun report(payload: String) {
        if (payload.length > MAX_PAYLOAD_LENGTH) return
        onReport(payload)
    }

    companion object {
        private const val MAX_PAYLOAD_LENGTH = 128 * 1024
    }
}
