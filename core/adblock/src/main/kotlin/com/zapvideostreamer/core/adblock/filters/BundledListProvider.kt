package com.zapvideostreamer.core.adblock.filters

import android.content.res.AssetManager

fun interface BundledListProvider {
    fun read(assetPath: String): String?
}

class AndroidAssetBundledListProvider(
    private val assets: AssetManager,
) : BundledListProvider {
    override fun read(assetPath: String): String? =
        runCatching {
            assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrNull()
}
