package eu.kanade.tachiyomi.util.devicesync

import eu.kanade.tachiyomi.util.system.isPreviewBuildType
import eu.kanade.tachiyomi.util.system.isReleaseBuildType
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

internal val deviceSyncJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/**
 * How devices reach each other. [WIFI] keeps everything on the local network (UDP discovery +
 * direct HTTP, no relay at all); [ANY] tries the local network first and falls back to the
 * integrated relay (or an own one when configured) for peers on a different network.
 */
enum class DeviceSyncNetworkMode {
    WIFI,
    ANY,
}

/** Sync direction between the Stable and Preview apps. Same-version peers are always bidirectional. */
enum class DeviceSyncCrossVersionDirection {
    BOTH,
    STABLE_TO_PREVIEW,
    PREVIEW_TO_STABLE,
}

internal fun localDeviceSyncVariant(): String = when {
    isPreviewBuildType -> "preview"
    isReleaseBuildType -> "stable"
    else -> "debug"
}

internal fun parseCrossVersionDirection(value: String): DeviceSyncCrossVersionDirection =
    DeviceSyncCrossVersionDirection.entries.firstOrNull { it.name == value }
        ?: DeviceSyncCrossVersionDirection.BOTH

/** The direction data would take from [fromVariant] to [toVariant], or null for same-version peers. */
internal fun crossVersionFlowDirection(
    fromVariant: String,
    toVariant: String,
): DeviceSyncCrossVersionDirection? = when {
    fromVariant == "stable" && toVariant == "preview" ->
        DeviceSyncCrossVersionDirection.STABLE_TO_PREVIEW
    fromVariant == "preview" && toVariant == "stable" ->
        DeviceSyncCrossVersionDirection.PREVIEW_TO_STABLE
    else -> null
}

internal fun DeviceSyncCrossVersionDirection.allows(direction: DeviceSyncCrossVersionDirection): Boolean =
    this == DeviceSyncCrossVersionDirection.BOTH || this == direction

internal fun isCrossVersionPair(localVariant: String, peerVariant: String): Boolean =
    localVariant.isNotBlank() &&
        peerVariant.isNotBlank() &&
        crossVersionFlowDirection(localVariant, peerVariant) != null

/**
 * Incoming data is accepted only when both devices allow that direction. With one side left on
 * BOTH the other side decides; conflicting one-way policies block data instead of looping. Peers
 * from older builds carry no variant/policy and stay unaffected.
 */
internal fun crossVersionIncomingAllowed(
    localVariant: String,
    localPolicy: DeviceSyncCrossVersionDirection,
    peerVariant: String,
    peerPolicyValue: String,
): Boolean {
    val direction = crossVersionFlowDirection(peerVariant, localVariant) ?: return true
    val peerPolicy = parseCrossVersionDirection(peerPolicyValue)
    return localPolicy.allows(direction) && peerPolicy.allows(direction)
}

internal fun crossVersionPolicyConflict(
    localVariant: String,
    localPolicy: DeviceSyncCrossVersionDirection,
    peerVariant: String,
    peerPolicyValue: String,
): Boolean {
    if (!isCrossVersionPair(localVariant, peerVariant)) return false
    val peerPolicy = parseCrossVersionDirection(peerPolicyValue)
    val forward = DeviceSyncCrossVersionDirection.STABLE_TO_PREVIEW
    val backward = DeviceSyncCrossVersionDirection.PREVIEW_TO_STABLE
    val forwardAllowed = localPolicy.allows(forward) && peerPolicy.allows(forward)
    val backwardAllowed = localPolicy.allows(backward) && peerPolicy.allows(backward)
    return !forwardAllowed && !backwardAllowed
}

/** Stable key for an entry across devices, independent of local database ids. */
fun deviceEntryKey(kind: String, sourceId: Long, url: String): String = "$kind:$sourceId:$url"

/**
 * Category folders live in three independent libraries. Using the plain name as their identity
 * made an empty novel folder appear in anime and manga on the peer, so folder operations carry
 * the library type and are keyed by (kind, name).
 */
internal fun categoryKey(kind: String, name: String): String = "$kind:$name"

internal fun parseCategoryKey(key: String): Pair<String, String> {
    val separator = key.indexOf(':')
    return if (separator < 0) "" to key else key.substring(0, separator) to key.substring(separator + 1)
}

