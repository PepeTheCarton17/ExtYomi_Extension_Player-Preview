package eu.kanade.tachiyomi.ui.player.utils

import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.TimeStamp
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.jsonMime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import uy.kohesive.injekt.injectLazy
import java.util.concurrent.TimeUnit

private const val LENGTH_GROUP_TOLERANCE_SECONDS = 2.0
private const val MERGE_GAP_TOLERANCE_SECONDS = 1.0
private const val ENDING_AT_DURATION_TOLERANCE_SECONDS = 1.0
private const val ENDING_EXTENSION_MAX_SECONDS = 30.0

class AniSkipApi {
    private val client = OkHttpClient.Builder()
        .callTimeout(12, TimeUnit.SECONDS)
        .build()
    private val json: Json by injectLazy()

    // credits: https://github.com/saikou-app/saikou/blob/main/app/src/main/java/ani/saikou/others/AniSkip.kt
    fun getResult(malId: Int, episodeNumber: Int, episodeLength: Long): List<TimeStamp>? =
        getResultWithLength(malId, episodeNumber, episodeLength)?.stamps

    /**
     * Same as [getResult], also returning the upload length reported by the selected skip group.
     * Players can use it as the video duration when neither mpv nor the episode provides one.
     */
    fun getResultWithLength(malId: Int, episodeNumber: Int, episodeLength: Long): AniSkipResult? {
        val length = episodeLength.coerceAtLeast(0L)
        val primary = fetchSkipTimes(malId, episodeNumber, length)
        val raw = if (!primary.isNullOrEmpty() || length == 0L) {
            primary
        } else {
            // AniSkip now rejects an omitted episodeLength (HTTP 400). 0 is accepted and returns
            // entries for every uploaded length, so query with 0 and keep the closest group below.
            fetchSkipTimes(malId, episodeNumber, 0L)
        }
        val rawStamps = raw?.takeIf { it.isNotEmpty() } ?: return null
        val selected = pickClosestLengthGroup(rawStamps, length)
        val stamps = normalizeStamps(selected, length).takeIf { it.isNotEmpty() } ?: return null
        return AniSkipResult(stamps = stamps, episodeLengthSeconds = uploadLengthSeconds(selected))
    }

