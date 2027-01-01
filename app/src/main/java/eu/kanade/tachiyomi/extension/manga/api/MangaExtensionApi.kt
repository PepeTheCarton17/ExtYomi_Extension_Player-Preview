package eu.kanade.tachiyomi.extension.manga.api

import android.content.Context
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionUpdateNotifier
import eu.kanade.tachiyomi.extension.api.ExtensionIndexPbDto
import eu.kanade.tachiyomi.extension.api.decompressIfGzipped
import eu.kanade.tachiyomi.extension.api.extensionLanguage
import eu.kanade.tachiyomi.extension.manga.MangaExtensionManager
import eu.kanade.tachiyomi.extension.manga.model.MangaExtension
import eu.kanade.tachiyomi.extension.manga.util.MangaExtensionLoader
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.decodeFromJsonResponse
import eu.kanade.tachiyomi.network.parseAs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.protobuf.ProtoBuf
import logcat.LogPriority
import mihon.domain.extensionrepo.manga.interactor.GetMangaExtensionRepo
import mihon.domain.extensionrepo.manga.interactor.UpdateMangaExtensionRepo
import mihon.domain.extensionrepo.manga.repository.MangaExtensionRepoRepository
import mihon.domain.extensionrepo.model.ExtensionRepo
import mihon.domain.extensionrepo.model.ExtensionRepoUrl
import mihon.domain.extensionrepo.service.ExtensionRepoService
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.injectLazy
import java.time.Instant
import kotlin.time.Duration.Companion.days

private val JSDELIVR_GH_REGEX =
    Regex("""^https?://cdn\.jsdelivr\.net/gh/([^/]+)/([^@/]+)@([^/]+)/(.+)$""")

internal class MangaExtensionApi {

    private val networkService: NetworkHelper by injectLazy()
    private val preferenceStore: PreferenceStore by injectLazy()
    private val sourcePreferences: SourcePreferences by injectLazy()
    private val getExtensionRepo: GetMangaExtensionRepo by injectLazy()
    private val updateExtensionRepo: UpdateMangaExtensionRepo by injectLazy()
    private val repoRepository: MangaExtensionRepoRepository by injectLazy()
    private val repoService: ExtensionRepoService by injectLazy()
    private val novelFingerprintMutex = Mutex()
    private val extensionManager: MangaExtensionManager by injectLazy()
    private val json: Json by injectLazy()

    private val protoBuf = ProtoBuf {}

    private val lastExtCheck: Preference<Long> by lazy {
        preferenceStore.getLong("last_ext_check", 0)
    }

    suspend fun findExtensions(): List<MangaExtension.Available> {
        return withIOContext {
            // Novel extensions (tsundoku / NovelSourcery) install through the manga extension system,
            // so their repos are fetched here too. Novel repos are stored as plain URLs in a pref.
            val mangaRepos = getExtensionRepo.getAll()
            val novelRepos = sourcePreferences.novelExtensionRepos().get().mapNotNull { url ->
                // Defensive: older entries may have been stored with a trailing index file (e.g.
                // ".../repo/index.min.json"); strip it so we fetch ".../repo/index.json" correctly.
                val base = ExtensionRepoUrl.normalize(url)
                if (base.isBlank()) return@mapNotNull null
                ExtensionRepo(
                    baseUrl = base,
                    name = base,
                    shortName = null,
                    website = base,
                    signingKeyFingerprint = "",
                )
            }
            (mangaRepos + novelRepos)
                .distinctBy { ExtensionRepoUrl.normalize(it.baseUrl) }
                .map { repo ->
                    async {
                        val extensions = getExtensions(repo)
                        // Prefer the key already parsed from the index; only fetch metadata when
                        // the repository still has a blank/legacy fingerprint (classic index).
                        ensureRepoSigningKey(repo)
                        extensions
                    }
                }
                .awaitAll()
                .flatten()
        }
    }