@Serializable
data class DeviceSyncChapter(
    val url: String = "",
    val name: String = "",
    val seen: Boolean = false,
    val bookmark: Boolean = false,
    val fillermark: Boolean = false,
    val count: Long = 0L,
    val scanlator: String = "",
    val position: Long = 0L,
    val readAt: Long = 0L,
    /** When the chapter was discovered locally; drives the "Actualizaciones" list on the peer. */
    val dateFetch: Long = 0L,
    val dateUpload: Long = 0L,
    val updatedAt: Long = 0L,
    /**
     * Negative defaults are sentinels: an old event without these fields must never overwrite a
     * real order/number on the receiving device. Duration is in the same unit as [position]
     * (milliseconds, despite the domain field name `totalSeconds`).
     */
    val sourceOrder: Long = -1L,
    val episodeNumber: Double = -1.0,
    val totalSeconds: Long = 0L,
) {
    val itemKey: String get() = url.ifBlank { name }
}

/** One library entry. `deleted` is a tombstone that removes library membership on the peer. */
@Serializable
data class DeviceSyncEntry(
    val key: String,
    val kind: String,
    val sourceId: Long,
    val url: String,
    val title: String = "",
    val thumbnailUrl: String = "",
    val favorite: Boolean = false,
    val dateAdded: Long = 0L,
    val lastUpdate: Long = 0L,
    val status: Long = -1L,
    val updatedAt: Long = 0L,
    /** Lamport counter of the local change that produced this generation. */
    val revision: Long = 0L,
    val author: String = "",
    val categories: List<String> = emptyList(),
    /**
     * Positive revision = category added, negative = removed. The absolute value is now a logical
     * counter, not wall-clock time, so a device with a skewed clock cannot undo a migration.
     */
    val categoryVersions: Map<String, Long> = emptyMap(),
    /** Author of each category revision; breaks ties deterministically between devices. */
    val categoryAuthors: Map<String, String> = emptyMap(),
    /** Number of entries in each category, used only as a final tie-breaker. */
    val categoryCounts: Map<String, Int> = emptyMap(),
    val deleted: Boolean = false,
    val chapters: List<DeviceSyncChapter> = emptyList(),
)

/** Total order for two entry generations: logical revision, then wall clock, then author. */
internal fun compareDeviceSyncGenerations(
    revision: Long,
    updatedAt: Long,
    author: String,
    otherRevision: Long,
    otherUpdatedAt: Long,
    otherAuthor: String,
): Int = when {
    revision != otherRevision -> revision.compareTo(otherRevision)
    updatedAt != otherUpdatedAt -> updatedAt.compareTo(otherUpdatedAt)
    else -> author.compareTo(otherAuthor)
}

/**
 * Atomic category change. A move removes an entry from [from] and adds it to [name] in one step,
 * so a deleted folder and a folder with content can no longer arrive as unrelated wall-clock
 * timestamps. CREATE/DELETE describe the folder itself; MOVE describes membership.
 */
@Serializable
data class DeviceSyncCategoryOp(
    /** CREATE, DELETE, MOVE or FLAGS (privacy settings of an existing folder). */
    val type: String,
    val name: String,
    val from: String = "",
    val entryKey: String = "",
    val revision: Long = 0L,
    val author: String = "",
    val memberCount: Int = 0,
    val hidden: Boolean = false,
    val autoHide: Boolean = false,
    /** anime, manga or novel. Blank means a legacy op from before 0.1.60. */
    val kind: String = "",
)

/** Last known authoritative state of a category folder, independent of one library entry. */
@Serializable
data class DeviceSyncCategoryState(
    val name: String,
    val revision: Long = 0L,
    val author: String = "",
    val deleted: Boolean = false,
    val memberCount: Int = 0,
    val hidden: Boolean = false,
    val autoHide: Boolean = false,
    /** anime, manga or novel. Blank means a legacy state from before 0.1.60. */
    val kind: String = "",
)

