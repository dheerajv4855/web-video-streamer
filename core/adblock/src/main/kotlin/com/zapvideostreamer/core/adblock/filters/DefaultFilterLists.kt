package com.zapvideostreamer.core.adblock.filters

object DefaultFilterLists {
    val all: List<FilterListDescriptor> =
        listOf(
            FilterListDescriptor(
                id = "easylist",
                title = "EasyList",
                description = "Primary ad blocking list",
                url = "https://easylist.to/easylist/easylist.txt",
                category = FilterListCategory.ADS,
                enabledByDefault = true,
                bundledAssetPath = "adblock/filters/easylist.txt",
            ),
            FilterListDescriptor(
                id = "easyprivacy",
                title = "EasyPrivacy",
                description = "Tracker and analytics blocking",
                url = "https://easylist.to/easylist/easyprivacy.txt",
                category = FilterListCategory.PRIVACY,
                enabledByDefault = true,
                bundledAssetPath = "adblock/filters/easyprivacy.txt",
            ),
            FilterListDescriptor(
                id = "ubo-filters",
                title = "uBlock Origin filters",
                description = "uBO default network and cosmetic rules",
                url = "https://raw.githubusercontent.com/uBlockOrigin/uAssets/master/filters/filters.txt",
                category = FilterListCategory.ADS,
                enabledByDefault = true,
                bundledAssetPath = "adblock/filters/ubo-filters.txt",
            ),
            FilterListDescriptor(
                id = "brave-firstparty",
                title = "Brave first-party",
                description = "Brave first-party ad and tracker rules",
                url = "https://raw.githubusercontent.com/brave/adblock-lists/master/brave-lists/brave-firstparty.txt",
                category = FilterListCategory.ADS,
                enabledByDefault = true,
                bundledAssetPath = "adblock/filters/brave-firstparty.txt",
            ),
        )

    fun findById(id: String): FilterListDescriptor? = all.firstOrNull { it.id == id }
}