    /** Repairs a blank/legacy repository fingerprint before trusting its installed extensions. */
    private suspend fun ensureRepoSigningKey(repo: ExtensionRepo) {
        val baseUrl = ExtensionRepoUrl.normalize(repo.baseUrl)
        if (baseUrl.isBlank()) return
        val stored = repoRepository.getRepo(baseUrl)
        if (stored != null) {
            if (stored.signingKeyFingerprint.isNotBlank() &&
                !stored.signingKeyFingerprint.startsWith("NOFINGERPRINT")
            ) {
                return
            }
            try {
                updateExtensionRepo.await(stored)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(LogPriority.WARN, e) { "Could not repair signing key for $baseUrl" }
            }
            return
        }
        if (!isNovelRepo(baseUrl)) return
        val existing = sourcePreferences.snapshotNovelRepoFingerprints()[baseUrl]
        if (existing != null && existing.isNotBlank() && !existing.startsWith("NOFINGERPRINT")) return
        val detail = try {
            repoService.fetchRepoDetails(baseUrl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logcat(LogPriority.WARN, e) { "Could not fetch novel repo metadata for $baseUrl" }
            null
        } ?: return
        val fingerprint = detail.signingKeyFingerprint.trim().takeIf { it.isNotBlank() } ?: return
        rememberNovelFingerprint(baseUrl, fingerprint)
    }

    private suspend fun rememberNovelFingerprint(baseUrl: String, fingerprint: String) {
        // Multiple novel repos are fetched in parallel; serialize the preference read-modify-write
        // so one repo's fingerprint cannot overwrite another's.
        novelFingerprintMutex.withLock {
            val existing = sourcePreferences.snapshotNovelRepoFingerprints()[baseUrl]
            if (existing != null && existing.isNotBlank() && !existing.startsWith("NOFINGERPRINT")) {
                return@withLock
            }
            runCatching { sourcePreferences.rememberNovelRepoFingerprint(baseUrl, fingerprint) }
                .onFailure { error ->
                    logcat(LogPriority.WARN, error) { "Could not remember novel signing key for $baseUrl" }
                }
        }
    }

    private fun isNovelRepo(baseUrl: String): Boolean =
        sourcePreferences.novelExtensionRepos().get().any {
            ExtensionRepoUrl.normalize(it) == baseUrl
        }

    private suspend fun getExtensions(extRepo: ExtensionRepo): List<MangaExtension.Available> {
        val repoBaseUrl = ExtensionRepoUrl.normalize(extRepo.baseUrl)
        if (repoBaseUrl.isBlank()) return emptyList()
        // Try the newer "tachiyomix 1.6" JSON index, the classic JSON index and finally
        // the protobuf index used by Keiyoushi/ProjectNox-style repos.
        return getNewFormatExtensions(repoBaseUrl)?.takeIf { it.isNotEmpty() }
            ?: getClassicExtensions(repoBaseUrl).takeIf { it.isNotEmpty() }
            ?: getProtoBufExtensions(repoBaseUrl)
    }

    private suspend fun getNewFormatExtensions(repoBaseUrl: String): List<MangaExtension.Available>? {
        return try {
            val response = networkService.client
                // Bust the HTTP cache so a refreshed repo never keeps serving a stale index
                // pointing at an APK filename that no longer exists.
                .newCall(GET("$repoBaseUrl/index.json?ts=${System.currentTimeMillis()}"))
                .awaitSuccess()

            val parsedIndex = with(json) {
                // Use the explicit compiler-generated serializer rather than the reified serializer<T>()
                // lookup, which R8 full mode can break for a nested @Serializable graph like this one.
                decodeFromJsonResponse(ExtensionRepoJsonObject.serializer(), response, json)
            }
            rememberRepoSigningKey(repoBaseUrl, parsedIndex.signingKey)
            val extensions = parsedIndex.extensionList.extensions.toExtensions(repoBaseUrl)
            // Remember which index this repo actually serves so the Copy button returns the URL the
            // repo really uses, even for repos added before the pasted URL was recorded.
            if (extensions.isNotEmpty()) {
                sourcePreferences.rememberRepoSourceUrlIfAbsent(repoBaseUrl, "$repoBaseUrl/index.json")
            }
            extensions
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Repo doesn't use the new format (or is unreachable); fall back to the classic index.
            logcat(LogPriority.DEBUG) { "New-format index unavailable for $repoBaseUrl (${e.message})" }
            null
        }
    }

    private suspend fun getClassicExtensions(repoBaseUrl: String): List<MangaExtension.Available> {
        return try {
            val response = networkService.client
                .newCall(GET("$repoBaseUrl/index.min.json?ts=${System.currentTimeMillis()}"))
                .awaitSuccess()

            val extensions = with(json) {
                response
                    .parseAs<List<ExtensionJsonObject>>(json)
                    .toExtensions(repoBaseUrl)
            }
            if (extensions.isNotEmpty()) {
                sourcePreferences.rememberRepoSourceUrlIfAbsent(repoBaseUrl, "$repoBaseUrl/index.min.json")
            }
            extensions
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e) { "Failed to get extensions from $repoBaseUrl" }
            emptyList()
        }
    }

