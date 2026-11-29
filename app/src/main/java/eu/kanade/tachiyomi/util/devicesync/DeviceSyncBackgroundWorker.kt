package eu.kanade.tachiyomi.util.devicesync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * Bounded replacement for the engine loops while the app is closed. Each run performs one full
 * sync cycle and re-arms itself while there are unconfirmed events, even if the peer is off: those
 * events are the only way to notice its return. Heartbeats and peer `lastSeen` never touch
 * `last-activity.txt`, so a device with nothing left to deliver stops after five minutes.
 */
class DeviceSyncBackgroundWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        val store = DeviceSyncStore(context)
        val config = store.loadConfig()
        if (!config.backgroundSync) return Result.success()

        val pending = store.outgoingPending() + store.inboxCount()
        val idleFor = System.currentTimeMillis() - store.lastActivityAt()
        if (idleFor >= DeviceSyncBackgroundScheduler.IDLE_TIMEOUT_MS && pending == 0) {
            // Nothing to deliver and no recent activity: the user must open the app to resume. An
            // unconfirmed event is different: it is the only way to notice the peer coming back.
            // Only now release the listener that was kept up between cycles for the NAT peer.
            DeviceSyncEngine.stopBackground()
            DeviceSyncBackgroundScheduler.cancel(context)
            return Result.success()
        }

        return try {
            DeviceSyncEngine.syncOnceForBackground(context)
            val stillPending = store.outgoingPending() + store.inboxCount()
            val recentlyActive =
                System.currentTimeMillis() - store.lastActivityAt() <
                    DeviceSyncBackgroundScheduler.IDLE_TIMEOUT_MS
            if (stillPending > 0 || recentlyActive) {
                DeviceSyncBackgroundScheduler.schedule(
                    context,
                    wifiOnly = store.loadConfig().wifiOnly,
                )
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
