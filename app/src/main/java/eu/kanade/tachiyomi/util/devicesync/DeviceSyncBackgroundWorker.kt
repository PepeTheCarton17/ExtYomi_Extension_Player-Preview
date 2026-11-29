package eu.kanade.tachiyomi.util.devicesync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * Bounded replacement for the engine loops while the app is closed. Each run performs one full
 * sync cycle and re-arms itself only if there are pending events or a real event/ACK arrived
 * recently. Heartbeats and peer `lastSeen` never touch `last-activity.txt`, so an idle device
 * stops after five minutes instead of waking up every few seconds forever.
 */
class DeviceSyncBackgroundWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        val store = DeviceSyncStore(context)
        if (!store.loadConfig().backgroundSync) return Result.success()

        val idleFor = System.currentTimeMillis() - store.lastActivityAt()
        if (idleFor >= DeviceSyncBackgroundScheduler.IDLE_TIMEOUT_MS) {
            // No reschedule: the user must open the app to resume background syncing.
            DeviceSyncBackgroundScheduler.cancel(context)
            return Result.success()
        }

        return try {
            DeviceSyncEngine.syncOnceForBackground(context)
            val pending = store.outgoingPending() + store.inboxCount()
            val recentlyActive =
                System.currentTimeMillis() - store.lastActivityAt() <
                    DeviceSyncBackgroundScheduler.IDLE_TIMEOUT_MS
            if (pending > 0 || recentlyActive) {
                DeviceSyncBackgroundScheduler.schedule(context)
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }
}