/** Deterministic winner for two category states or operations. Adds win exact ties to avoid data loss. */
internal fun DeviceSyncCategoryOp.winsOver(current: DeviceSyncCategoryState?): Boolean {
    if (current == null) return true
    if (revision != current.revision) return revision > current.revision
    if (author != current.author) return author > current.author
    if (memberCount != current.memberCount) return memberCount > current.memberCount
    val incomingDeleted = type == "DELETE"
    if (current.deleted != incomingDeleted) return current.deleted && !incomingDeleted
    // An explicit "hide/private" operation outranks an otherwise identical visible folder.
    val incomingPrivate = hidden || autoHide
    val currentPrivate = current.hidden || current.autoHide
    return incomingPrivate && !currentPrivate
}

internal fun DeviceSyncCategoryState.winsOver(current: DeviceSyncCategoryState?): Boolean {
    if (current == null) return true
    if (revision != current.revision) return revision > current.revision
    if (author != current.author) return author > current.author
    if (memberCount != current.memberCount) return memberCount > current.memberCount
    if (current.deleted != deleted) return current.deleted && !deleted
    val incomingPrivate = hidden || autoHide
    val currentPrivate = current.hidden || current.autoHide
    return incomingPrivate && !currentPrivate
}

internal fun DeviceSyncCategoryState.withOp(op: DeviceSyncCategoryOp): DeviceSyncCategoryState = copy(
    kind = op.kind.ifBlank { kind },
    revision = op.revision,
    author = op.author,
    deleted = op.type == "DELETE",
    memberCount = op.memberCount,
    hidden = op.hidden,
    autoHide = op.autoHide,
)

/** Last-write-wins per filter key; `deleted` is the tombstone. */
@Serializable
data class DeviceSyncFilter(
    val key: String,
    val value: String = "",
    val updatedAt: Long = 0L,
    val deleted: Boolean = false,
)

/** Typed value carried by an optional settings filter. */
@Serializable
data class DeviceSyncSettingValue(
    val type: String,
    val value: String,
)

/**
 * One half of a repository edit under Ajustes → Explorar. A single edit produces an ADD and a
 * REMOVE event, so each side sends two small deltas instead of comparing the whole section.
 * Only portable URLs cross the encrypted link: every device fetches repo.json again and trusts
 * the fingerprint it obtained itself.
 */
@Serializable
data class DeviceSyncRepoDelta(
    /** ADD or REMOVE. */
    val op: String,
    /** anime, manga or novel. */
    val kind: String,
    val urls: List<String> = emptyList(),
    /** Wall clock of the local edit; compared with the receiver's last synced watermark. */
    val lastEditedAt: Long = 0L,
    val author: String = "",
)

/** Persistent watermark of one repository section. Never contains a secret. */
@Serializable
internal data class DeviceSyncRepoMarker(
    val lastEditedAt: Long = 0L,
    val lastEditedAuthor: String = "",
    val lastSyncedAt: Long = 0L,
    val syncedUrls: Set<String> = emptySet(),
    /** The two events of a local edit stay pending until every active peer acknowledges them. */
    val pendingOpIds: List<String> = emptyList(),
    val pendingEditedAt: Long = 0L,
)

@Serializable
data class DeviceSyncSnapshot(
    val deviceId: String,
    val generatedAt: Long = 0L,
    val revision: Long = 0L,
    val entries: List<DeviceSyncEntry> = emptyList(),
    val filters: List<DeviceSyncFilter> = emptyList(),
    val categoryOps: List<DeviceSyncCategoryOp> = emptyList(),
    val categoryStates: List<DeviceSyncCategoryState> = emptyList(),
)

/** Small delta record kept in the outbox until every known peer acknowledges it. */
@Serializable
data class DeviceSyncEvent(
    val opId: String,
    val author: String,
    val seq: Long = 0L,
    val createdAt: Long = 0L,
    val revision: Long = 0L,
    val entry: DeviceSyncEntry? = null,
    val filter: DeviceSyncFilter? = null,
    val categoryOp: DeviceSyncCategoryOp? = null,
    val repoDelta: DeviceSyncRepoDelta? = null,
    val snapshot: DeviceSyncSnapshot? = null,
)

/**
 * Persistent send cursor. It uses the event itself instead of its outbox file name: ACKs delete
 * those files as soon as every peer confirms, so a file-based cursor restarted from zero and kept
 * resending the same batch forever.
 */
@Serializable
internal data class OutboxCursor(val createdAt: Long, val opId: String)

