package com.zapvideostreamer.core.adblock.engine

import org.json.JSONArray
import org.json.JSONObject

class RustAdBlockEngine internal constructor(
    private val native: NativeAdBlockEngine = NativeAdBlockEngine.create(),
) : AdBlockEngine {
    override val isAvailable: Boolean = true

    override fun loadFilterList(rules: String): Boolean =
        runCatching { native.loadFilterList(rules) }.getOrDefault(false)

    override fun loadResources(resourcesJson: String): Boolean =
        runCatching { native.loadResources(resourcesJson) }.getOrDefault(false)

    override fun checkNetworkRequest(
        url: String,
        sourceUrl: String,
        requestType: String,
        method: String,
    ): BlockDecision {
        val raw =
            runCatching { native.checkNetworkRequest(url, sourceUrl, requestType, method) }.getOrNull()
                ?: return BlockDecision.Allow
        return runCatching {
            val json = JSONObject(raw)
            BlockDecision(
                blocked = json.optBoolean("blocked", false),
                important = json.optBoolean("important", false),
                exception = json.optBoolean("exception", false),
                rewrittenUrl = json.optStringOrNull("rewritten_url"),
            )
        }.getOrDefault(BlockDecision.Allow)
    }

    override fun cosmeticResources(url: String): CosmeticResources {
        val raw = runCatching { native.getCosmeticResources(url) }.getOrNull() ?: return CosmeticResources.Empty
        return runCatching {
            val json = JSONObject(raw)
            CosmeticResources(
                hideSelectors = json.optJSONArray("hide_selectors").toStringList(),
                proceduralActions = json.optJSONArray("procedural_actions").toStringList(),
                exceptions = json.optJSONArray("exceptions").toStringList(),
                injectedScript = json.optString("injected_script", ""),
                generichide = json.optBoolean("generichide", false),
            )
        }.getOrDefault(CosmeticResources.Empty)
    }

    override fun hiddenClassIdSelectors(
        classes: List<String>,
        ids: List<String>,
        exceptions: Set<String>,
    ): List<String> {
        val raw =
            runCatching {
                native.hiddenClassIdSelectors(
                    classesJson = JSONArray(classes).toString(),
                    idsJson = JSONArray(ids).toString(),
                    exceptionsJson = JSONArray(exceptions.toList()).toString(),
                )
            }.getOrNull() ?: return emptyList()
        return runCatching { JSONArray(raw).toStringList() }.getOrDefault(emptyList())
    }

    override fun serialize(): ByteArray? = runCatching { native.serialize() }.getOrNull()

    override fun deserialize(data: ByteArray): Boolean = runCatching { native.deserialize(data) }.getOrDefault(false)

    override fun close() {
        native.close()
    }
}

object UnavailableAdBlockEngine : AdBlockEngine {
    override val isAvailable: Boolean = false

    override fun loadFilterList(rules: String): Boolean = false

    override fun loadResources(resourcesJson: String): Boolean = false

    override fun checkNetworkRequest(
        url: String,
        sourceUrl: String,
        requestType: String,
        method: String,
    ): BlockDecision = BlockDecision.Allow

    override fun cosmeticResources(url: String): CosmeticResources = CosmeticResources.Empty

    override fun hiddenClassIdSelectors(
        classes: List<String>,
        ids: List<String>,
        exceptions: Set<String>,
    ): List<String> = emptyList()

    override fun serialize(): ByteArray? = null

    override fun deserialize(data: ByteArray): Boolean = false
}

private fun JSONObject.optStringOrNull(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key).takeIf { it.isNotEmpty() }
}

private fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { index ->
        if (isNull(index)) null else optString(index).takeIf { it.isNotEmpty() }
    }
}
