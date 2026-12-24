package com.zapvideostreamer.core.adblock.filters

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileFilterListCacheTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun storesListsMetadataAndEngineCache() {
        val cache = FileFilterListCache(temporaryFolder.newFolder("adblock-cache"))

        assertThat(cache.readList("easylist")).isNull()
        assertThat(cache.readMetadata("easylist")).isNull()
        assertThat(cache.readEngine()).isNull()
        assertThat(cache.readEngineKey()).isNull()

        cache.writeList("easylist", "||ads.example^\n")
        cache.writeMetadata(
            "easylist",
            FilterListCacheMetadata(
                etag = "\"etag-1\"",
                lastModified = "LM",
                fetchedAtMillis = 1234L,
                ruleCount = 1,
            ),
        )
        cache.writeEngine(byteArrayOf(1, 2, 3))
        cache.writeEngineKey("key-1")

        assertThat(cache.readList("easylist")).isEqualTo("||ads.example^\n")
        val metadata = cache.readMetadata("easylist")
        assertThat(metadata).isNotNull()
        assertThat(metadata!!.etag).isEqualTo("\"etag-1\"")
        assertThat(metadata.lastModified).isEqualTo("LM")
        assertThat(metadata.fetchedAtMillis).isEqualTo(1234L)
        assertThat(metadata.ruleCount).isEqualTo(1)
        assertThat(cache.readEngine()).isEqualTo(byteArrayOf(1, 2, 3))
        assertThat(cache.readEngineKey()).isEqualTo("key-1")

        cache.clearEngine()
        assertThat(cache.readEngine()).isNull()
        assertThat(cache.readEngineKey()).isNull()
    }

    @Test
    fun persistsAcrossCacheInstances() {
        val directory = temporaryFolder.newFolder("persistent")
        FileFilterListCache(directory).apply {
            writeList("ubo", "||ads.example^")
            writeMetadata("ubo", FilterListCacheMetadata(fetchedAtMillis = 42L, ruleCount = 1))
            writeEngine(byteArrayOf(9))
            writeEngineKey("k")
        }

        val reopened = FileFilterListCache(directory)
        assertThat(reopened.readList("ubo")).isEqualTo("||ads.example^")
        assertThat(reopened.readMetadata("ubo")?.fetchedAtMillis).isEqualTo(42L)
        assertThat(reopened.readEngine()).isEqualTo(byteArrayOf(9))
        assertThat(reopened.readEngineKey()).isEqualTo("k")
    }
}
