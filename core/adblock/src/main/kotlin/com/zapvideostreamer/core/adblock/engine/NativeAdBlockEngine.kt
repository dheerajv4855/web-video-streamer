package com.zapvideostreamer.core.adblock.engine

internal class NativeAdBlockEngine private constructor(
    private var handle: Long,
) : AutoCloseable {
    fun loadFilterList(rules: String): Boolean {
        checkOpen()
        return nativeLoadFilterList(handle, rules)
    }

    fun loadResources(resourcesJson: String): Boolean {
        checkOpen()
        return nativeLoadResources(handle, resourcesJson)
    }

    fun checkNetworkRequest(
        url: String,
        sourceUrl: String,
        requestType: String,
        method: String,
    ): String? {
        if (handle == 0L) return null
        return nativeCheckNetworkRequest(handle, url, sourceUrl, requestType, method)
    }

    fun getCosmeticResources(url: String): String? {
        if (handle == 0L) return null
        return nativeGetCosmeticResources(handle, url)
    }

    fun hiddenClassIdSelectors(
        classesJson: String,
        idsJson: String,
        exceptionsJson: String,
    ): String? {
        if (handle == 0L) return null
        return nativeHiddenClassIdSelectors(handle, classesJson, idsJson, exceptionsJson)
    }

    fun serialize(): ByteArray? {
        if (handle == 0L) return null
        return nativeSerialize(handle)
    }

    fun deserialize(data: ByteArray): Boolean {
        checkOpen()
        return nativeDeserialize(handle, data)
    }

    private fun checkOpen() {
        check(handle != 0L) { "Adblock native engine is closed" }
    }

    override fun close() {
        if (handle != 0L) {
            nativeDestroy(handle)
            handle = 0L
        }
    }

    companion object {
        private val libraryLoaded: Boolean = runCatching { System.loadLibrary("wvc_adblock") }.isSuccess

        val isAvailable: Boolean
            get() = libraryLoaded

        fun create(): NativeAdBlockEngine {
            check(libraryLoaded) { "wvc_adblock native library is unavailable" }
            return NativeAdBlockEngine(nativeCreate())
        }

        @JvmStatic
        private external fun nativeCreate(): Long

        @JvmStatic
        private external fun nativeDestroy(handle: Long)

        @JvmStatic
        private external fun nativeLoadFilterList(
            handle: Long,
            rules: String,
        ): Boolean

        @JvmStatic
        private external fun nativeLoadResources(
            handle: Long,
            resourcesJson: String,
        ): Boolean

        @JvmStatic
        private external fun nativeCheckNetworkRequest(
            handle: Long,
            url: String,
            sourceUrl: String,
            requestType: String,
            method: String,
        ): String?

        @JvmStatic
        private external fun nativeGetCosmeticResources(
            handle: Long,
            url: String,
        ): String?

        @JvmStatic
        private external fun nativeHiddenClassIdSelectors(
            handle: Long,
            classesJson: String,
            idsJson: String,
            exceptionsJson: String,
        ): String?

        @JvmStatic
        private external fun nativeSerialize(handle: Long): ByteArray?

        @JvmStatic
        private external fun nativeDeserialize(
            handle: Long,
            data: ByteArray,
        ): Boolean
    }
}
