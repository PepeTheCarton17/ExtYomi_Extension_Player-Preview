package eu.kanade.tachiyomi.novelplugin

import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.NovelSource
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest

/**
 * Descriptor published by a novel plugin repository.
 *
 * Only fields the runtime understands are kept: no signing material is accepted for now.
 * A plugin may be published as a plain JSON array or inside a `plugins`/`sources` envelope.
 */
@Serializable
enum class NovelPluginRuntimeKind {
    LNREADER,
    MANGAYOMI,
    IREADER,
    SHOSETSU,
}

enum class NovelPluginRepositoryKind {
    LNREADER,
    MANGAYOMI,
    IREADER,
    SHOSETSU,
}

@Serializable
data class NovelPluginDescriptor(
    val id: String,
    val name: String,
    val site: String = "",
    val lang: String,
    val version: String,
    val url: String,
    val iconUrl: String = "",
    val customCSS: String? = null,
    val customJS: String? = null,
    val sha256: String? = null,
    val runtime: NovelPluginRuntimeKind = NovelPluginRuntimeKind.LNREADER,
    /** Extra descriptor fields a runtime needs (Mangayomi apiUrl/dateFormat/itemType...). */
    val metadata: Map<String, String> = emptyMap(),
) {
    fun validate(repositoryUrl: String, requireHttps: Boolean = true): NovelPluginDescriptor {
        requireValidPluginId(id)
        pluginRequire(name.isNotBlank() && name.length <= 256) { "Plugin $id has an invalid name" }
        pluginRequire(lang.isNotBlank() && lang.length <= 64) { "Plugin $id has an invalid language" }
        pluginRequire(version.isNotBlank() && version.length <= 64) { "Plugin $id has an invalid version" }
        pluginRequire((customCSS?.length ?: 0) <= MAX_CUSTOM_FIELD_CHARS) { "Plugin $id has oversized custom CSS" }
        pluginRequire((customJS?.length ?: 0) <= MAX_CUSTOM_FIELD_CHARS) {
            "Plugin $id has oversized custom JavaScript"
        }
        sha256?.let {
            pluginRequire(SHA256_PATTERN.matches(it)) { "Plugin $id has an invalid sha256" }
        }

        val repository = requirePublicHttpUrl(repositoryUrl, "Repository URL", requireHttps = requireHttps)
        resolvePluginUrl(repository, url, "Plugin $id code URL", requireHttps = requireHttps)
        if (site.isNotBlank()) requirePublicHttpUrl(site, "Plugin $id site URL")
        // Optional metadata must never hide a plugin: a broken icon simply falls back to the
        // generic placeholder when resolvedIconUrl() cannot build a URL.
        return this
    }

    /** Stable positive source id derived from the plugin id (never from the repo or version). */
    fun sourceId(): Long {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("extyomi-novel-plugin:$id".toByteArray(Charsets.UTF_8))
        var value = 0L
        for (index in 0 until 8) {
            value = (value shl 8) or (digest[index].toLong() and 0xff)
        }
        value = value and Long.MAX_VALUE
        return value.takeIf { it != 0L } ?: 1L
    }

    fun normalizedLanguage(): String {
        val normalized = lang
            .filterNot { Character.getType(it) == Character.FORMAT.toInt() }
            .trim()
            .lowercase()
        val primary = normalized.substringBefore(',').trim()
        return LANGUAGE_ALIASES[normalized]
            ?: LANGUAGE_ALIASES[primary]
            ?: primary.takeIf { ISO_LANGUAGE.matches(it) }
            ?: "other"
    }

    fun resolvedCodeUrl(repositoryUrl: String): String =
        resolvePluginUrl(
            requirePublicHttpUrl(repositoryUrl, "Repository URL", requireHttps = true),
            url,
            "Plugin $id code URL",
            requireHttps = true,
        ).toString()

    fun resolvedIconUrl(repositoryUrl: String): String? =
        iconUrl
            .takeIf(String::isNotBlank)
            ?.let {
                runCatching {
                    resolvePluginUrl(
                        requirePublicHttpUrl(repositoryUrl, "Repository URL", requireHttps = true),
                        it,
                        "Plugin $id icon URL",
                        requireHttps = true,
                    ).toString()
                }.getOrNull()
            }

    companion object {
        private const val MAX_CUSTOM_FIELD_CHARS = 100_000
        private val SHA256_PATTERN = Regex("[a-fA-F0-9]{64}")
        private val ISO_LANGUAGE = Regex("[a-z]{2,3}")
        private val LANGUAGE_ALIASES = mapOf(
            "english" to "en",
            "chinese" to "zh",
            "中文" to "zh",
            "japanese" to "ja",
            "日本語" to "ja",
            "korean" to "ko",
            "한국어" to "ko",
            "french" to "fr",
            "français" to "fr",
            "spanish" to "es",
            "español" to "es",
            "portuguese" to "pt",
            "português" to "pt",
            "russian" to "ru",
            "русский" to "ru",
            "indonesian" to "id",
            "indonesia" to "id",
            "bahasa indonesia" to "id",
            "bahasa melayu" to "ms",
            "turkish" to "tr",
            "türkçe" to "tr",
            "arabic" to "ar",
            "العربية" to "ar",
            "thai" to "th",
            "ไทย" to "th",
            "vietnamese" to "vi",
            "việt" to "vi",
            "tiếng việt" to "vi",
            "polish" to "pl",
            "polski" to "pl",
            "ukrainian" to "uk",
            "українська" to "uk",
            "multi" to "all",
            "hindi" to "hi",
            "bengali" to "bn",
            "বাংলা" to "bn",
            "filipino" to "fil",
            "malay" to "ms",
            "persian" to "fa",
            "urdu" to "ur",
            "italian" to "it",
            "german" to "de",
            "dutch" to "nl",
            "romanian" to "ro",
            "czech" to "cs",
            "hungarian" to "hu",
            "greek" to "el",
            "hebrew" to "he",
            "swedish" to "sv",
            "danish" to "da",
            "finnish" to "fi",
            "norwegian" to "no",
            "bulgarian" to "bg",
            "serbian" to "sr",
            "croatian" to "hr",
            "slovak" to "sk",
            "slovenian" to "sl",
            "catalan" to "ca",
            "basque" to "eu",
            "galician" to "gl",
            "lithuanian" to "lt",
            "latvian" to "lv",
            "estonian" to "et",
            "albanian" to "sq",
            "macedonian" to "mk",
            "bosnian" to "bs",
            "belarusian" to "be",
            "kazakh" to "kk",
            "uzbek" to "uz",
            "azerbaijani" to "az",
            "georgian" to "ka",
            "armenian" to "hy",
            "tamil" to "ta",
            "telugu" to "te",
            "malayalam" to "ml",
            "kannada" to "kn",
            "marathi" to "mr",
            "gujarati" to "gu",
            "punjabi" to "pa",
            "nepali" to "ne",
            "sinhala" to "si",
            "khmer" to "km",
            "lao" to "lo",
            "burmese" to "my",
            "mongolian" to "mn",
            "中文, 汉语, 漢語" to "zh",
            "漢語" to "zh",
            "조선말" to "ko",
            "조선말, 한국어" to "ko",
        )
    }
}