    private fun fetchSkipTimes(
        malId: Int,
        episodeNumber: Int,
        episodeLength: Long,
    ): List<Stamp>? {
        val base =
            "https://api.aniskip.com/v2/skip-times/$malId/$episodeNumber?types[]=ed" +
                "&types[]=mixed-ed&types[]=mixed-op&types[]=op&types[]=recap"
        val url = "$base&episodeLength=$episodeLength"
        return try {
            client.newCall(GET(url)).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body.string()
                val res = json.decodeFromString<AniSkipResponse>(body)
                if (res.found) res.results?.takeIf { it.isNotEmpty() } else null
            }
        } catch (_: Exception) {
            null
        }
    }

    internal fun normalizeStamps(stamps: List<Stamp>, targetLength: Long = 0L): List<TimeStamp> {
        val mapped = stamps.mapNotNull { stamp ->
            val start = stamp.interval.startTime
            val originalEnd = stamp.interval.endTime
            if (originalEnd <= start || start < 0.0) return@mapNotNull null
            val type = stamp.skipType.toChapterType()
            val ownLength = stamp.episodeLength
            val endsAtUploadEnd = type == ChapterType.Ending &&
                ownLength != null &&
                ownLength > 0.0 &&
                originalEnd >= ownLength - ENDING_AT_DURATION_TOLERANCE_SECONDS
            // AniSkip endings usually finish at their own upload's episodeLength. When the actual
            // video is slightly longer (a different cut/extra seconds), keeping the stamp's end
            // would skip only the marked part and leave the closing tail playing as an untyped gap.
            val end = if (endsAtUploadEnd &&
                targetLength > 0L &&
                targetLength.toDouble() > originalEnd &&
                targetLength.toDouble() <= ownLength!! + ENDING_EXTENSION_MAX_SECONDS
            ) {
                targetLength.toDouble()
            } else {
                originalEnd
            }
            TimeStamp(
                start = start,
                end = end,
                name = stamp.skipType.getString(),
                type = type,
            )
        }.sortedWith(compareBy<TimeStamp> { it.start }.thenByDescending { it.end })

        // Merge overlapping segments of the same kind (e.g. "op" 0-90 and "mixed-op" 75-135).
        // Otherwise the synthetic gaps between overlapping intervals used to shadow/hide the
        // typed chapters and break automatic skipping.
        val merged = mutableListOf<TimeStamp>()
        for (stamp in mapped) {
            val last = merged.lastOrNull()
            if (
                last != null &&
                last.type.family() == stamp.type.family() &&
                stamp.start <= last.end + MERGE_GAP_TOLERANCE_SECONDS
            ) {
                val type = if (last.type.family() == ChapterType.Ending) {
                    ChapterType.Ending
                } else {
                    last.type.mergeOpeningFamily(stamp.type)
                }
                merged[merged.lastIndex] = TimeStamp(
                    start = last.start,
                    end = maxOf(last.end, stamp.end),
                    name = type.displayName(),
                    type = type,
                )
            } else {
                merged.add(stamp)
            }
        }
        return merged
    }

    private fun ChapterType.mergeOpeningFamily(other: ChapterType): ChapterType = when {
        this == ChapterType.Opening || other == ChapterType.Opening -> ChapterType.Opening
        this == ChapterType.Recap || other == ChapterType.Recap -> ChapterType.Recap
        else -> ChapterType.MixedOp
    }

    private fun ChapterType.displayName(): String = when (this) {
        ChapterType.Opening -> "Opening"
        ChapterType.Ending -> "Ending"
        ChapterType.Recap -> "Recap"
        ChapterType.MixedOp -> "Mixed-op"
        ChapterType.Other -> ""
    }

    fun getMalIdFromAL(id: Long): Long {
        val query = """
                query{
                Media(id:$id){idMal}
                }
        """.trimMargin()
        return graphqlMalId(query, variables = null)
    }

    /** Finds a MAL id by title when the anime has no MAL/AniList track (AniSkip needs one). */
    fun findMalId(title: String): Long {
        val query = """
            query(${'$'}search: String) {
              Media(search: ${'$'}search, type: ANIME) { idMal }
            }
        """.trimIndent()
        return graphqlMalId(query, variables = mapOf("search" to title))
    }

    private fun graphqlMalId(query: String, variables: Map<String, String>?): Long {
        val payload = kotlinx.serialization.json.buildJsonObject {
            put("query", query)
            if (variables != null) {
                put(
                    "variables",
                    kotlinx.serialization.json.buildJsonObject {
                        variables.forEach { (key, value) -> put(key, value) }
                    },
                )
            }
        }.toString()
        val response = try {
            client.newCall(
                POST(
                    "https://graphql.anilist.co",
                    body = payload.toRequestBody(jsonMime),
                ),
            ).execute()
        } catch (_: Exception) {
            return 0
        }
        response.use {
            if (!it.isSuccessful) return 0
            val body = it.body.string()
            return runCatching {
                json.parseToJsonElement(body)
                    .jsonObject["data"]
                    ?.jsonObject
                    ?.get("Media")
                    ?.jsonObject
                    ?.get("idMal")
                    ?.jsonPrimitive
                    ?.longOrNull
            }.getOrNull() ?: 0
        }
    }
}

/**
 * Results may cover several uploads of the episode with different durations and timings.
 * Keep the cluster of entries whose episode length is closest to the actual video length,
 * separately for openings and endings: API results can list an opening from one upload and
 * an ending from another, and choosing a single cluster across both would drop one of them.
 * Entries without a positive episode length are only kept when the family has no lengths at all;
 * otherwise they cannot be assigned to the selected upload and would mix timings.
 */