/** Events newer than the cursor, with a stable tie-breaker for events created in the same ms. */
internal fun List<DeviceSyncEvent>.after(cursor: OutboxCursor?): List<DeviceSyncEvent> =
    if (cursor == null) {
        this
    } else {
        filter {
            it.createdAt > cursor.createdAt ||
                (it.createdAt == cursor.createdAt && it.opId > cursor.opId)
        }
    }

/** First bounded slice of a list, used for both tests and the durable outbox. */
internal fun List<DeviceSyncEvent>.nextBatch(maxEvents: Int, maxChars: Int): List<DeviceSyncEvent> {
    val batch = mutableListOf<DeviceSyncEvent>()
    var chars = 0
    for (event in this) {
        val size = runCatching { event.toJson().length }.getOrDefault(0)
        if (batch.isNotEmpty() && (batch.size >= maxEvents || chars + size > maxChars)) break
        batch += event
        chars += size
    }
    return batch
}

/**
 * Splits one library entry with too many chapters into several independent events. The applier
 * merges chapter keys, so a partial entry is safe: missing chapters are inserted and known ones are
 * updated without deleting anything. Every chunk gets its own opId because pruning is per event;
 * the first keeps the original id so an ACK already received for it still counts.
 */
internal fun DeviceSyncEvent.splitForSize(maxChars: Int): List<DeviceSyncEvent> {
    val entry = entry ?: return listOf(this)
    if (toJson().length <= maxChars || entry.chapters.size <= 1) return listOf(this)

    val chunks = mutableListOf<DeviceSyncEvent>()
    var start = 0
    while (start < entry.chapters.size) {
        // Size the payload with the opId it will actually carry: a fresh UUID is 29 chars longer
        // than the original id, and ignoring that made the last chunk exceed maxChars.
        val chunkOpId = if (chunks.isEmpty()) opId else UUID.randomUUID().toString()
        var low = start + 1
        var high = entry.chapters.size
        // Always make progress, even if one chapter alone cannot fit under the limit.
        var best = start + 1
        while (low <= high) {
            val end = (low + high) / 2
            val size = copy(
                opId = chunkOpId,
                entry = entry.copy(chapters = entry.chapters.subList(start, end).toList()),
            ).toJson().length
            if (size <= maxChars) {
                best = end
                low = end + 1
            } else {
                high = end - 1
            }
        }
        val chunk = entry.copy(chapters = entry.chapters.subList(start, best).toList())
        chunks += copy(opId = chunkOpId, entry = chunk)
        start = best
    }
    return chunks
}

/**
 * Splits events before serialization. A single envelope with thousands of entries made
 * `Json.encodeToString` try to allocate ~129 MB in one array and crashed the app.
 */
internal fun List<DeviceSyncEvent>.batched(maxEvents: Int, maxChars: Int): List<List<DeviceSyncEvent>> {
    val batches = mutableListOf<List<DeviceSyncEvent>>()
    val current = mutableListOf<DeviceSyncEvent>()
    var chars = 0
    forEach { event ->
        val size = runCatching { event.toJson().length }.getOrDefault(0)
        if (current.isNotEmpty() && (current.size >= maxEvents || chars + size > maxChars)) {
            batches += current.toList()
            current.clear()
            chars = 0
        }
        current += event
        chars += size
    }
    if (current.isNotEmpty()) batches += current.toList()
    return batches
}

/** Pairing metadata travels in the clear: it contains no secret and no library data. */
@Serializable
data class DevicePairingMessage(
    val type: String,
    val from: String,
    val deviceName: String = "",
    val deviceModel: String = "",
    /** "stable", "preview" or "debug"; blank for peers from older builds. */
    val variant: String = "",
    /** The sender's [DeviceSyncCrossVersionDirection] name. */
    val crossPolicy: String = "",
    val endpoint: String = "",
    val endpoints: List<String> = emptyList(),
    val code: String = "",
    val relayUrl: String = "",
    val to: String = "",
    val confirmed: Boolean = false,
    val sentAt: Long = 0L,
)

/** Every library payload is AES-GCM encrypted before it leaves the device. */
@Serializable
data class DeviceSyncEnvelope(
    val type: String,
    val from: String,
    val to: String = "",
    val code: String,
    val iv: String,
    val ciphertext: String,
    val sentAt: Long = 0L,
)

