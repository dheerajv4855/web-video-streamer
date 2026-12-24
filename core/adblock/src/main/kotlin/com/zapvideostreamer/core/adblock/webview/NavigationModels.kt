package com.zapvideostreamer.core.adblock.webview

enum class NavigationBlockReason {
    NON_WEB_SCHEME,
    AD_RULE,
}

data class NavigationDecision(
    val allowed: Boolean,
    val reason: NavigationBlockReason? = null,
    val blockedUrl: String? = null,
    val rewrittenUrl: String? = null,
) {
    companion object {
        fun allow(rewrittenUrl: String? = null): NavigationDecision =
            NavigationDecision(allowed = true, rewrittenUrl = rewrittenUrl)

        fun block(
            reason: NavigationBlockReason,
            url: String,
        ): NavigationDecision = NavigationDecision(allowed = false, reason = reason, blockedUrl = url)
    }
}
