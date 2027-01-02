package eu.kanade.tachiyomi.data.relay

import eu.kanade.tachiyomi.BuildConfig
import okhttp3.Headers

/** The relay the app runs for watch parties and device sync. */
object AppRelay {
    const val ADDRESS = "https://watch-party.animetail-party.workers.dev"

    // Only the official builds have a key, and the server can work without asking for one.
    val headers: Headers = BuildConfig.WATCH_PARTY_KEY.let {
        if (it.isEmpty()) Headers.headersOf() else Headers.headersOf("X-App-Key", it)
    }
}
