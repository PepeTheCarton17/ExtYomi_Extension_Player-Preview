package eu.kanade.tachiyomi.ui.player.transcode

/**
 * Reads the growing HLS playlist FFmpeg writes while converting a stream live. The playlist is an
 * EVENT playlist without `#EXT-X-ENDLIST` while conversion runs, and segments are appended as they
 * finish.
 */
internal object HlsGrowth {

    fun segmentUris(playlist: String): List<String> = playlist.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .toList()

    /** The file name of a segment URI, whether FFmpeg wrote it absolute or relative. */
    fun segmentFileName(uri: String): String = uri.substringAfterLast('/').substringBefore('?')

    /** Whether [playlist] lists at least one finished segment that [exists] confirms. */
    fun isPlayable(playlist: String, exists: (String) -> Boolean): Boolean {
        val header = playlist.lineSequence().firstOrNull()?.trimStart('\uFEFF')?.trim()
        if (header != "#EXTM3U") return false
        return segmentUris(playlist).any { uri ->
            val name = segmentFileName(uri)
            name.isNotEmpty() && name != "." && name != ".." && exists(name)
        }
    }

    /** Sum of the `#EXTINF` durations already listed in [playlist]. */
    fun durationSeconds(playlist: String): Double {
        var total = 0.0
        var pending: Double? = null
        playlist.lineSequence().map { it.trim() }.forEach { line ->
            when {
                line.startsWith("#EXTINF:") ->
                    pending = line.removePrefix("#EXTINF:").substringBefore(',').toDoubleOrNull()

                line.isEmpty() || line.startsWith("#") -> Unit

                else -> {
                    pending?.let { total += it }
                    pending = null
                }
            }
        }
        return total
    }

    fun isEventPlaylist(playlist: String): Boolean =
        playlist.lineSequence().any { it.trim() == "#EXT-X-PLAYLIST-TYPE:EVENT" }

    fun isComplete(playlist: String): Boolean =
        playlist.lineSequence().any { it.trim() == "#EXT-X-ENDLIST" }

    /**
     * Rewrites the segment lines to bare file names so they resolve against the local playlist
     * URL, even when FFmpeg wrote absolute paths into the playlist.
     */
    fun forServing(playlist: String): String = playlist.lineSequence().joinToString("\n") { line ->
        val trimmed = line.trim()
        when {
            trimmed.isEmpty() || trimmed.startsWith("#") -> line
            else -> segmentFileName(trimmed)
        }
    }
}