/** A plugin that has been downloaded to internal storage. */
@Serializable
data class InstalledNovelPlugin(
    val descriptor: NovelPluginDescriptor,
    val repositoryUrl: String,
    val installedAt: Long,
    val codeSha256: String,
    val codeFile: String = "${descriptor.id}-$codeSha256.js",
)

/** A source created by one of the built-in novel runtimes (LNReader or Mangayomi). */
interface NovelRuntimeSource : CatalogueSource, NovelSource, AutoCloseable {
    val pluginId: String
    val codeSha256: String

    /** Public website used for WebView/login; plugin sources have no HttpSource baseUrl. */
    val siteUrl: String

    /** Icon published by the repository, used in Sources/Extensions when available. */
    val iconUrl: String
        get() = ""

    fun isSamePlugin(other: InstalledNovelPlugin): Boolean
}

/** Repository entry as exposed by the manager. Repositories are always enabled when present. */
data class NovelPluginRepository(
    val name: String,
    val url: String,
    val kind: NovelPluginRepositoryKind = NovelPluginRepositoryKind.LNREADER,
    val enabled: Boolean = true,
)

internal fun requireValidPluginId(id: String) {
    pluginRequire(ID_PATTERN.matches(id) && id != "." && id != "..") { "Invalid plugin id: $id" }
}

internal fun requirePublicHttpUrl(
    value: String,
    label: String,
    requireHttps: Boolean = false,
): HttpUrl {
    pluginRequire(value.length in 1..MAX_URL_CHARS) { "$label is empty or too long" }
    val url = value.toHttpUrlOrNull()
        ?: pluginFailure("$label is not a valid absolute URL")
    pluginRequire(url.scheme == "http" || url.scheme == "https") { "$label must use http(s)" }
    pluginRequire(!requireHttps || url.scheme == "https") { "$label must use https" }
    pluginRequire(url.username.isEmpty() && url.password.isEmpty()) { "$label must not contain credentials" }
    pluginRequire(!isPrivateHost(url.host)) { "$label must not point to localhost or a private address" }
    return url
}