/** Decrypted content of [DeviceSyncEnvelope]. */
@Serializable
data class DeviceSyncMessage(
    val type: String,
    val from: String,
    val to: String = "",
    val deviceName: String = "",
    val deviceModel: String = "",
    val variant: String = "",
    val crossPolicy: String = "",
    val endpoint: String = "",
    /** All LAN addresses of the sender, so replies can skip an unreachable adapter. */
    val endpoints: List<String> = emptyList(),
    val events: List<DeviceSyncEvent> = emptyList(),
    val acks: List<String> = emptyList(),
    val snapshot: DeviceSyncSnapshot? = null,
    /**
     * Bounded sync session: START -> START_ACK -> EVENTS -> END -> END_ACK. A peer only sends its
     * deltas after the other side accepted the start, and a new session is needed for the next
     * batch, so an idle link stops generating traffic instead of heartbeating forever.
     */
    val sessionId: String = "",
    /** Compact digest of the sender's library, used as the "already in sync" comparison event. */
    val stateDigest: String = "",
    /** True in START_ACK when both digests matched: no delta replay is needed. */
    val stateMatches: Boolean = false,
    /** True in END_ACK when the receiver's state matched the digest after applying the batch. */
    val sessionVerified: Boolean = false,
    /** Fresh nonce of this handshake step; blank only for a pre-MAC peer. */
    val verifyNonce: String = "",
    /**
     * HMAC-SHA256 over the handshake transcript, derived locally from the pairing key. Unlike a
     * displayed fingerprint, this is checked by the engine before a peer becomes "Vinculado".
     */
    val verifyMac: String = "",
    val sentAt: Long = 0L,
)

@Serializable
data class DeviceSyncPeer(
    val deviceId: String,
    val name: String,
    val model: String,
    val endpoint: String,
    /** Kept alongside [endpoint] so later syncs can try every known address. */
    val endpoints: List<String> = emptyList(),
    val code: String,
    val variant: String = "",
    val crossPolicy: String = "",
    val trustedAt: Long = 0L,
    val lastSeen: Long = 0L,
    /**
     * Set only after this device has proof that the peer completed the encrypted handshake.
     * A saved peer alone is not a link: it used to make the UI say "Vinculado" while the other
     * device was still waiting for VERIFY_ACK.
     */
    val verifiedAt: Long = 0L,
)

/** Honest "linked" test: a peer from an old session or an unverified handshake does not count. */
internal fun DeviceSyncPeer.isVerifiedFor(code: String): Boolean =
    verifiedAt > 0L && (code.isBlank() || this.code == code)

@Serializable
data class DeviceSyncConfig(
    val deviceId: String = "",
    val code: String = "",
    val password: String = "",
    /**
     * Optional own relay base URL. Blank means the integrated relay is used automatically when
     * [networkMode] is [DeviceSyncNetworkMode.ANY]; [DeviceSyncNetworkMode.WIFI] never relays.
     */
    val relayUrl: String = "",
    /** Local network first; [DeviceSyncNetworkMode.ANY] also falls back to the relay. */
    val networkMode: DeviceSyncNetworkMode = DeviceSyncNetworkMode.ANY,
    /**
     * True once the user picked a mode in Settings. Configs from 0.4.49-0.4.51 lack it (or were
     * saved with the old WIFI default), so [migrateLegacyNetworkMode] moves them back to ANY.
     */
    val networkModeChosen: Boolean = false,
    /**
     * Whether this device offers its portable player/reader preferences to peers. The sender
     * decides what it sends; the receiver always accepts the allowed portable keys so an off
     * toggle on one side never drops settings sent by the other.
     */
    val syncDeviceSettings: Boolean = false,
    /**
     * Opt-in: with this off, closing the app stops syncing. With this on, a WorkManager job keeps
     * syncing for five minutes after the last real event/ACK, then stops until the app is opened.
     * The password stays local and is never part of a job request or QR.
     */
    val backgroundSync: Boolean = false,
    /** Whether Stable/Preview peers sync automatically; manual sync and the section toggle override it. */
    val crossVersionAutoSync: Boolean = true,
    /** Direction policy for peers from the other app variant. Same-version peers ignore it. */
    val crossVersionDirection: DeviceSyncCrossVersionDirection = DeviceSyncCrossVersionDirection.BOTH,
    /**
     * On by default: sync traffic (including the relay) uses only Wi-Fi/Ethernet. A device on
     * mobile data keeps its changes locally until an unmetered network is available. Pairing is
     * user-initiated and stays possible, but no library payload is sent over mobile data.
     */
    val wifiOnly: Boolean = true,
    val peers: List<DeviceSyncPeer> = emptyList(),
    /**
     * True only after the user published this device. A leftover code/password must never turn a
     * joiner (or a device whose peers were forgotten) into a QR publisher on the next restart.
     */
    val hosting: Boolean = false,
    /**
     * An unfinished join survives a restart. The joiner must be able to get back to the password
     * screen instead of silently appearing paired while the host never verified the secret.
     */
    val joinTarget: DevicePairingMessage? = null,
    /**
     * When this device sent VERIFY_ACK. A legacy peer that never sends VERIFY_ACK_ACK is only
     * considered linked after ciphertext it produced following that answer. Persisted so a
     * restart cannot downgrade a link that was already complete.
     */
    val verifyAckSentAt: Long = 0L,
    /** The nonce we put in VERIFY_ACK, needed to bind the joiner's final confirmation. */
    val verifyAckNonce: String = "",
    /**
     * Recent VERIFY_ACK nonces that may still be confirmed. The joiner retries VERIFY every few
     * seconds, so several answers are in flight at once; accepting only the newest one made the
     * final confirmation arrive "too late" and left the host permanently unverified.
     */
    val verifyAckNonces: List<String> = emptyList(),
)

