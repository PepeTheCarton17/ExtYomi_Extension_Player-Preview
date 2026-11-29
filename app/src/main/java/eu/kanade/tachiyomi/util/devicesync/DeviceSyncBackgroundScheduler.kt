package eu.kanade.tachiyomi.util.devicesync

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import eu.kanade.tachiyomi.util.system.workManager
import java.util.concurrent.TimeUnit

/**
 * Opt-in background syncing. There is no periodic job: every cycle is a short one-shot that
 * re-arms itself only while real events are arriving. When the quiet window expires the chain
 * simply ends, and only opening the app starts it again.
 */
internal object DeviceSyncBackgroundScheduler {

    const val WORK_NAME = "device-sync-background"
    const val TAG = "device_sync_background"
    const val IDLE_TIMEOUT_MS = 5 * 60_000L
    const val CYCLE_DELAY_MS = 3_000L

    fun schedule(context: Context) {
        val request = OneTimeWorkRequestBuilder<DeviceSyncBackgroundWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setInitialDelay(CYCLE_DELAY_MS, TimeUnit.MILLISECONDS)
            .addTag(TAG)
            .build()
        context.applicationContext.workManager.enqueueUniqueWork(
            WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    fun cancel(context: Context) {
        context.applicationContext.workManager.cancelUniqueWork(WORK_NAME)
    }

    /**
     * Called at process start, whenever the app returns to the foreground, and when the toggle
     * changes. [force] restarts the idle window: opening the app must resume a paused chain even
     * when nothing changed while it was closed.
     */
    suspend fun rescheduleIfEnabled(context: Context, force: Boolean = false) {
        val appContext = context.applicationContext
        val store = DeviceSyncStore(appContext)
        if (!store.loadConfig().backgroundSync) {
            cancel(appContext)
            return
        }
        if (force) store.touchActivity()
        schedule(appContext)
    }
}
