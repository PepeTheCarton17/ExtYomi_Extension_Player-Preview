package eu.kanade.presentation.more.settings.screen.debug

import eu.kanade.tachiyomi.util.system.AppLogEntry

enum class LogViewerFilter {
    ALL,
    ERRORS,
    DOWNLOADS,
    CAST,
    PLAYER,
    NETWORK,
}

/** Whether [entry] passes [filter] and contains [query] (case-insensitive, empty = no search). */
fun matchesLogFilter(entry: AppLogEntry, filter: LogViewerFilter, query: String): Boolean {
    if (query.isNotBlank() && !entry.text.contains(query, ignoreCase = true)) return false
    return when (filter) {
        LogViewerFilter.ALL -> true
        LogViewerFilter.ERRORS -> entry.priority == 'W' || entry.priority == 'E' || entry.priority == 'A'
        LogViewerFilter.DOWNLOADS -> entry.tag?.contains("Download", ignoreCase = true) == true
        LogViewerFilter.CAST ->
            entry.tag == "Cast" ||
                entry.tag?.startsWith("tachiyomi.ui.player.cast.") == true ||
                entry.tag == "CastManager"
        LogViewerFilter.PLAYER -> entry.tag?.let { tag ->
            tag.startsWith("Player") ||
                tag.startsWith("mpv/") ||
                tag == "AniyomiMPVView" ||
                tag == "EpisodeLoader" ||
                tag == "ExternalIntents"
        } == true
        LogViewerFilter.NETWORK -> entry.tag?.let { tag ->
            tag == "NetworkHelper" ||
                tag.endsWith("Interceptor") ||
                tag == "OkHttp"
        } == true ||
            entry.text.contains("[FlareSolverr]", ignoreCase = true) ||
            entry.text.contains("java.net.", ignoreCase = true) ||
            entry.text.contains("okhttp3.", ignoreCase = true)
    }
}