    private suspend fun getProtoBufExtensions(repoBaseUrl: String): List<MangaExtension.Available> {
        return try {
            val response = networkService.client
                .newCall(GET("$repoBaseUrl/index.pb?ts=${System.currentTimeMillis()}"))
                .awaitSuccess()
            val bytes = response.body!!.source().decompressIfGzipped().use { it.readByteArray() }
            val index = protoBuf.decodeFromByteArray(ExtensionIndexPbDto.serializer(), bytes)
            rememberRepoSigningKey(repoBaseUrl, index.signingKey)
            val extensions = index.extensionList?.extensions.orEmpty().toMangaExtensionsFromPb(repoBaseUrl)
            if (extensions.isNotEmpty()) {
                sourcePreferences.rememberRepoSourceUrlIfAbsent(repoBaseUrl, "$repoBaseUrl/index.pb")
            }
            extensions
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logcat(LogPriority.DEBUG) { "Protobuf index unavailable for $repoBaseUrl (${e.message})" }
            emptyList()
        }
    }

    private fun List<ExtensionIndexPbDto.Extension>.toMangaExtensionsFromPb(
        repoUrl: String,
    ): List<MangaExtension.Available> {
        return mapNotNull { ext ->
            val libVersion = parseLibVersion(ext.extensionLib) ?: return@mapNotNull null
            if (libVersion < MangaExtensionLoader.LIB_VERSION_MIN ||
                libVersion > MangaExtensionLoader.LIB_VERSION_MAX
            ) {
                return@mapNotNull null
            }
            val apkUrl = ext.resources?.apkUrl.orEmpty()
            if (apkUrl.isEmpty()) return@mapNotNull null

            MangaExtension.Available(
                name = ext.name.substringAfter("Tachiyomi: "),
                pkgName = ext.packageName,
                versionName = ext.versionName,
                versionCode = ext.versionCode,
                libVersion = libVersion,
                lang = extensionLanguage(ext.packageName),
                isNsfw = ext.contentWarning == ExtensionIndexPbDto.ContentWarning.NSFW ||
                    ext.contentWarning == ExtensionIndexPbDto.ContentWarning.MIXED,
                sources = ext.sources.map { source ->
                    MangaExtension.Available.MangaSource(
                        id = source.id,
                        lang = source.language,
                        name = source.name,
                        baseUrl = source.homeUrl,
                    )
                },
                apkName = apkUrl.substringAfterLast('/'),
                iconUrl = ext.resources?.iconUrl?.takeIf { it.isNotEmpty() }
                    ?: "$repoUrl/icon/${ext.packageName}.png",
                repoUrl = repoUrl,
                apkUrl = rewriteJsDelivrToRaw(apkUrl),
            )
        }
    }

    private fun parseLibVersion(value: String): Double? {
        return value.toDoubleOrNull() ?: value.substringBeforeLast('.').toDoubleOrNull()
    }

