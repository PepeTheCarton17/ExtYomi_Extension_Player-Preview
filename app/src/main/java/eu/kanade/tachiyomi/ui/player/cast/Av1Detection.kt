package eu.kanade.tachiyomi.ui.player.cast

import okhttp3.HttpUrl

/**
 * Recognizes AV1 video in HLS streams. Most cast devices can't decode it: they accept the video,
 * fail on its first frames and drop it.
 */
object Av1Detection {

    private val CODECS = Regex("""CODECS="([^"]*)"""")
    private val MAP_URI = Regex("""#EXT-X-MAP:.*URI="([^"]+)"""")
    private val STREAM_INF = Regex("""#EXT-X-STREAM-INF:([^\r\n]*)""")
    private val BANDWIDTH = Regex("""(?:^|[:,])BANDWIDTH=(\d+)""")
    private val AV1_SAMPLE_ENTRY = "av01".toByteArray(Charsets.US_ASCII)
    private val ISO_BMFF_BOX_TYPES = setOf("ftyp", "styp", "moov", "moof", "sidx")

    /** Whether a master playlist declares AV1 for every variant it lists codecs for. */
    fun declaredInPlaylist(playlist: String): Boolean {
        val codecs = CODECS.findAll(playlist).map { it.groupValues[1] }.toList()
        return codecs.isNotEmpty() && codecs.all { list -> list.split(',').any { it.trim().startsWith("av01") } }
    }

    /**
     * Whether the variant with the highest BANDWIDTH in a master playlist declares AV1. The player
     * opens that variant, so a lower quality being AV1 doesn't mean the played one is.
     */
    fun highestVariantDeclaresAv1(playlist: String): Boolean {
        val variants = STREAM_INF.findAll(playlist).mapNotNull { match ->
            val attributes = match.groupValues[1]
            val bandwidth = BANDWIDTH.find(attributes)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val codecs = CODECS.find(attributes)?.groupValues?.get(1)
                ?.split(',')
                ?.map { it.trim() }
                .orEmpty()
            bandwidth to codecs
        }.toList()
        val highest = variants.maxByOrNull { it.first } ?: return false
        return highest.second.any { it.startsWith("av01") }
    }

    /** Whether [bytes] start with an ISO BMFF box commonly found at the start of MP4/fMP4 media. */
    fun isIsoBmffStart(bytes: ByteArray): Boolean {
        if (bytes.size < 8) return false
        return String(bytes, 4, 4, Charsets.US_ASCII) in ISO_BMFF_BOX_TYPES
    }

    /** The fMP4 initialization segment of a media playlist, which names its codecs. */
    fun initSegmentUrl(playlist: String, baseUrl: HttpUrl): HttpUrl? =
        MAP_URI.find(playlist)?.groupValues?.get(1)?.let(baseUrl::resolve)

    /** Whether an fMP4 initialization segment holds an AV1 sample entry. */
    fun isAv1InitSegment(bytes: ByteArray): Boolean {
        val last = bytes.size - AV1_SAMPLE_ENTRY.size
        return (0..last).any { start -> AV1_SAMPLE_ENTRY.indices.all { bytes[start + it] == AV1_SAMPLE_ENTRY[it] } }
    }
}
