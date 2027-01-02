package eu.kanade.tachiyomi.data.relay

import eu.kanade.tachiyomi.BuildConfig
import okhttp3.Headers

/** Relays used by the app. */
object AppRelay {
    /** Built-in watch party relay, kept for compatibility with existing rooms and older builds. */
    const val WATCH_PARTY_ADDRESS = "https://watch-party.animetail-party.workers.dev"

    /** Own relay (same Worker code) used automatically by device sync. */
    const val DEVICE_SYNC_ADDRESS = "https://watchserverextyomi.extyomiapp-c25.workers.dev"

    // Only the official builds have a key, and the server can work without asking for one.
    val headers: Headers = BuildConfig.WATCH_PARTY_KEY.let {
        if (it.isEmpty()) Headers.headersOf() else Headers.headersOf("X-App-Key", it)
    }
}
