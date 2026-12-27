package eu.kanade.tachiyomi.ui.player

import android.widget.Toast
import eu.kanade.tachiyomi.util.system.toast
import `is`.xyz.mpv.MPVLib
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat

class PlayerObserver(val activity: PlayerActivity) :
    MPVLib.EventObserver,
    MPVLib.LogObserver {

    override fun eventProperty(property: String) {
        activity.runOnUiThread { activity.onObserverEvent(property) }
    }

    override fun eventProperty(property: String, value: Long) {
        activity.runOnUiThread { activity.onObserverEvent(property, value) }
    }

    override fun eventProperty(property: String, value: Boolean) {
        activity.runOnUiThread { activity.onObserverEvent(property, value) }
    }

    override fun eventProperty(property: String, value: String) {
        activity.runOnUiThread { activity.onObserverEvent(property, value) }
    }

    override fun eventProperty(property: String, value: Double) {
        activity.runOnUiThread { activity.onObserverEvent(property, value) }
    }

    override fun event(eventId: Int) {
        activity.runOnUiThread { activity.event(eventId) }
    }

    override fun efEvent(err: String?) {
        val errorMessage = err ?: "Error: File ended"
        logcat(LogPriority.ERROR) { errorMessage }
        // Handle on the UI queue: START_FILE/FILE_LOADED events are posted there too, so a late
        // error from the previous file is evaluated after (and can be told apart from) the new one.
        // Only the END_FILE payload is used: mpv log lines (e.g. a retried HLS segment's HTTP
        // error) belong to no specific file and must not contaminate later errors.
        activity.runOnUiThread {
            val handled = activity.handlePlaybackError(errorMessage)
            if (!handled) {
                activity.toast(errorMessage, Toast.LENGTH_LONG)
            }
        }
    }

    override fun logMessage(prefix: String, level: Int, text: String) {
        val logPriority = when (level) {
            MPVLib.mpvLogLevel.MPV_LOG_LEVEL_FATAL, MPVLib.mpvLogLevel.MPV_LOG_LEVEL_ERROR -> LogPriority.ERROR
            MPVLib.mpvLogLevel.MPV_LOG_LEVEL_WARN -> LogPriority.WARN
            MPVLib.mpvLogLevel.MPV_LOG_LEVEL_INFO -> LogPriority.INFO
            else -> LogPriority.VERBOSE
        }
        logcat.logcat("mpv/$prefix", logPriority) { text }
    }
}