    /** Fills a missing repository signing key from the index already parsed for extension listing. */
    private suspend fun rememberRepoSigningKey(repoBaseUrl: String, signingKey: String?) {
        val normalized = signingKey?.trim()?.takeIf { it.isNotBlank() } ?: return
        val stored = repoRepository.getRepo(repoBaseUrl)
        if (stored != null) {
            if (stored.signingKeyFingerprint.isBlank() ||
                stored.signingKeyFingerprint.startsWith("NOFINGERPRINT")
            ) {
                try {
                    repoRepository.upsertRepo(stored.copy(signingKeyFingerprint = normalized))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    logcat(LogPriority.WARN, e) { "Could not repair signing key for $repoBaseUrl" }
                }
            }
            return
        }
        if (!isNovelRepo(repoBaseUrl)) return
        rememberNovelFingerprint(repoBaseUrl, normalized)
    }

    suspend fun checkForUpdates(
        context: Context,
        fromAvailableExtensionList: Boolean = false,
    ): List<MangaExtension.Installed>? {
        // Limit checks to once a day at most
        if (fromAvailableExtensionList &&
            Instant.now().toEpochMilli() < lastExtCheck.get() + 1.days.inWholeMilliseconds
        ) {
            return null
        }

        // Update extension repo details
        updateExtensionRepo.awaitAll()

        // Use the extension manager's own refresh so the stored flags, the badge counter and the
        // notified list all refer to the same installed/repository snapshot.
        extensionManager.findAvailableExtensions(showErrorToast = false)
        lastExtCheck.set(Instant.now().toEpochMilli())

        val extensionsWithUpdate = extensionManager.installedExtensionsWithUpdate()
        sourcePreferences.mangaExtensionUpdatesCount().set(extensionsWithUpdate.size)
        if (extensionsWithUpdate.isNotEmpty()) {
            ExtensionUpdateNotifier(context).promptUpdates(extensionsWithUpdate.map { it.name })
        } else if (sourcePreferences.animeExtensionUpdatesCount().get() == 0) {
            ExtensionUpdateNotifier(context).dismiss()
        }

        return extensionsWithUpdate
    }

    private fun List<ExtensionJsonObject>.toExtensions(repoUrl: String): List<MangaExtension.Available> {
        return this
            .filter {
                val libVersion = it.extractLibVersion()
                libVersion >= MangaExtensionLoader.LIB_VERSION_MIN && libVersion <= MangaExtensionLoader.LIB_VERSION_MAX
            }
            .map {
                MangaExtension.Available(
                    name = it.name.substringAfter("Tachiyomi: "),
                    pkgName = it.pkg,
                    versionName = it.version,
                    versionCode = it.code.content.toLongOrNull() ?: 0L,
                    libVersion = it.extractLibVersion(),
                    lang = it.lang,
                    isNsfw = it.nsfw.content.let { value -> value == "1" || value.equals("true", true) },
                    sources = it.sources?.map(extensionSourceMapper).orEmpty(),
                    apkName = it.apk,
                    iconUrl = "$repoUrl/icon/${it.pkg}.png",
                    repoUrl = repoUrl,
                )
            }
    }

    @JvmName("toExtensionsNewFormat")
    private fun List<NewExtensionJsonObject>.toExtensions(repoUrl: String): List<MangaExtension.Available> {
        return this
            .filter {
                val libVersion = parseLibVersion(it.extensionLib.content) ?: return@filter false
                libVersion >= MangaExtensionLoader.LIB_VERSION_MIN && libVersion <= MangaExtensionLoader.LIB_VERSION_MAX
            }
            .map {
                MangaExtension.Available(
                    name = it.name.substringAfter("Tachiyomi: "),
                    pkgName = it.packageName,
                    versionName = it.versionName,
                    versionCode = it.versionCode.content.toLongOrNull() ?: 0,
                    libVersion = parseLibVersion(it.extensionLib.content) ?: 0.0,
                    lang = extensionLanguage(it.packageName),
                    // Some repos (e.g. NovelSourcery) set contentWarning to a "CONTENT_WARNING_SAFE"
                    // marker for safe extensions; only treat an actual warning as NSFW.
                    isNsfw = it.contentWarning != null &&
                        !it.contentWarning.equals("CONTENT_WARNING_SAFE", ignoreCase = true),
                    sources = it.sources?.map(newExtensionSourceMapper).orEmpty(),
                    apkName = it.resources.apkUrl.substringAfterLast('/'),
                    iconUrl = it.resources.iconUrl ?: "$repoUrl/icon/${it.packageName}.png",
                    repoUrl = repoUrl,
                    // The new format hosts APKs at an arbitrary URL, not "$repoUrl/apk/$apkName";
                    // keep the real one so the download doesn't 404.
                    apkUrl = it.resources.apkUrl,
                )
            }
    }

