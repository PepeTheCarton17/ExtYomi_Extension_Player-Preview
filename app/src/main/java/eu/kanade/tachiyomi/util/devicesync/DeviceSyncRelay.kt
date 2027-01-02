package eu.kanade.tachiyomi.util.devicesync

import eu.kanade.tachiyomi.data.relay.AppRelay
import eu.kanade.tachiyomi.util.system.isReleaseBuildType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

/** The relay the app runs itself; ANY mode uses it whenever no own relay is configured. */
internal const val DEFAULT_DEVICE_SYNC_RELAY_URL = AppRelay.DEVICE_SYNC_ADDRESS

/** True when [url] points to the shared device sync relay, the only one that receives its app key. */
internal fun isDefaultDeviceSyncRelay(url: String): Boolean =
    url.trim().trimEnd('/') == AppRelay.DEVICE_SYNC_ADDRESS

/** Why a relay request was refused, so the UI can explain it and offer BYOW. */
internal enum class DeviceSyncRelayFailure { DAILY_LIMIT, BUSY, AUTH }

internal class DeviceSyncRelayException(val failure: DeviceSyncRelayFailure) : IOException(failure.name)

/**
 * Custom BYOW relay URLs are private: they are never written into the pairing link. Only the
 * shared relay is announced, and only when the device uses the automatic (non-custom) relay.
 */
internal fun pairingRelayUrl(mode: DeviceSyncNetworkMode, relayUrl: String): String =
    if (mode == DeviceSyncNetworkMode.ANY && relayUrl.isBlank()) DEFAULT_DEVICE_SYNC_RELAY_URL else ""

/** Keeps the current own relay when the invite doesn't announce one (private BYOW link). */
internal fun resolveInvitedRelayUrl(invited: String, current: String): String =
    if (invited.isBlank()) current else storedDeviceSyncRelayUrl(invited).orEmpty()

/**
 * Normalizes a relay URL for storage. Null means invalid; blank means no own relay and the
 * integrated relay is used automatically in ANY mode.
 */
internal fun storedDeviceSyncRelayUrl(
    raw: String,
    allowInsecure: Boolean = !isReleaseBuildType,
): String? {
    val normalized = normalizeDeviceSyncRelayUrl(raw, allowInsecure) ?: return null
    return if (isDefaultDeviceSyncRelay(normalized)) "" else normalized
}

/** Effective relay: the own one when set, the integrated one otherwise, never empty in ANY. */
internal fun effectiveDeviceSyncRelayUrl(
    mode: DeviceSyncNetworkMode,
    relayUrl: String,
): String = if (mode == DeviceSyncNetworkMode.ANY) {
    relayUrl.trim().ifEmpty { DEFAULT_DEVICE_SYNC_RELAY_URL }
} else {
    ""
}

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