/**
 * Upgrading from 0.4.49-0.4.51 left existing installs on WIFI, which disabled local fallback via
 * the relay and broke WSA<->phone sync. ANY still tries the local network first, so once a legacy
 * config has not explicitly chosen a mode, move it back to ANY.
 */
internal fun DeviceSyncConfig.migrateLegacyNetworkMode(): DeviceSyncConfig =
    if (!networkModeChosen && networkMode == DeviceSyncNetworkMode.WIFI) {
        copy(networkMode = DeviceSyncNetworkMode.ANY, networkModeChosen = true)
    } else {
        this
    }

/** Keep only a small, bounded window of handshake answers. */
internal const val MAX_VERIFY_ACK_NONCES = 8

internal fun DeviceSyncConfig.rememberVerifyAckNonce(nonce: String): DeviceSyncConfig {
    if (nonce.isBlank()) return this
    return copy(
        verifyAckNonce = nonce,
        verifyAckNonces = (verifyAckNonces + nonce).takeLast(MAX_VERIFY_ACK_NONCES),
    )
}

/** Include the compatibility field so a config saved by 0.1.57 keeps working after the upgrade. */
internal fun DeviceSyncConfig.verifyAckNonceCandidates(): List<String> =
    (verifyAckNonces + verifyAckNonce)
        .filter { it.isNotBlank() }
        .distinct()

fun DeviceSyncSnapshot.toJson(): String = deviceSyncJson.encodeToString(this)
fun String.toDeviceSyncSnapshot(): DeviceSyncSnapshot = deviceSyncJson.decodeFromString(this)

fun DeviceSyncEvent.toJson(): String = deviceSyncJson.encodeToString(this)
fun String.toDeviceSyncEvent(): DeviceSyncEvent = deviceSyncJson.decodeFromString(this)

fun DeviceSyncMessage.toJson(): String = deviceSyncJson.encodeToString(this)
fun String.toDeviceSyncMessage(): DeviceSyncMessage = deviceSyncJson.decodeFromString(this)

fun DeviceSyncEnvelope.toJson(): String = deviceSyncJson.encodeToString(this)
fun String.toDeviceSyncEnvelope(): DeviceSyncEnvelope = deviceSyncJson.decodeFromString(this)

fun DevicePairingMessage.toJson(): String = deviceSyncJson.encodeToString(this)
fun String.toDevicePairingMessage(): DevicePairingMessage = deviceSyncJson.decodeFromString(this)

fun DeviceSyncConfig.toJson(): String = deviceSyncJson.encodeToString(this)
fun String.toDeviceSyncConfig(): DeviceSyncConfig = deviceSyncJson.decodeFromString(this)
