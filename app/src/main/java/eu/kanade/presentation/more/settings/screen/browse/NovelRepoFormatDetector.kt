package eu.kanade.presentation.more.settings.screen.browse

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.novelplugin.NovelNetworkPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import tachiyomi.core.common.util.lang.withIOContext
import java.net.URI

/**
 * Repo formats that can appear in the novel extensions screen.
 *
 * Only [APK], [LNREADER_JS], [MANGAYOMI], [IREADER] and [SHOSETSU_LUA] are executable today.
 * The other kinds are recognised so the UI can explain why they cannot be added instead of silently
 * creating a dead repo.
 */
enum class NovelRepoKind {
    APK,
    LNREADER_JS,
    MANGAYOMI,
    IREADER,
    SHOSETSU_LUA,
    UNKNOWN,
}

internal data class DetectedNovelRepo(
    val kind: NovelRepoKind,
    val resolvedUrl: String,
)

/**
 * Detects what kind of novel repository a URL points at.
 *
 * The formats overlap heavily (all of them publish a JSON index), so the decision is based on the
 * shape of the first entry rather than on the file name alone. URL suffixes are used as a fallback
 * for protobuf indexes and for repos whose index cannot be fetched without following redirects.
 */
internal object NovelRepoFormatDetector {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
    private const val MAX_INDEX_BYTES = 4L * 1024 * 1024

    /** Common index paths, most specific first, for a repo URL that was pasted as a base. */
    fun candidateUrls(raw: String): List<String> {
        val url = raw.trim()
        if (url.isEmpty()) return emptyList()
        val withoutFragment = url.substringBefore('#')
        val candidates = linkedSetOf(withoutFragment)
        if (withoutFragment.endsWith(".json") || withoutFragment.endsWith(".pb")) {
            return candidates.toList()
        }
        val base = withoutFragment.trimEnd('/')
        candidates += "$base/index.min.json"
        candidates += "$base/novel_index.json"
        candidates += "$base/novel_index.min.json"
        candidates += "$base/js/js-index.min.json"
        candidates += "$base/js-index.min.json"
        candidates += "$base/index.json"
        candidates += "$base/index.pb"
        candidates += "$base/repo/index.min.json"
        candidates += "$base/plugins.min.json"
        candidates += "$base/.dist/plugins.min.json"
        githubRawBase(withoutFragment)?.let { raw ->
            for (branch in listOf("main", "master")) {
                candidates += "$raw/$branch/index.min.json"
                candidates += "$raw/$branch/index.json"
                candidates += "$raw/$branch/novel_index.json"
                candidates += "$raw/$branch/js/js-index.min.json"
                candidates += "$raw/$branch/plugins.min.json"
            }
        }
        return candidates.toList()
    }

    private fun githubRawBase(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.host?.lowercase() !in setOf("github.com", "www.github.com")) return null
        val parts = uri.path.orEmpty().split('/').filter(String::isNotBlank)
        if (parts.size < 2) return null
        return "https://raw.githubusercontent.com/${parts[0]}/${parts[1]}"
    }

    suspend fun detect(
        client: OkHttpClient,
        rawUrl: String,
    ): DetectedNovelRepo = withIOContext {
        val guarded = client.newBuilder()
            .addNetworkInterceptor(NovelNetworkPolicy.networkInterceptor())
            .build()
        val candidates = candidateUrls(rawUrl)
        for (candidate in candidates) {
            val fetched = runCatching { fetchKind(guarded, candidate) }.getOrNull()
            val detected = fetched ?: kindFromUrl(candidate)
            if (detected != NovelRepoKind.UNKNOWN) {
                return@withIOContext DetectedNovelRepo(detected, candidate)
            }
        }
        DetectedNovelRepo(NovelRepoKind.UNKNOWN, rawUrl.trim())
    }

    private suspend fun fetchKind(
        client: OkHttpClient,
        url: String,
    ): NovelRepoKind {
        val uri = runCatching { URI(url) }.getOrNull() ?: return NovelRepoKind.UNKNOWN
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return NovelRepoKind.UNKNOWN
        if (uri.userInfo != null) return NovelRepoKind.UNKNOWN
        if (url.endsWith(".pb", ignoreCase = true)) return NovelRepoKind.APK

        val body = client.newCall(GET(url)).awaitSuccess().use { response ->
            response.peekBody(MAX_INDEX_BYTES).string()
        }.trim().removePrefix("\uFEFF")
        if (body.isEmpty()) return NovelRepoKind.UNKNOWN

        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() ?: return NovelRepoKind.UNKNOWN
        val first = when (root) {
            is JsonArray -> root.firstOrNull() as? JsonObject
            is JsonObject -> {
                // LNReader repos are arrays, but some mirrors wrap them in plugins/sources.
                val nested = (root["plugins"] as? JsonArray) ?: (root["sources"] as? JsonArray)
                if (nested != null) nested.firstOrNull() as? JsonObject else root
            }
            else -> null
        } ?: return NovelRepoKind.UNKNOWN

        val keys = first.keys
        return when {
            keys.contains("extensionList") || keys.contains("meta") -> NovelRepoKind.APK
            keys.contains("pkg") && (keys.contains("apk") || keys.contains("apkUrl")) -> NovelRepoKind.APK
            keys.contains("pkg") && keys.contains("initFunction") -> NovelRepoKind.IREADER
            keys.contains("sourceCodeUrl") ||
                keys.contains("sourceCodeLanguage") ||
                keys.contains("itemType") -> NovelRepoKind.MANGAYOMI
            keys.contains("scriptUrl") ||
                keys.contains("lua") ||
                keys.contains("shosetsu") ||
                (keys.contains("scripts") && keys.contains("libraries")) -> NovelRepoKind.SHOSETSU_LUA
            keys.contains("id") && keys.contains("url") -> NovelRepoKind.LNREADER_JS
            first["id"]?.jsonPrimitive?.content?.isNotBlank() == true &&
                first["name"]?.jsonPrimitive?.content?.isNotBlank() == true &&
                first["version"]?.jsonPrimitive?.content?.isNotBlank() == true ->
                NovelRepoKind.LNREADER_JS
            else -> NovelRepoKind.UNKNOWN
        }
    }

    private fun kindFromUrl(url: String): NovelRepoKind {
        val lower = url.lowercase()
        return when {
            // Protobuf indexes are binary, so the suffix is the only cheap signal.
            lower.endsWith(".pb") -> NovelRepoKind.APK
            // A JS index is safe to accept even if this particular fetch failed: the manager will
            // show the repository error and retry on refresh.
            "novel_index.json" in lower -> NovelRepoKind.MANGAYOMI
            "js-index" in lower -> NovelRepoKind.IREADER
            "plugins.min.json" in lower || ".dist/" in lower -> NovelRepoKind.LNREADER_JS
            // Do not add an APK repo whose JSON index could not be fetched; that would create a
            // dead entry in the extension list with no useful error.
            else -> NovelRepoKind.UNKNOWN
        }
    }
}
