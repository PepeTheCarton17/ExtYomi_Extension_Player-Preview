package eu.kanade.domain.source.service

import eu.kanade.domain.source.interactor.SetMigrateSorting
import eu.kanade.tachiyomi.util.system.LocaleHelper
import mihon.domain.extensionrepo.model.ExtensionRepoUrl
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.core.common.preference.getEnum
import tachiyomi.domain.library.model.LibraryDisplayMode
import java.net.URLDecoder
import java.net.URLEncoder

class SourcePreferences(
    private val preferenceStore: PreferenceStore,
) {

    // Common options

    fun sourceDisplayMode() = preferenceStore.getObject(
        "pref_display_mode_catalogue",
        LibraryDisplayMode.default,
        LibraryDisplayMode.Serializer::serialize,
        LibraryDisplayMode.Serializer::deserialize,
    )

    fun enabledLanguages() = preferenceStore.getStringSet(
        "source_languages",
        LocaleHelper.getDefaultEnabledLanguages(),
    )

    fun showNsfwSource() = preferenceStore.getBoolean("show_nsfw_source", true)

    fun migrationSortingMode() = preferenceStore.getEnum(
        "pref_migration_sorting",
        SetMigrateSorting.Mode.ALPHABETICAL,
    )

    fun migrationSortingDirection() = preferenceStore.getEnum(
        "pref_migration_direction",
        SetMigrateSorting.Direction.ASCENDING,
    )

    fun animeExtensionRepos() = preferenceStore.getStringSet("anime_extension_repos", emptySet())

    fun mangaExtensionRepos() = preferenceStore.getStringSet("extension_repos", emptySet())

    // Novel extension repos (tsundoku / NovelSourcery format). Novels install through the manga
    // extension system, so MangaExtensionApi fetches these in addition to the manga repos.
    fun novelExtensionRepos() = preferenceStore.getStringSet("novel_extension_repos", emptySet())

    // LNReader-compatible JavaScript novel plugin repositories (index arrays of plugin descriptors).
    // These are separate from APK extension repos: they are downloaded and executed by the app's
    // QuickJS novel plugin runtime instead of being installed as APKs.
    fun novelJsPluginRepos() = preferenceStore.getStringSet("novel_js_plugin_repos", emptySet())

    // Mangayomi JS extension repositories (novel_index.json/index.json with sourceCodeUrl).
    fun novelMangayomiRepos() = preferenceStore.getStringSet("novel_mangayomi_repos", emptySet())

    // IReader repositories (js/js-index.min.json + self-contained sources-bundle.js).
    fun novelIReaderRepos() = preferenceStore.getStringSet("novel_ireader_repos", emptySet())

    // Shosetsu repositories (index.json + Lua scripts under src/<lang>/).
    fun novelShosetsuRepos() = preferenceStore.getStringSet("novel_shosetsu_repos", emptySet())

    // JavaScript plugins the user deliberately turned off. Installed plugins stay on disk so
    // enabling one again is instant and does not need a re-download.
    fun disabledNovelJsPlugins() = preferenceStore.getStringSet("novel_js_plugins_disabled", emptySet())

    /**
     * Base URL -> exact URL the user pasted. The repo tables keep only the canonical base, so
     * without this the Copy button invents `index.min.json` even when the user pasted `index.pb`.
     * This map is local-only: it never crosses the device-sync link.
     */
    private fun repoSourceUrls() = preferenceStore.getObject(
        key = "repo_source_urls",
        defaultValue = emptyMap<String, String>(),
        serializer = { urls ->
            urls.toSortedMap().entries.joinToString("\n") { (base, source) ->
                "${encodeUrlPart(base)}\t${encodeUrlPart(source)}"
            }
        },
        deserializer = { raw ->
            raw.lineSequence().mapNotNull { line ->
                val parts = line.split("\t", limit = 2)
                if (parts.size != 2) return@mapNotNull null
                runCatching { decodeUrlPart(parts[0]) to decodeUrlPart(parts[1]) }.getOrNull()
            }.toMap()
        },
    )

    fun rememberRepoSourceUrl(baseUrl: String, sourceUrl: String) {
        val key = ExtensionRepoUrl.normalize(baseUrl)
        if (key.isEmpty()) return
        repoSourceUrls().getAndSet { it + (key to sourceUrl.trim()) }
    }

    fun repoSourceUrl(baseUrl: String): String? {
        val key = ExtensionRepoUrl.normalize(baseUrl)
        val urls = repoSourceUrls().get()
        return urls[key] ?: urls[baseUrl] ?: urls[baseUrl.trim()]
    }

    /** Base URLs of repositories whose origin label is hidden in extension lists. */
    fun hiddenExtensionRepos() = preferenceStore.getStringSet("hidden_extension_repos", emptySet())

    /** Records the index a repo actually served, without overwriting the URL the user pasted. */
    fun rememberRepoSourceUrlIfAbsent(baseUrl: String, sourceUrl: String) {
        if (repoSourceUrl(baseUrl) == null) rememberRepoSourceUrl(baseUrl, sourceUrl)
    }

    /** Raw map snapshot for migrations that need to canonicalize keys and dedupe collisions. */
    fun snapshotRepoSourceUrls(): Map<String, String> = repoSourceUrls().get()

    fun replaceRepoSourceUrls(urls: Map<String, String>) {
        repoSourceUrls().set(urls)
    }

    // Per-source hoster priority overrides. The value is the comma separated keyword list, the
    // same format as the global player preference; absent means "use the global order".
    private fun hosterPriorityBySource() = preferenceStore.getObject(
        key = "hoster_priority_by_source",
        defaultValue = emptyMap<String, String>(),
        serializer = { map ->
            map.entries.joinToString("\n") { (source, value) -> "$source\t${encodeUrlPart(value)}" }
        },
        deserializer = { raw ->
            raw.lineSequence().mapNotNull { line ->
                val parts = line.split("\t", limit = 2)
                if (parts.size != 2) return@mapNotNull null
                runCatching { parts[0] to decodeUrlPart(parts[1]) }.getOrNull()
            }.toMap()
        },
    )

    private fun hosterDisabledBySource() = preferenceStore.getObject(
        key = "hoster_disabled_by_source",
        defaultValue = emptyMap<String, String>(),
        serializer = { map ->
            map.entries.joinToString("\n") { (source, value) -> "$source\t${encodeUrlPart(value)}" }
        },
        deserializer = { raw ->
            raw.lineSequence().mapNotNull { line ->
                val parts = line.split("\t", limit = 2)
                if (parts.size != 2) return@mapNotNull null
                runCatching { parts[0] to decodeUrlPart(parts[1]) }.getOrNull()
            }.toMap()
        },
    )

    fun hosterPriorityForSource(sourceId: Long): String? = hosterPriorityBySource().get()[sourceId.toString()]

    fun hosterDisabledForSource(sourceId: Long): String? = hosterDisabledBySource().get()[sourceId.toString()]

    fun rememberHosterPriorityForSource(sourceId: Long, order: String, disabled: String) {
        hosterPriorityBySource().getAndSet { it + (sourceId.toString() to order) }
        hosterDisabledBySource().getAndSet { it + (sourceId.toString() to disabled) }
    }

    fun forgetHosterPriorityForSource(sourceId: Long) {
        hosterPriorityBySource().getAndSet { it - sourceId.toString() }
        hosterDisabledBySource().getAndSet { it - sourceId.toString() }
    }

    fun forgetRepoSourceUrl(baseUrl: String) {
        val key = ExtensionRepoUrl.normalize(baseUrl)
        val trimmed = baseUrl.trim()
        repoSourceUrls().getAndSet { it - key - trimmed - baseUrl }
    }

    /**
     * Base URL -> signing key fingerprint for novel APK repositories. Novel repos are stored as
     * plain URLs, so their trust fingerprints live here instead of as mirror rows in the manga
     * extension repo table. This map is local-only: it never crosses the device-sync link.
     */
    private fun novelRepoFingerprintsByBaseUrl() = preferenceStore.getObject(
        key = "novel_repo_fingerprints",
        defaultValue = emptyMap<String, String>(),
        serializer = { fingerprints ->
            fingerprints.toSortedMap().entries.joinToString("\n") { (base, fingerprint) ->
                "${encodeUrlPart(base)}\t${encodeUrlPart(fingerprint)}"
            }
        },
        deserializer = { raw ->
            raw.lineSequence().mapNotNull { line ->
                val parts = line.split("\t", limit = 2)
                if (parts.size != 2) return@mapNotNull null
                runCatching { decodeUrlPart(parts[0]) to decodeUrlPart(parts[1]) }.getOrNull()
            }.toMap()
        },
    )

    fun rememberNovelRepoFingerprint(baseUrl: String, fingerprint: String) {
        val key = ExtensionRepoUrl.normalize(baseUrl)
        val value = fingerprint.trim()
        if (key.isEmpty() || value.isEmpty()) return
        novelRepoFingerprintsByBaseUrl().getAndSet { it + (key to value) }
    }

    fun forgetNovelRepoFingerprint(baseUrl: String) {
        val key = ExtensionRepoUrl.normalize(baseUrl)
        val trimmed = baseUrl.trim()
        novelRepoFingerprintsByBaseUrl().getAndSet { it - key - trimmed - baseUrl }
    }

    fun novelRepoFingerprints(): Set<String> =
        novelRepoFingerprintsByBaseUrl().get().values.filter { it.isNotBlank() }.toSet()

    fun snapshotNovelRepoFingerprints(): Map<String, String> = novelRepoFingerprintsByBaseUrl().get()

    private fun encodeUrlPart(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun decodeUrlPart(value: String): String = URLDecoder.decode(value, "UTF-8")

    fun trustedExtensions() = preferenceStore.getStringSet(
        Preference.appStateKey("trusted_extensions"),
        emptySet(),
    )

    /**
     * Local origin repo per installed extension package (`pkg=normalizedRepoUrl`). Kept so an
     * update check against another repository cannot relabel the installed extension or make its
     * row jump between repositories.
     */
    private fun installedExtensionOrigins() = preferenceStore.getStringSet(
        Preference.appStateKey("installed_extension_origins"),
        emptySet(),
    )

    fun installedExtensionOrigin(pkgName: String): String? {
        if (pkgName.isBlank()) return null
        val prefix = "$pkgName="
        return installedExtensionOrigins().get().firstOrNull { it.startsWith(prefix) }
            ?.substringAfter('=')
            ?.takeIf { it.isNotBlank() }
    }

    fun rememberInstalledExtensionOrigin(pkgName: String, repoUrl: String?) {
        if (pkgName.isBlank()) return
        val normalized = repoUrl?.let { ExtensionRepoUrl.normalize(it) }.orEmpty()
        if (normalized.isBlank()) return
        val prefix = "$pkgName="
        installedExtensionOrigins().getAndSet { origins ->
            origins.filterNot { it.startsWith(prefix) }.toMutableSet().also {
                it += prefix + normalized
            }
        }
    }

    fun forgetInstalledExtensionOrigin(pkgName: String) {
        if (pkgName.isBlank()) return
        val prefix = "$pkgName="
        installedExtensionOrigins().getAndSet { origins ->
            origins.filterNot { it.startsWith(prefix) }.toMutableSet()
        }
    }

    fun globalSearchFilterState() = preferenceStore.getBoolean(
        Preference.appStateKey("has_filters_toggle_state"),
        false,
    )

    // Remembers the last-used global-search source filter (Pinned vs All) so global search opens with
    // the user's choice next time. Defaults to Pinned to keep upstream's "don't spam every source".
    fun globalSearchPinnedOnly() = preferenceStore.getBoolean("global_search_pinned_only", true)

    // Mixture Sources

    fun disabledAnimeSources() = preferenceStore.getStringSet("hidden_anime_catalogues", emptySet())
    fun disabledMangaSources() = preferenceStore.getStringSet("hidden_catalogues", emptySet())

    fun incognitoAnimeExtensions() = preferenceStore.getStringSet("incognito_anime_extensions", emptySet())
    fun incognitoMangaExtensions() = preferenceStore.getStringSet("incognito_manga_extensions", emptySet())

    fun pinnedAnimeSources() = preferenceStore.getStringSet("pinned_anime_catalogues", emptySet())
    fun pinnedMangaSources() = preferenceStore.getStringSet("pinned_catalogues", emptySet())

    // Ordered, comma-separated source ids that are searched first (in order) during migration.
    fun migrationSourcePriorityAnime() = preferenceStore.getString("migration_source_priority_anime", "")
    fun migrationSourcePriorityManga() = preferenceStore.getString("migration_source_priority_manga", "")

    // Source ids and language codes to SKIP (not search) during migration.
    fun migrationExcludedSourcesAnime() = preferenceStore.getStringSet("migration_excluded_anime", emptySet())
    fun migrationExcludedSourcesManga() = preferenceStore.getStringSet("migration_excluded_manga", emptySet())
    fun migrationExcludedLanguagesAnime() = preferenceStore.getStringSet("migration_excluded_lang_anime", emptySet())
    fun migrationExcludedLanguagesManga() = preferenceStore.getStringSet("migration_excluded_lang_manga", emptySet())

    fun lastUsedAnimeSource() = preferenceStore.getLong(
        Preference.appStateKey("last_anime_catalogue_source"),
        -1,
    )
    fun lastUsedMangaSource() = preferenceStore.getLong(
        Preference.appStateKey("last_catalogue_source"),
        -1,
    )

    fun animeExtensionUpdatesCount() = preferenceStore.getInt("animeext_updates_count", 0)
    fun mangaExtensionUpdatesCount() = preferenceStore.getInt("ext_updates_count", 0)

    fun hideInAnimeLibraryItems() = preferenceStore.getBoolean(
        "browse_hide_in_anime_library_items",
        false,
    )

    fun hideInMangaLibraryItems() = preferenceStore.getBoolean(
        "browse_hide_in_library_items",
        false,
    )

    // SY -->

    // fun enableSourceBlacklist() = preferenceStore.getBoolean("eh_enable_source_blacklist", true)

    // fun sourcesTabCategories() = preferenceStore.getStringSet("sources_tab_categories", mutableSetOf())

    // fun sourcesTabCategoriesFilter() = preferenceStore.getBoolean("sources_tab_categories_filter", false)

    // fun sourcesTabSourcesInCategories() = preferenceStore.getStringSet("sources_tab_source_categories", mutableSetOf())

    fun dataSaver() = preferenceStore.getEnum("data_saver", DataSaver.NONE)

    fun dataSaverIgnoreJpeg() = preferenceStore.getBoolean("ignore_jpeg", false)

    fun dataSaverIgnoreGif() = preferenceStore.getBoolean("ignore_gif", true)

    fun dataSaverImageQuality() = preferenceStore.getInt("data_saver_image_quality", 80)

    fun dataSaverImageFormatJpeg() = preferenceStore.getBoolean(
        "data_saver_image_format_jpeg",
        false,
    )

    fun dataSaverServer() = preferenceStore.getString("data_saver_server", "")

    fun dataSaverColorBW() = preferenceStore.getBoolean("data_saver_color_bw", false)

    fun dataSaverExcludedSources() = preferenceStore.getStringSet("data_saver_excluded", emptySet())

    fun dataSaverDownloader() = preferenceStore.getBoolean("data_saver_downloader", true)

    enum class DataSaver {
        NONE,
        BANDWIDTH_HERO,
        WSRV_NL,
        RESMUSH_IT,
    }
    // SY <--
}
