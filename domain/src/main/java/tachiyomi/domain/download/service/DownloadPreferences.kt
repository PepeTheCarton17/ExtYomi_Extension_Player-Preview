package tachiyomi.domain.download.service

import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum

class DownloadPreferences(
    private val preferenceStore: PreferenceStore,
) {

    fun downloadOnlyOverWifi() = preferenceStore.getBoolean(
        "pref_download_only_over_wifi_key",
        true,
    )

    fun addDownloadsAsLocalSource() = preferenceStore.getBoolean(
        "pref_add_downloads_as_local_source",
        false,
    )

    fun includeHashInDownloadFilenames() = preferenceStore.getBoolean(
        "pref_download_filename_hash_key",
        true,
    )

    fun downloadedEpisodeColumns() = preferenceStore.getInt("downloaded_episode_columns", 1)

    fun downloadedEpisodeCardOverlay() = preferenceStore.getBoolean(
        "downloaded_episode_card_overlay",
        true,
    )

    fun downloadedChapterColumns() = preferenceStore.getInt("downloaded_chapter_columns", 1)

    fun downloadedChapterCardOverlay() = preferenceStore.getBoolean(
        "downloaded_chapter_card_overlay",
        true,
    )

    /**
     * When episodes queued by the library update may download, on top of [downloadOnlyOverWifi]:
     * [tachiyomi.domain.library.service.LibraryPreferences.DEVICE_NETWORK_NOT_METERED] and/or
     * [tachiyomi.domain.library.service.LibraryPreferences.DEVICE_CHARGING].
     */
    fun autoDownloadDeviceRestrictions() = preferenceStore.getStringSet(
        "auto_download_device_restrictions",
        emptySet(),
    )

    fun parallelDownloadsAnySource() = preferenceStore.getBoolean(
        "download_parallel_any_source",
        true,
    )

    fun retryWithFreshLink() = preferenceStore.getBoolean(
        "download_retry_fresh_link",
        true,
    )

    fun tryOtherServers() = preferenceStore.getBoolean(
        "download_try_other_servers",
        true,
    )

    fun downloadReadAhead() = preferenceStore.getBoolean(
        "download_read_ahead",
        true,
    )

    fun convertDownloads() = preferenceStore.getBoolean("download_convert", false)

    fun conversionPreset() = preferenceStore.getEnum(
        "download_convert_preset",
        DownloadConversionPreset.AUTOMATIC,
    )

    fun convertedContainer() = preferenceStore.getEnum(
        "download_convert_container",
        DownloadContainer.MP4,
    )

    fun convertedVideoCodec() = preferenceStore.getEnum(
        "download_convert_video_codec",
        DownloadVideoCodec.ORIGINAL,
    )

    /** Highest height a converted video keeps, 0 for its own. Videos are never upscaled. */
    fun convertedMaxHeight() = preferenceStore.getInt("download_convert_max_height", 0)

    fun convertedQuality() = preferenceStore.getEnum(
        "download_convert_quality",
        DownloadConversionQuality.BALANCED,
    )

    fun convertedAudio() = preferenceStore.getEnum(
        "download_convert_audio",
        DownloadAudioFormat.ORIGINAL,
    )

    fun deleteOriginalAfterConverting() = preferenceStore.getBoolean(
        "download_convert_delete_original",
        true,
    )

    fun videoDownloadQuality() = preferenceStore.getInt("video_download_quality", 0)

    fun useExternalDownloader() = preferenceStore.getBoolean("use_external_downloader", false)

    fun externalDownloaderSelection() = preferenceStore.getString(
        "external_downloader_selection",
        "",
    )

    fun saveChaptersAsCBZ() = preferenceStore.getBoolean("save_chapter_as_cbz", true)

    fun splitTallImages() = preferenceStore.getBoolean("split_tall_images", true)

    fun autoDownloadWhileReading() = preferenceStore.getInt("auto_download_while_reading", 0)
    fun autoDownloadWhileWatching() = preferenceStore.getInt("auto_download_while_watching", 0)

    fun removeAfterReadSlots() = preferenceStore.getInt("remove_after_read_slots", -1)

    fun removeAfterMarkedAsRead() = preferenceStore.getBoolean(
        "pref_remove_after_marked_as_read_key",
        false,
    )

    fun removeBookmarkedChapters() = preferenceStore.getBoolean("pref_remove_bookmarked", false)

    fun downloadFillermarkedItems() = preferenceStore.getBoolean("pref_download_fillermarked", false)

    fun removeExcludeCategories() = preferenceStore.getStringSet(
        REMOVE_EXCLUDE_MANGA_CATEGORIES_PREF_KEY,
        emptySet(),
    )
    fun removeExcludeAnimeCategories() = preferenceStore.getStringSet(
        REMOVE_EXCLUDE_ANIME_CATEGORIES_PREF_KEY,
        emptySet(),
    )

    fun removeExcludeNovelCategories() = preferenceStore.getStringSet(
        REMOVE_EXCLUDE_NOVEL_CATEGORIES_PREF_KEY,
        emptySet(),
    )

    fun downloadNewChapters() = preferenceStore.getBoolean("download_new", false)
    fun downloadNewEpisodes() = preferenceStore.getBoolean("download_new_episode", false)
    fun downloadNewNovelChapters() = preferenceStore.getBoolean("download_new_novel_chapter", false)

    fun downloadNewChapterCategories() = preferenceStore.getStringSet(
        DOWNLOAD_NEW_MANGA_CATEGORIES_PREF_KEY,
        emptySet(),
    )
    fun downloadNewEpisodeCategories() = preferenceStore.getStringSet(
        DOWNLOAD_NEW_ANIME_CATEGORIES_PREF_KEY,
        emptySet(),
    )

    fun downloadNewChapterCategoriesExclude() = preferenceStore.getStringSet(
        DOWNLOAD_NEW_MANGA_CATEGORIES_EXCLUDE_PREF_KEY,
        emptySet(),
    )
    fun downloadNewEpisodeCategoriesExclude() = preferenceStore.getStringSet(
        DOWNLOAD_NEW_ANIME_CATEGORIES_EXCLUDE_PREF_KEY,
        emptySet(),
    )

    fun downloadNewNovelChapterCategories() = preferenceStore.getStringSet(
        DOWNLOAD_NEW_NOVEL_CATEGORIES_PREF_KEY,
        emptySet(),
    )
    fun downloadNewNovelChapterCategoriesExclude() = preferenceStore.getStringSet(
        DOWNLOAD_NEW_NOVEL_CATEGORIES_EXCLUDE_PREF_KEY,
        emptySet(),
    )

    fun numberOfDownloads() = preferenceStore.getInt("download_slots", 5)
    fun downloadSpeedLimit() = preferenceStore.getInt("download_speed_limit", 0)

    fun parallelSourceLimit() = preferenceStore.getInt("download_parallel_source_limit", 5)
    fun parallelPageLimit() = preferenceStore.getInt("download_parallel_page_limit", 5)

    fun downloadNewUnreadChaptersOnly() = preferenceStore.getBoolean("download_new_unread_chapters_only", false)
    fun downloadNewUnseenEpisodesOnly() = preferenceStore.getBoolean("download_new_unread_episodes_only", false)

    companion object {
        private const val REMOVE_EXCLUDE_MANGA_CATEGORIES_PREF_KEY = "remove_exclude_categories"
        private const val REMOVE_EXCLUDE_ANIME_CATEGORIES_PREF_KEY = "remove_exclude_anime_categories"
        private const val DOWNLOAD_NEW_MANGA_CATEGORIES_PREF_KEY = "download_new_categories"
        private const val DOWNLOAD_NEW_ANIME_CATEGORIES_PREF_KEY = "download_new_anime_categories"
        private const val REMOVE_EXCLUDE_NOVEL_CATEGORIES_PREF_KEY = "remove_exclude_novel_categories"
        private const val DOWNLOAD_NEW_NOVEL_CATEGORIES_PREF_KEY = "download_new_novel_categories"
        private const val DOWNLOAD_NEW_NOVEL_CATEGORIES_EXCLUDE_PREF_KEY = "download_new_novel_categories_exclude"
        private const val DOWNLOAD_NEW_MANGA_CATEGORIES_EXCLUDE_PREF_KEY = "download_new_categories_exclude"
        private const val DOWNLOAD_NEW_ANIME_CATEGORIES_EXCLUDE_PREF_KEY = "download_new_anime_categories_exclude"

        val mangaCategoryPreferenceKeys = setOf(
            REMOVE_EXCLUDE_MANGA_CATEGORIES_PREF_KEY,
            DOWNLOAD_NEW_MANGA_CATEGORIES_PREF_KEY,
            DOWNLOAD_NEW_MANGA_CATEGORIES_EXCLUDE_PREF_KEY,
        )
        val animeCategoryPreferenceKeys = setOf(
            REMOVE_EXCLUDE_ANIME_CATEGORIES_PREF_KEY,
            DOWNLOAD_NEW_ANIME_CATEGORIES_PREF_KEY,
            DOWNLOAD_NEW_ANIME_CATEGORIES_EXCLUDE_PREF_KEY,
        )
        val novelCategoryPreferenceKeys = setOf(
            REMOVE_EXCLUDE_NOVEL_CATEGORIES_PREF_KEY,
            DOWNLOAD_NEW_NOVEL_CATEGORIES_PREF_KEY,
            DOWNLOAD_NEW_NOVEL_CATEGORIES_EXCLUDE_PREF_KEY,
        )
        val categoryPreferenceKeys =
            mangaCategoryPreferenceKeys + animeCategoryPreferenceKeys + novelCategoryPreferenceKeys
    }
}
