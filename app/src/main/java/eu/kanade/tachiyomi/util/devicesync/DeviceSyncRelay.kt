package eu.kanade.tachiyomi.util.devicesync

import eu.kanade.tachiyomi.util.system.isReleaseBuildType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Normalizes a relay base URL and rejects insecure http:// addresses in release builds, where an
 * on-path attacker could observe who is paired with whom. Blank input means "no relay" and is
 * valid. Debug builds may use http:// for a relay on the local network while developing.
 */
internal fun normalizeDeviceSyncRelayUrl(
    raw: String,
    allowInsecure: Boolean = !isReleaseBuildType,
): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val written = if ("://" in trimmed) trimmed else "https://$trimmed"
    val url = written.toHttpUrlOrNull() ?: return null
    if (url.scheme != "http" && url.scheme != "https") return null
    if (url.scheme != "https" && !allowInsecure) return null
    if (url.host.isBlank()) return null
    return url.newBuilder()
        .username("")
        .password("")
        .query(null)
        .fragment(null)
        .build()
        .toString()
        .trimEnd('/')
}
