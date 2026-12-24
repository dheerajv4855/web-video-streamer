package com.zapvideostreamer.app.browser

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebViewDatabase
import com.zapvideostreamer.core.adblock.shields.SiteHost

class SiteDataManager(
    private val context: Context,
) {
    fun cookieNames(hostOrUrl: String): List<String> {
        val host = SiteHost.key(hostOrUrl)
        val raw =
            if (host.isBlank()) {
                ""
            } else {
                CookieManager.getInstance().getCookie("https://$host").orEmpty()
            }
        return raw
            .split(';')
            .map { it.trim().substringBefore('=') }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    fun clearSiteData(hostOrUrl: String) {
        val host = SiteHost.key(hostOrUrl)
        if (host.isBlank()) return
        val cookieManager = CookieManager.getInstance()
        val domains = listOf(host, ".$host", "www.$host", ".www.$host")
        listOf("https://$host", "http://$host").forEach { origin ->
            val raw = cookieManager.getCookie(origin).orEmpty()
            val names =
                raw
                    .split(';')
                    .map { it.trim().substringBefore('=') }
                    .filter { it.isNotEmpty() }
                    .distinct()
            names.forEach { name ->
                domains.forEach { domain ->
                    cookieManager.setCookie(origin, "$name=; Max-Age=0; path=/; domain=$domain")
                }
            }
        }
        val webStorage = WebStorage.getInstance()
        listOf("https://$host", "http://$host", "https://www.$host", "http://www.$host").forEach {
            webStorage.deleteOrigin(it)
        }
        cookieManager.flush()
    }

    fun clearAllSiteData() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.removeAllCookies(null)
        cookieManager.flush()
        WebStorage.getInstance().deleteAllData()
    }

    @Suppress("DEPRECATION")
    fun clearPrivateBrowsingData() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.removeAllCookies(null)
        cookieManager.flush()
        WebStorage.getInstance().deleteAllData()
        val database = WebViewDatabase.getInstance(context)
        database.clearFormData()
        database.clearHttpAuthUsernamePassword()
    }
}
