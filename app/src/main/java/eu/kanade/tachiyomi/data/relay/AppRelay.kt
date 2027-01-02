package eu.kanade.tachiyomi.data.relay

import eu.kanade.tachiyomi.BuildConfig
import okhttp3.Headers

/** Relays used by the app. */
object AppRelay {
    /** Built-in watch party relay, kept for compatibility with existing rooms and older builds. */
    const val WATCH_PARTY_ADDRESS = "https://watch-party.animetail-party.workers.dev"

    /** Own relay (same Worker code) used automatically by device sync and first for watch party. */
    const val EXTYOMI_ADDRESS = "https://watchserverextyomi.extyomiapp-c25.workers.dev"
    const val DEVICE_SYNC_ADDRESS = EXTYOMI_ADDRESS

    /** One-click Cloudflare deployment of the same Worker, for BYOW (Bring Your Own Worker). */
    const val DEPLOY_WORKER_URL =
        "https://deploy.workers.cloudflare.com/?url=https://github.com/PepeTheCarton17/ExtYomi_Extension_Player-Preview/tree/main/tools/watch-party-server"

    // Only the official builds have a key, and the server can work without asking for one.
    val headers: Headers = BuildConfig.WATCH_PARTY_KEY.let {
        if (it.isEmpty()) Headers.headersOf() else Headers.headersOf("X-App-Key", it)
    }
}
