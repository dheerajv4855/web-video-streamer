package com.zapvideostreamer.core.adblock

import com.zapvideostreamer.core.adblock.engine.AdBlockEngine
import com.zapvideostreamer.core.adblock.engine.BlockDecision
import com.zapvideostreamer.core.adblock.engine.CosmeticResources

class FakeAdBlockEngine(
    override var isAvailable: Boolean = true,
) : AdBlockEngine {
    var loadedRules: String = ""
    var loadedResources: String = ""
    var loadCalls: Int = 0
    var loadResourcesCalls: Int = 0
    var serializeCalls: Int = 0
    var deserializeCalls: Int = 0
    var networkHandler: (String, String, String, String) -> BlockDecision = { _, _, _, _ -> BlockDecision.Allow }
    var cosmeticHandler: (String) -> CosmeticResources = { CosmeticResources.Empty }
    var genericSelectorsHandler: (List<String>, List<String>, Set<String>) -> List<String> = { _, _, _ -> emptyList() }

    override fun loadFilterList(rules: String): Boolean {
        loadCalls++
        if (!isAvailable) return false
        loadedRules = rules
        return true
    }

    override fun loadResources(resourcesJson: String): Boolean {
        loadResourcesCalls++
        loadedResources = resourcesJson
        return true
    }

    override fun checkNetworkRequest(
        url: String,
        sourceUrl: String,
        requestType: String,
        method: String,
    ): BlockDecision = if (isAvailable) networkHandler(url, sourceUrl, requestType, method) else BlockDecision.Allow

    override fun cosmeticResources(url: String): CosmeticResources =
        if (isAvailable) cosmeticHandler(url) else CosmeticResources.Empty

    override fun hiddenClassIdSelectors(
        classes: List<String>,
        ids: List<String>,
        exceptions: Set<String>,
    ): List<String> = if (isAvailable) genericSelectorsHandler(classes, ids, exceptions) else emptyList()

    override fun serialize(): ByteArray? {
        serializeCalls++
        return loadedRules.toByteArray(Charsets.UTF_8)
    }

    override fun deserialize(data: ByteArray): Boolean {
        deserializeCalls++
        loadedRules = data.toString(Charsets.UTF_8)
        return true
    }

    override fun close() = Unit
}
