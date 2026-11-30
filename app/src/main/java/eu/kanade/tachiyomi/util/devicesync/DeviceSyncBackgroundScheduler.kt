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

    fun schedule(context: Context, immediate: Boolean = false, wifiOnly: Boolean = true) {
        val request = OneTimeWorkRequestBuilder<DeviceSyncBackgroundWorker>()
            .setConstraints(
                Constraints.Builder()
                    // Wi-Fi/Ethernet only by default; the same rule as the foreground loops.
                    .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                    .build(),
            )
            .setInitialDelay(if (immediate) 0L else CYCLE_DELAY_MS, TimeUnit.MILLISECONDS)
            .addTag(TAG)
            .build()
        // The worker re-arms itself from inside doWork(). REPLACE there cancels the worker that
        // is still running, so the cycle was interrupted before it could send its batch and the
        // chain churned every few seconds. APPEND_OR_REPLACE queues the next run after the current
        // one finishes and still replaces a cancelled/expired chain when the app resumes.
        context.applicationContext.workManager.enqueueUniqueWork(
            WORK_NAME,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request,
        )
    }

    fun cancel(context: Context) {
        context.applicationContext.workManager.cancelUniqueWork(WORK_NAME)
    }

    /**
     * Called at process start, when the app enters and leaves the foreground, and when the toggle
     * changes. [force] restarts the idle window: opening the app must resume a paused chain even
     * when nothing changed while it was closed. [immediate] hands off from the foreground loops
     * without a three second gap when the app goes to the background.
     */
    suspend fun rescheduleIfEnabled(
        context: Context,
        force: Boolean = false,
        immediate: Boolean = false,
    ) {
        val appContext = context.applicationContext
        val store = DeviceSyncStore(appContext)
        val config = store.loadConfig()
        if (!config.backgroundSync) {
            cancel(appContext)
            return
        }
        if (force) store.touchActivity()
        schedule(appContext, immediate = immediate, wifiOnly = config.wifiOnly)
    }
}
