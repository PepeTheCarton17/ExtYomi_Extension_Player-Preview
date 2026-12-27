package eu.kanade.tachiyomi.ui.player.loader

import android.app.Application
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SerializableHoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.SerializableVideo.Companion.toVideoList
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import logcat.LogPriority
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import eu.kanade.tachiyomi.animesource.model.SerializableHoster.Companion.serialize as serializeHosters
import eu.kanade.tachiyomi.animesource.model.SerializableVideo.Companion.serialize as serializeVideos

/**
 * Cache for the hoster and video lists returned by online sources, kept in memory and, with a
 * [store], on disk so it survives app restarts. Entries only go away when they expire or are
 * cleared from the settings.
 *
 * Extracting links is the slowest part of opening an episode, and the same lists are requested
 * again when reopening the player, switching back to an episode or downloading it. Hoster lists
 * (the embeds of an episode page) rarely change, so they live for [hosterTtl]. Video lists hold
 * signed stream URLs that stop working after a few hours, so they expire after [videoTtl].
 * A zero TTL turns off caching for that kind of list.
 *
 * Only unresolved lists are stored; resolving still runs on every playback.
 *
 * Ported from Animetail (Apache-2.0).
 */
class HosterCache(
    private val hosterTtl: () -> Duration = { DEFAULT_HOSTER_TTL },
    private val videoTtl: () -> Duration = { DEFAULT_VIDEO_TTL },
    private val maxEpisodes: Int = DEFAULT_MAX_EPISODES,
    private val maxHosters: Int = DEFAULT_MAX_HOSTERS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val store: HosterCacheStore? = null,
) {
    // Lists fetched in incognito mode are kept in memory only.
    private class Entry<T>(val value: T, val storedAt: Long, val persisted: Boolean = true)

    private val hosters = BoundedMap<String, Entry<List<Hoster>>>(maxEpisodes)
    private val videos = BoundedMap<String, Entry<List<Video>>>(maxHosters)

    private var restored = store == null
    private val writeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var writeJob: Job? = null
    private val writeLock = Any()

    @Volatile
    private var writeGeneration = 0L

    fun getHosters(sourceId: Long, episodeUrl: String): List<Hoster>? = synchronized(this) {
        restoreIfNeeded()
        val key = episodeKey(sourceId, episodeUrl)
        // Hosters sent with their videos, like the placeholder of extensions without hosters, hold
        // stream links that expire like any video list.
        hosters.freshValue(key, hosters[key]?.value?.let(::hosterTtlFor) ?: hosterTtl())
    }

    /** Names of the hosters cached for any episode of the source, even expired ones. */
    fun hosterNames(sourceId: Long): List<String> = synchronized(this) {
        restoreIfNeeded()
        val prefix = "$sourceId$KEY_SEPARATOR"
        hosters.filterKeys { it.startsWith(prefix) }.values
            .flatMap { entry -> entry.value }
            .flatMap { hoster ->
                if (hoster.hosterName == Hoster.NO_HOSTER_LIST) {
                    // Extensions without a hoster list put the server in the video title.
                    hoster.videoList.orEmpty().map { HosterPriority.serverName(it.videoTitle) }
                } else {
                    listOf(hoster.hosterName)
                }
            }
            .filter { it.isNotBlank() && it != Hoster.NO_HOSTER_LIST }
            .distinctBy { it.lowercase() }
    }

    fun putHosters(sourceId: Long, episodeUrl: String, hosterList: List<Hoster>, persist: Boolean = true) {
        if (hosterList.isEmpty() || hosterTtlFor(hosterList) == Duration.ZERO) return
        update { hosters[episodeKey(sourceId, episodeUrl)] = Entry(hosterList, clock(), persist) }
    }

    fun getVideos(sourceId: Long, hoster: Hoster, episodeUrl: String = ""): List<Video>? = synchronized(this) {
        restoreIfNeeded()
        videos.freshValue(videoKey(sourceId, hoster, episodeUrl), videoTtl())
    }

    fun putVideos(
        sourceId: Long,
        hoster: Hoster,
        videoList: List<Video>,
        persist: Boolean = true,
        episodeUrl: String = "",
    ) {
        if (videoList.isEmpty() || videoTtl() == Duration.ZERO) return
        update { videos[videoKey(sourceId, hoster, episodeUrl)] = Entry(videoList, clock(), persist) }
    }

    /**
     * Keeps the resolved link of a quality in its cached video list so switching back to it (or
     * reopening the episode) can play the cached resource without resolving it again. The rest of
     * the list is kept as it is.
     */
    fun rememberResolvedVideo(
        sourceId: Long,
        hoster: Hoster,
        episodeUrl: String,
        original: Video,
        resolved: Video,
    ) {
        val key = videoKey(sourceId, hoster, episodeUrl)
        val current = synchronized(this) {
            restoreIfNeeded()
            videos[key]?.value
        } ?: return
        if (current.none { matchesVideo(it, original) }) return
        if (current.none { matchesVideo(it, original) && it != resolved }) return
        update {
            val entry = videos[key] ?: return@update
            val updated = entry.value.map { video ->
                if (matchesVideo(video, original)) resolved else video
            }
            if (updated != entry.value) {
                // Resolved links are signed and expire: keep them in memory only, never on disk.
                videos[key] = Entry(updated, clock(), persisted = false)
            }
        }
    }

    private fun matchesVideo(candidate: Video, original: Video): Boolean {
        val sameTitle = candidate.videoTitle.trim().equals(original.videoTitle.trim(), ignoreCase = true)
        if (!sameTitle) return false
        return candidate.videoUrl == original.videoUrl ||
            !candidate.initialized ||
            !original.initialized
    }

    /** Drops the video list of a single [hoster], e.g. after one of its links failed to play. */
    fun invalidateVideos(sourceId: Long, hoster: Hoster, episodeUrl: String = "") {
        update {
            if (episodeUrl.isNotBlank()) {
                videos.remove(videoKey(sourceId, hoster, episodeUrl))
            } else {
                val prefix = hosterKey(sourceId, hoster) + KEY_SEPARATOR
                videos.keys.removeAll { it.startsWith(prefix) }
            }
        }
    }

    /** Drops the hoster list of an episode along with the video lists of every hoster in it. */
    fun invalidateEpisode(sourceId: Long, episodeUrl: String) {
        update {
            hosters.remove(episodeKey(sourceId, episodeUrl))
            // Also drop orphan video lists whose hoster is no longer in the (expired) hoster list.
            val sourcePrefix = "$sourceId$KEY_SEPARATOR"
            val episodeSuffix = KEY_SEPARATOR + episodeUrl
            videos.keys.removeAll { it.startsWith(sourcePrefix) && it.endsWith(episodeSuffix) }
        }
    }

    /** Writes to disk right away, so call it off the main thread. */
    fun clearSource(sourceId: Long) {
        val prefix = "$sourceId$KEY_SEPARATOR"
        update(writeNow = true) {
            hosters.keys.removeAll { it.startsWith(prefix) }
            videos.keys.removeAll { it.startsWith(prefix) }
        }
    }

    /** Writes to disk right away, so call it off the main thread. */
    fun clear() {
        update(writeNow = true) {
            hosters.clear()
            videos.clear()
        }
    }

    // Links served from the device itself (TorrServer, Mega and other local relays) point to a
    // server that is gone after a restart, so restoring them would only produce a black player.
    fun toSnapshot(): HosterCacheSnapshot = synchronized(this) {
        restoreIfNeeded()
        HosterCacheSnapshot(
            hosters = hosters
                .filterValues { entry ->
                    entry.persisted &&
                        entry.value.none { hoster -> hoster.videoList.orEmpty().any(Video::isServedLocally) }
                }
                .map { (key, entry) -> HosterCacheSnapshot.Entry(key, entry.value.serializeHosters(), entry.storedAt) },
            videos = videos
                .filterValues { entry -> entry.persisted && entry.value.none(Video::isServedLocally) }
                .map { (key, entry) -> HosterCacheSnapshot.Entry(key, entry.value.serializeVideos(), entry.storedAt) },
        )
    }

    /** Approximate space taken by the saved links, of one source or of all when [sourceId] is null. */
    fun sizeBytes(sourceId: Long? = null): Long {
        val snapshot = toSnapshot()
        return (snapshot.hosters + snapshot.videos)
            .filter { sourceId == null || it.key.startsWith("$sourceId$KEY_SEPARATOR") }
            .sumOf { it.key.length + it.list.length.toLong() }
    }

    /** Adds the unexpired entries of [snapshot], skipping any list that no longer parses. */
    fun restore(snapshot: HosterCacheSnapshot) = synchronized(this) {
        snapshot.hosters.restoreInto(hosters, hosterTtl()) { it.toHosterList() }
        snapshot.videos.restoreInto(videos, videoTtl()) { it.toVideoList() }
    }

    private fun <T> List<HosterCacheSnapshot.Entry>.restoreInto(
        target: BoundedMap<String, Entry<T>>,
        ttl: Duration,
        parse: (String) -> T,
    ) {
        filter { clock() - it.storedAt < ttl.inWholeMilliseconds }.forEach { stored ->
            try {
                target[stored.key] = Entry(parse(stored.list), stored.storedAt)
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Skipping unreadable cached hoster list" }
            }
        }
    }

    // Reading the file is deferred to the first lookup, which runs off the main thread.
    private fun restoreIfNeeded() {
        if (restored) return
        restored = true
        store?.read()?.let(::restore)
    }

    // A clear is written at once: with the delayed write, closing the app right after it would bring
    // the cleared lists back. Every change bumps a generation so an older scheduled write can never
    // overwrite a newer one (e.g. a clear followed by a write already in flight).
    private fun update(writeNow: Boolean = false, change: () -> Unit) {
        var generation = 0L
        var snapshot: HosterCacheSnapshot? = null
        synchronized(this) {
            restoreIfNeeded()
            change()
            writeGeneration++
            generation = writeGeneration
            if (writeNow) {
                writeJob?.cancel()
                snapshot = toSnapshot()
            }
        }

        val store = store ?: return
        if (writeNow) {
            writeSnapshot(generation, snapshot!!, store)
        } else {
            scheduleWrite(generation, store)
        }
    }

    // Opening an episode stores one list per hoster in a burst, so they're written together.
    private fun scheduleWrite(generation: Long, store: HosterCacheStore) {
        writeJob?.cancel()
        writeJob = writeScope.launch {
            delay(WRITE_DELAY)
            val snapshot = synchronized(this@HosterCache) {
                if (generation != writeGeneration) return@launch
                toSnapshot()
            }
            writeSnapshot(generation, snapshot, store)
        }
    }

    // The writer lock is always taken without holding the cache lock, so a write in progress can
    // never deadlock with a change that needs the writer lock.
    private fun writeSnapshot(generation: Long, snapshot: HosterCacheSnapshot, store: HosterCacheStore) {
        synchronized(writeLock) {
            if (generation == writeGeneration) store.write(snapshot)
        }
    }

    private fun <T> BoundedMap<String, Entry<T>>.freshValue(key: String, ttl: Duration): T? {
        val entry = get(key) ?: return null
        if (clock() - entry.storedAt < ttl.inWholeMilliseconds) return entry.value
        remove(key)
        return null
    }

    private fun episodeKey(sourceId: Long, episodeUrl: String) = "$sourceId$KEY_SEPARATOR$episodeUrl"

    // A source lists a hoster's videos from the hoster alone, so the key is every field it can read.
    private fun hosterKey(sourceId: Long, hoster: Hoster) =
        listOf(sourceId, hoster.hosterUrl, hoster.hosterName, hoster.internalData).joinToString(KEY_SEPARATOR)

    /**
     * Video lists depend on the episode too. Extensions without a hoster list send the same hoster
     * (`NO_HOSTER_LIST`) for every episode, so without the episode in the key the first extracted
     * stream was reused for every anime of that source.
     */
    private fun videoKey(sourceId: Long, hoster: Hoster, episodeUrl: String) =
        hosterKey(sourceId, hoster) + KEY_SEPARATOR + episodeUrl

    private fun hosterTtlFor(list: List<Hoster>): Duration =
        if (list.any { it.videoList != null }) minOf(hosterTtl(), videoTtl()) else hosterTtl()

    private class BoundedMap<K, V>(private val maxSize: Int) : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > maxSize
    }

    companion object {
        val DEFAULT_HOSTER_TTL = 24.hours
        val DEFAULT_VIDEO_TTL = 2.hours
        private const val DEFAULT_MAX_EPISODES = 50
        private const val DEFAULT_MAX_HOSTERS = 300
        private val WRITE_DELAY = 1.seconds

        // Keys used to contain "|", which can also appear inside hoster URLs and internal data and
        // made one entry a prefix of another. The NUL separator avoids that; the file name is bumped
        // so old keys are discarded instead of lingering until they expire.
        private const val KEY_SEPARATOR = "\u0000"
        private const val STORE_FILE_NAME = "hoster_cache_v2.json"

        @Volatile
        private var sharedInstance: HosterCache? = null

        /**
         * Cache shared by the player, the episode options dialog and the downloader, expiring
         * after the durations set in the player settings.
         */
        fun shared(): HosterCache {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: run {
                    val preferences: PlayerPreferences = Injekt.get()
                    val hosterListMinutes = preferences.hosterListCacheMinutes()
                    val videoMinutes = preferences.hosterCacheMinutes()
                    val cacheDir = Injekt.get<Application>().cacheDir
                    File(cacheDir, "hoster_cache.json").delete()
                    HosterCache(
                        hosterTtl = { hosterListMinutes.get().minutes },
                        videoTtl = { videoMinutes.get().minutes },
                        store = HosterCacheStore(File(cacheDir, STORE_FILE_NAME)),
                    ).also { sharedInstance = it }
                }
            }
        }
    }
}

/** Links served by a relay on this device stop working when the process/server dies. */
private fun Video.isServedLocally(): Boolean {
    val host = videoUrl.toHttpUrlOrNull()?.host?.lowercase() ?: return false
    return host == "localhost" ||
        host == "127.0.0.1" ||
        host == "0.0.0.0" ||
        host == "::1" ||
        host == "[::1]"
}
