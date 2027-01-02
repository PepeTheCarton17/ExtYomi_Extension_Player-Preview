package eu.kanade.tachiyomi.extension.manga.installer

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import androidx.annotation.CallSuper
import androidx.core.content.ContextCompat
import eu.kanade.tachiyomi.extension.InstallStep
import eu.kanade.tachiyomi.extension.manga.MangaExtensionManager
import uy.kohesive.injekt.injectLazy
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference

/**
 * Base implementation class for extension installer. To be used inside a foreground [Service].
 */
abstract class InstallerManga(private val service: Service) {

    private val extensionManager: MangaExtensionManager by injectLazy()

    private val lock = Any()
    private var waitingInstall = AtomicReference<Entry>(null)
    private val queue = Collections.synchronizedList(mutableListOf<Entry>())

    private val cancelReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val downloadId = intent.getLongExtra(EXTRA_DOWNLOAD_ID, -1).takeIf { it >= 0 } ?: return
            cancelQueue(downloadId)
        }
    }

    // Lets an out-of-process component (e.g. the legacy install Activity) report a finished install
    // so the queue advances to the next entry — keeping the system prompts serialized.
    private val continueReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val downloadId = intent.getLongExtra(EXTRA_DOWNLOAD_ID, -1).takeIf { it >= 0 } ?: return
            val step = intent.getStringExtra(EXTRA_INSTALL_STEP)
                ?.let { runCatching { InstallStep.valueOf(it) }.getOrNull() } ?: return
            continueQueue(downloadId, step)
        }
    }

    /**
     * Installer readiness. If false, queue check will not run.
     *
     * @see checkQueue
     */
    abstract var ready: Boolean

    /**
     * Add an item to install queue.
     *
     * @param downloadId Download ID as known by [MangaExtensionManager]
     * @param uri Uri of APK to install
     */
    fun addToQueue(downloadId: Long, uri: Uri) {
        if (!extensionManager.isInstallActive(downloadId)) return
        synchronized(lock) {
            if (queue.any { it.downloadId == downloadId } ||
                waitingInstall.get()?.downloadId == downloadId
            ) {
                return
            }
            queue.add(Entry(downloadId, uri))
        }
        // Mark as queued; if it can be processed right away, [processEntry] flips it to Installing.
        if (!extensionManager.updateInstallStep(downloadId, InstallStep.Queued)) {
            synchronized(lock) { queue.removeAll { it.downloadId == downloadId } }
        }
        checkQueue()
    }

    /**
     * Proceeds to install the APK of this entry inside this method. Call [continueQueue]
     * when the install process for this entry is finished to continue the queue.
     *
     * @param entry The [Entry] of item to process
     * @see continueQueue
     */
    @CallSuper
    open fun processEntry(entry: Entry) {
        extensionManager.setInstalling(entry.downloadId)
    }

    /**
     * Aborts an entry that is removed from the queue. Override this to cancel/abandon an active
     * installation (e.g. a PackageInstaller session). Returning false keeps the entry in place.
     *
     * @return true if this entry can be removed from queue.
     */
    open fun cancelEntry(entry: Entry): Boolean {
        return true
    }

    /**
     * Tells the queue to continue processing the next entry and updates the install step
     * of the completed entry ([waitingInstall]) to [MangaExtensionManager].
     *
     * @param downloadId Download ID as known by [MangaExtensionManager]
     * @param resultStep new install step for the processed entry.
     * @see waitingInstall
     */
    fun continueQueue(downloadId: Long, resultStep: InstallStep) {
        synchronized(lock) {
            val completedEntry = waitingInstall.get() ?: return
            if (completedEntry.downloadId != downloadId) return
            waitingInstall.set(null)
            extensionManager.updateInstallStep(downloadId, resultStep)
        }
        checkQueue()
    }

    /**
     * Checks the queue. The provided service will be stopped if the queue is empty.
     * Will not be run when not ready.
     *
     * @see ready
     */
    fun checkQueue() {
        if (!ready) {
            return
        }
        synchronized(lock) {
            if (waitingInstall.get() != null) {
                return
            }
            while (true) {
                val nextEntry = queue.removeFirstOrNull()
                if (nextEntry == null) {
                    service.stopSelf()
                    return
                }
                // A download may have been cancelled before its queue broadcast was processed.
                if (!extensionManager.isInstallActive(nextEntry.downloadId)) {
                    continue
                }
                waitingInstall.set(nextEntry)
                processEntry(nextEntry)
                return
            }
        }
    }

    /**
     * Call this method when the provided service is destroyed.
     */
    @CallSuper
    open fun onDestroy() {
        service.unregisterReceiver(cancelReceiver)
        service.unregisterReceiver(continueReceiver)
        val active: Entry?
        val pending: List<Entry>
        synchronized(lock) {
            active = waitingInstall.getAndSet(null)
            pending = queue.toList()
            queue.clear()
        }
        active?.let { entry ->
            cancelEntry(entry)
            extensionManager.updateInstallStep(entry.downloadId, InstallStep.Idle)
        }
        pending.forEach { extensionManager.updateInstallStep(it.downloadId, InstallStep.Idle) }
    }

    protected fun getActiveEntry(): Entry? = waitingInstall.get()

    /**
     * Cancels queue for the provided download ID if exists.
     *
     * @param downloadId Download ID as known by [MangaExtensionManager]
     */
    private fun cancelQueue(downloadId: Long) {
        var cancelled = false
        synchronized(lock) {
            val queued = queue.firstOrNull { it.downloadId == downloadId }
            if (queued != null) {
                if (cancelEntry(queued)) {
                    queue.remove(queued)
                    cancelled = true
                }
            } else {
                val active = waitingInstall.get()
                if (active != null && active.downloadId == downloadId) {
                    if (cancelEntry(active)) {
                        waitingInstall.set(null)
                        cancelled = true
                    }
                }
            }
        }
        if (cancelled) {
            extensionManager.updateInstallStep(downloadId, InstallStep.Idle)
            checkQueue()
        }
    }

    /**
     * Install item to queue.
     *
     * @param downloadId Download ID as known by [MangaExtensionManager]
     * @param uri Uri of APK to install
     */
    data class Entry(val downloadId: Long, val uri: Uri)

    init {
        ContextCompat.registerReceiver(
            service,
            cancelReceiver,
            IntentFilter(ACTION_CANCEL_QUEUE),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        ContextCompat.registerReceiver(
            service,
            continueReceiver,
            IntentFilter(ACTION_CONTINUE_QUEUE),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    companion object {
        private const val ACTION_CANCEL_QUEUE = "Installer.action.CANCEL_QUEUE"
        private const val ACTION_CONTINUE_QUEUE = "Installer.action.CONTINUE_QUEUE"
        private const val EXTRA_DOWNLOAD_ID = "Installer.extra.DOWNLOAD_ID"
        private const val EXTRA_INSTALL_STEP = "Installer.extra.INSTALL_STEP"

        /**
         * Attempts to cancel the installation entry for the provided download ID.
         *
         * @param downloadId Download ID as known by [MangaExtensionManager]
         */
        fun cancelInstallQueue(context: Context, downloadId: Long) {
            val intent = Intent(ACTION_CANCEL_QUEUE)
                .setPackage(context.packageName)
                .putExtra(EXTRA_DOWNLOAD_ID, downloadId)
            context.sendBroadcast(intent)
        }

        /**
         * Reports that the install for the provided download ID finished with [step], so the queue
         * advances to the next entry. Used by the legacy install Activity.
         */
        fun continueInstallQueue(context: Context, downloadId: Long, step: InstallStep) {
            val intent = Intent(ACTION_CONTINUE_QUEUE)
                .setPackage(context.packageName)
                .putExtra(EXTRA_DOWNLOAD_ID, downloadId)
                .putExtra(EXTRA_INSTALL_STEP, step.name)
            context.sendBroadcast(intent)
        }
    }
}
