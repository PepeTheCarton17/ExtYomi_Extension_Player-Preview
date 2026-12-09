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

class AniSkipApi {
    private val client = OkHttpClient.Builder()
        .callTimeout(12, TimeUnit.SECONDS)
        .build()
    private val json: Json by injectLazy()

    // credits: https://github.com/saikou-app/saikou/blob/main/app/src/main/java/ani/saikou/others/AniSkip.kt
    fun getResult(malId: Int, episodeNumber: Int, episodeLength: Long): List<TimeStamp>? {
        val length = episodeLength.takeIf { it > 0 }
            ?: return fetchSkipTimes(malId, episodeNumber, null)?.takeIf { it.isNotEmpty() }
        val withLength = fetchSkipTimes(malId, episodeNumber, length)?.takeIf { it.isNotEmpty() }
        if (withLength != null) return withLength
        // Different qualities report a slightly different duration; AniSkip can answer with
        // found=true plus an empty list, which used to hide the button only in some qualities.
        return fetchSkipTimes(malId, episodeNumber, null)?.takeIf { it.isNotEmpty() }
    }

    private fun fetchSkipTimes(
        malId: Int,
        episodeNumber: Int,
        episodeLength: Long?,
    ): List<TimeStamp>? {
        val base =
            "https://api.aniskip.com/v2/skip-times/$malId/$episodeNumber?types[]=ed" +
                "&types[]=mixed-ed&types[]=mixed-op&types[]=op&types[]=recap"
        val url = episodeLength?.let { "$base&episodeLength=$it" } ?: base
        return try {
            client.newCall(GET(url)).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body.string()
                val res = json.decodeFromString<AniSkipResponse>(body)
                if (res.found) {
                    res.results?.map {
                        TimeStamp(
                            start = it.interval.startTime,
                            end = it.interval.endTime,
                            name = it.skipType.getString(),
                            type = it.skipType.toChapterType(),
                        )
                    }?.takeIf { it.isNotEmpty() }
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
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

@Serializable
data class AniSkipResponse(
    val found: Boolean,
    val results: List<Stamp>?,
)

@Serializable
data class Stamp(
    val interval: AniSkipInterval,
    val skipType: SkipType,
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
