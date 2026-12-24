package com.zapvideostreamer.core.adblock.engine

data class BlockDecision(
    val blocked: Boolean,
    val important: Boolean = false,
    val exception: Boolean = false,
    val rewrittenUrl: String? = null,
) {
    companion object {
        val Allow = BlockDecision(blocked = false)
    }
}

data class CosmeticResources(
    val hideSelectors: List<String> = emptyList(),
    val proceduralActions: List<String> = emptyList(),
    val exceptions: List<String> = emptyList(),
    val injectedScript: String = "",
    val generichide: Boolean = false,
) {
    val isEmpty: Boolean
        get() =
            hideSelectors.isEmpty() &&
                injectedScript.isBlank()

    fun css(): String = CosmeticCss.build(hideSelectors)

    companion object {
        val Empty = CosmeticResources()
    }
}

object CosmeticCss {
    private val UNSAFE_CHARACTERS = setOf('\n', '\r', '{', '}')

    fun build(selectors: Iterable<String>): String =
        selectors
            .asSequence()
            .map { it.trim() }
            .filter { selector -> selector.isNotEmpty() && selector.none { it in UNSAFE_CHARACTERS } }
            .distinct()
            .joinToString("\n") { selector -> "$selector { display: none !important; }" }
}

interface AdBlockEngine : AutoCloseable {
    val isAvailable: Boolean

    fun loadFilterList(rules: String): Boolean

    fun loadResources(resourcesJson: String): Boolean

    fun checkNetworkRequest(
        url: String,
        sourceUrl: String,
        requestType: String,
        method: String = "GET",
    ): BlockDecision

    fun cosmeticResources(url: String): CosmeticResources

    fun hiddenClassIdSelectors(
        classes: List<String>,
        ids: List<String>,
        exceptions: Set<String>,
    ): List<String>

    fun serialize(): ByteArray?

    fun deserialize(data: ByteArray): Boolean

    override fun close() = Unit
}

fun createAdBlockEngine(): AdBlockEngine =
    if (NativeAdBlockEngine.isAvailable) {
        runCatching { RustAdBlockEngine() }.getOrElse { UnavailableAdBlockEngine }
    } else {
        UnavailableAdBlockEngine
    }