internal fun pickClosestLengthGroup(stamps: List<Stamp>, targetLength: Long): List<Stamp> {
    return stamps.groupBy { it.skipType.toChapterType().family() }.values.flatMap { familyStamps ->
        pickClosestLengthGroupForFamily(familyStamps, targetLength)
    }
}

private fun pickClosestLengthGroupForFamily(stamps: List<Stamp>, targetLength: Long): List<Stamp> {
    val lengths = stamps.mapNotNull { it.episodeLength }.filter { it > 0.0 }.sorted()
    if (lengths.isEmpty()) return stamps

    val clusters = mutableListOf<MutableList<Double>>()
    for (length in lengths) {
        val last = clusters.lastOrNull()
        if (last != null && length - last.last() <= LENGTH_GROUP_TOLERANCE_SECONDS) {
            last.add(length)
        } else {
            clusters.add(mutableListOf(length))
        }
    }
    val bestCluster = if (targetLength > 0) {
        clusters.minWithOrNull(
            compareBy<MutableList<Double>> { cluster ->
                kotlin.math.abs(cluster.average() - targetLength.toDouble())
            }.thenByDescending { cluster -> cluster.last() },
        )
    } else {
        // Unknown length: prefer the largest upload group, breaking ties toward the longer cut
        // instead of the first (shortest) cluster.
        clusters.maxWithOrNull(
            compareBy<MutableList<Double>> { cluster -> cluster.size }
                .thenBy { cluster -> cluster.last() },
        )
    } ?: return stamps
    val minLength = bestCluster.first() - 1.0
    val maxLength = bestCluster.last() + 1.0
    return stamps.filter { stamp ->
        val len = stamp.episodeLength
        len != null && len > 0.0 && len >= minLength && len <= maxLength
    }
}

private fun ChapterType.family(): ChapterType =
    if (this == ChapterType.Ending) ChapterType.Ending else ChapterType.Opening

/** Normalized AniSkip timestamps plus the upload length of the selected group, if reported. */
data class AniSkipResult(
    val stamps: List<TimeStamp>,
    val episodeLengthSeconds: Int?,
)

internal fun uploadLengthSeconds(stamps: List<Stamp>): Int? {
    fun positiveLengths(list: List<Stamp>): List<Double> =
        list.mapNotNull { it.episodeLength }.filter { it > 0.0 }

    // Opening and ending families can come from different uploads; the ending marks where the
    // episode itself finishes, so prefer its upload length when one was selected.
    val endingStamps = stamps.filter { it.skipType.toChapterType() == ChapterType.Ending }
    val longest = positiveLengths(endingStamps).maxOrNull()
        ?: positiveLengths(stamps).maxOrNull()
        ?: return null
    return kotlin.math.ceil(longest).toInt().takeIf { it > 0 }
}

@Serializable
data class AniSkipResponse(
    val found: Boolean,
    val results: List<Stamp>?,
)

@Serializable
data class Stamp(
    val interval: AniSkipInterval,
    val skipType: SkipType,
    val episodeLength: Double? = null,
)

@Serializable
enum class SkipType {
    @SerialName("op")
    OP,

    @SerialName("ed")
    ED,

    @SerialName("recap")
    RECAP,

    @SerialName("mixed-op")
    MIXED_OP,

    @SerialName("mixed-ed")
    MIXED_ED, ;

    fun getString(): String {
        return when (this) {
            OP -> "Opening"
            ED -> "Ending"
            RECAP -> "Recap"
            MIXED_OP -> "Mixed-op"
            MIXED_ED -> "Mixed ending"
        }
    }

    fun toChapterType(): ChapterType {
        return when (this) {
            OP -> ChapterType.Opening
            ED -> ChapterType.Ending
            RECAP -> ChapterType.Recap
            MIXED_OP -> ChapterType.MixedOp
            MIXED_ED -> ChapterType.Ending
        }
    }
}

@Serializable
data class AniSkipInterval(
    val startTime: Double,
    val endTime: Double,
)
