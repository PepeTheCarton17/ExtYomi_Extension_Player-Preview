package eu.kanade.tachiyomi.ui.player.utils.subtitle

/**
 * A single subtitle result returned by a [SubtitleProvider].
 */
data class RemoteSubtitle(
    val fileName: String,
    /** Human readable language name, e.g. "Spanish". */
    val language: String,
    /** ISO code of the language, kept for mpv's `sub-add`. */
    val languageCode: String,
    val downloads: Int,
    /** Release/group name, useful to match the video. */
    val release: String,
    /** Subtitle format, e.g. "srt" or "ass". */
    val format: String,
    /** Provider-internal handle used by [SubtitleProvider.download] (OpenSubtitles REST file id). */
    val fileId: Int,
    /** Season parsed from the release name or provider metadata, when available. */
    val season: Int? = null,
    /** Episode parsed from the release name or provider metadata, when available. */
    val episode: Int? = null,
)

/**
 * Abstraction over a web subtitle service so the concrete backend (currently the
 * OpenSubtitles.com REST API) can be swapped without touching the player/UI.
 */
interface SubtitleProvider {

    /**
     * Searches subtitles matching the given [query] in the requested [languages]
     * (ISO 639-1 codes, e.g. "es", "en"). [season] and [episode] narrow the search
     * for TV content and may be null for movies/unknown.
     */
    suspend fun search(
        query: String,
        languages: List<String>,
        season: Int?,
        episode: Int?,
    ): List<RemoteSubtitle>

    /**
     * Legacy ranking used by automatic subtitles: raw provider results ordered only by download
     * count. The manual search dialog keeps using [search] with its title/season relevance.
     */
    suspend fun searchByDownloads(
        query: String,
        languages: List<String>,
        season: Int?,
        episode: Int?,
    ): List<RemoteSubtitle> = search(query, languages, season, episode)

    /**
     * Downloads [subtitle] and returns the decompressed subtitle file bytes, ready to be
     * written to disk and handed to the player.
     */
    suspend fun download(subtitle: RemoteSubtitle): ByteArray
}

/**
 * Picks the file extension from the actual subtitle payload instead of guessing from a release
 * name such as `Movie.2024.1080p.WEB-DL.x264-GROUP` whose last dot is not a subtitle extension.
 * mpv parses by extension first; a wrong one corrupts or hides the track.
 */
internal fun detectSubtitleExtension(bytes: ByteArray): String {
    val text = subtitleSampleText(bytes)
    val trimmed = text.trimStart('\uFEFF', '\u0000', ' ', '\t', '\r', '\n')
    return when {
        trimmed.startsWith("WEBVTT", ignoreCase = true) -> "vtt"
        ASS_HEADER.containsMatchIn(text) -> "ass"
        SRT_TIMECODE.containsMatchIn(text) -> "srt"
        MICRODVD_TIMECODE.containsMatchIn(trimmed) -> "sub"
        else -> "srt"
    }
}

private val ASS_HEADER = Regex("""(?im)^\s*\[(script info|events|v4\+? styles)]""")
private val SRT_TIMECODE = Regex("""\d{1,2}:\d{2}:\d{2}[,.]\d{3}\s*-->\s*\d{1,2}:\d{2}:\d{2}""")
private val MICRODVD_TIMECODE = Regex("""^\s*\{\d+\}\{\d+\}""")
private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

private fun subtitleSampleText(bytes: ByteArray): String {
    val limit = minOf(bytes.size, 4096)
    if (limit <= 0) return ""
    val sample = bytes.copyOfRange(0, limit)
    return runCatching {
        when {
            sample.size >= 2 && sample[0] == 0xFF.toByte() && sample[1] == 0xFE.toByte() ->
                String(sample, 2, sample.size - 2, Charsets.UTF_16LE)
            sample.size >= 2 && sample[0] == 0xFE.toByte() && sample[1] == 0xFF.toByte() ->
                String(sample, 2, sample.size - 2, Charsets.UTF_16BE)
            sample.size >= 3 &&
                sample[0] == UTF8_BOM[0] &&
                sample[1] == UTF8_BOM[1] &&
                sample[2] == UTF8_BOM[2] ->
                String(sample, 3, sample.size - 3, Charsets.UTF_8)
            // UTF-16 without BOM: ASCII characters have a zero high byte in every other cell.
            sample.size >= 4 && sample[1] == 0.toByte() && sample[3] == 0.toByte() ->
                String(sample, Charsets.UTF_16LE)
            sample.size >= 4 && sample[0] == 0.toByte() && sample[2] == 0.toByte() ->
                String(sample, Charsets.UTF_16BE)
            else -> String(sample, Charsets.UTF_8)
        }
    }.getOrDefault("")
}
