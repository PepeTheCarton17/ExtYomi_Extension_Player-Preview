package eu.kanade.tachiyomi.crash

import android.app.Activity

/** Lightweight breadcrumbs included in crash reports to identify where the app was. */
object CrashContext {

    @Volatile
    var currentActivity: String? = null

    @Volatile
    var lastScreen: String? = null

    fun recordActivity(activity: Activity) {
        currentActivity = activity.javaClass.name
    }

    fun recordScreen(screen: Any?) {
        if (screen != null) {
            lastScreen = screen.javaClass.name
        }
    }

    fun describe(): String = buildString {
        appendLine("Current activity: ${currentActivity ?: "unknown"}")
        appendLine("Last screen: ${lastScreen ?: "unknown"}")
    }
}