    fun getApkUrl(extension: MangaExtension.Available): String {
        // New-format repos give the real download URL directly; classic repos build it from the repo.
        val explicitUrl = extension.apkUrl ?: extension.apkName.takeIf {
            it.startsWith("http://") || it.startsWith("https://")
        }
        val url = explicitUrl ?: "${extension.repoUrl}/apk/${extension.apkName}"
        return rewriteJsDelivrToRaw(url)
    }

    /**
     * The system DownloadManager stalls on jsDelivr GitHub URLs (the `@branch` in the path);
     * NovelSourcery serves APKs via jsDelivr. Map `cdn.jsdelivr.net/gh/user/repo@branch/path` to the
     * equivalent `raw.githubusercontent.com/user/repo/branch/path`, which the DownloadManager handles.
     */
    private fun rewriteJsDelivrToRaw(url: String): String {
        val match = JSDELIVR_GH_REGEX.find(url) ?: return url
        val (user, repo, branch, path) = match.destructured
        return "https://raw.githubusercontent.com/$user/$repo/$branch/$path"
    }

    private fun ExtensionJsonObject.extractLibVersion(): Double {
        return parseLibVersion(version) ?: 0.0
    }
}

@Serializable
private data class ExtensionJsonObject(
    val name: String,
    val pkg: String,
    val apk: String,
    val lang: String,
    // Some novel repos (Tsundoku / NovelSourcery) write numeric fields as JSON strings.
    val code: JsonPrimitive,
    val version: String,
    val nsfw: JsonPrimitive,
    val sources: List<ExtensionSourceJsonObject>?,
)

@Serializable
private data class ExtensionSourceJsonObject(
    val id: JsonPrimitive,
    val lang: String,
    val name: String,
    val baseUrl: String,
)

private val extensionSourceMapper: (ExtensionSourceJsonObject) -> MangaExtension.Available.MangaSource = {
    MangaExtension.Available.MangaSource(
        id = it.id.content.toLongOrNull() ?: 0L,
        lang = it.lang,
        name = it.name,
        baseUrl = it.baseUrl,
    )
}

// Newer "tachiyomix 1.6" repo index format (Mihon 0.20.0+). Unknown fields such as the repo
// signing key and jar URLs are ignored by the JSON parser.
@Serializable
private data class ExtensionRepoJsonObject(
    val signingKey: String? = null,
    val extensionList: ExtensionListJsonObject,
)

@Serializable
private data class ExtensionListJsonObject(
    val extensions: List<NewExtensionJsonObject>,
)

@Serializable
private data class NewExtensionJsonObject(
    val name: String,
    val packageName: String,
    val resources: ExtensionResourcesJsonObject,
    val extensionLib: JsonPrimitive,
    val versionCode: JsonPrimitive,
    val versionName: String,
    val contentWarning: String? = null,
    val sources: List<NewExtensionSourceJsonObject>?,
)

@Serializable
private data class ExtensionResourcesJsonObject(
    val apkUrl: String,
    val iconUrl: String? = null,
)

@Serializable
private data class NewExtensionSourceJsonObject(
    // Repos sometimes serialize numeric ids as JSON strings; accept both.
    val id: JsonPrimitive,
    val name: String,
    val language: String,
    val homeUrl: String? = null,
)

private val newExtensionSourceMapper: (NewExtensionSourceJsonObject) -> MangaExtension.Available.MangaSource = {
    MangaExtension.Available.MangaSource(
        id = it.id.content.toLongOrNull() ?: 0,
        lang = it.language,
        name = it.name,
        baseUrl = it.homeUrl.orEmpty(),
    )
}