internal fun resolvePluginUrl(
    repositoryUrl: HttpUrl,
    value: String,
    label: String,
    requireHttps: Boolean = false,
): HttpUrl {
    pluginRequire(value.length in 1..MAX_URL_CHARS) { "$label is empty or too long" }
    val resolved = value.toHttpUrlOrNull() ?: repositoryUrl.resolve(value)
        ?: pluginFailure("$label is not absolute or relative to its repository")
    pluginRequire(resolved.scheme == "http" || resolved.scheme == "https") { "$label must use http(s)" }
    pluginRequire(!requireHttps || resolved.scheme == "https") { "$label must use https" }
    pluginRequire(resolved.username.isEmpty() && resolved.password.isEmpty()) {
        "$label must not contain credentials"
    }
    pluginRequire(!isPrivateHost(resolved.host)) { "$label must not point to localhost or a private address" }
    return resolved
}

internal fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

internal fun isPrivateHost(host: String): Boolean {
    val normalized = host.trim().trim('[', ']').lowercase()
    if (normalized.isEmpty()) return true
    if (normalized == "localhost" || normalized.endsWith(".localhost")) return true

    parseIpv4(normalized)?.let { octets ->
        val first = octets[0]
        val second = octets[1]
        return first == 0 ||
            first == 10 ||
            first == 127 ||
            (first == 100 && second in 64..127) ||
            (first == 169 && second == 254) ||
            (first == 172 && second in 16..31) ||
            (first == 192 && second == 168) ||
            (first == 198 && second in 18..19) ||
            (first == 192 && second == 0) ||
            (first == 198 && second == 51) ||
            (first == 203 && second == 0) ||
            first >= 224
    }

    if (normalized.contains(':')) {
        return normalized == "::" ||
            normalized == "::1" ||
            normalized.startsWith("fc") ||
            normalized.startsWith("fd") ||
            normalized.startsWith("fe8") ||
            normalized.startsWith("fe9") ||
            normalized.startsWith("fea") ||
            normalized.startsWith("feb") ||
            normalized.startsWith("::ffff:")
    }
    return false
}

private fun parseIpv4(host: String): IntArray? {
    val parts = host.split('.')
    if (parts.size != 4) return null
    val octets = IntArray(4)
    for (index in 0 until 4) {
        val part = parts[index]
        if (part.isEmpty() || part.length > 3 || !part.all(Char::isDigit)) return null
        octets[index] = part.toIntOrNull() ?: return null
        if (octets[index] !in 0..255) return null
    }
    return octets
}

internal object NovelPluginVersions {
    fun compare(left: String, right: String): Int {
        val a = parse(left)
        val b = parse(right)
        val max = maxOf(a.core.size, b.core.size)
        repeat(max) { index ->
            val difference = (a.core.getOrNull(index) ?: 0).compareTo(b.core.getOrNull(index) ?: 0)
            if (difference != 0) return difference
        }
        if (a.preRelease == null && b.preRelease != null) return 1
        if (a.preRelease != null && b.preRelease == null) return -1
        return comparePreRelease(a.preRelease.orEmpty(), b.preRelease.orEmpty())
    }

    private fun parse(value: String): ParsedVersion {
        val clean = value.trim().removePrefix("v").substringBefore('+')
        val core = clean.substringBefore('-').split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        return ParsedVersion(core, clean.substringAfter('-', "").takeIf(String::isNotEmpty))
    }

    private fun comparePreRelease(left: String, right: String): Int {
        val a = left.split('.')
        val b = right.split('.')
        repeat(maxOf(a.size, b.size)) { index ->
            val l = a.getOrNull(index) ?: return -1
            val r = b.getOrNull(index) ?: return 1
            val ln = l.toIntOrNull()
            val rn = r.toIntOrNull()
            val comparison = when {
                ln != null && rn != null -> ln.compareTo(rn)
                ln != null -> -1
                rn != null -> 1
                else -> l.compareTo(r)
            }
            if (comparison != 0) return comparison
        }
        return 0
    }

    private data class ParsedVersion(
        val core: List<Int>,
        val preRelease: String?,
    )
}

private const val MAX_URL_CHARS = 8_192
private val ID_PATTERN = Regex("[A-Za-z0-9._-]{1,128}")
