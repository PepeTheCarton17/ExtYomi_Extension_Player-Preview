package mihon.domain.extensionrepo.service

import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.parseAs
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import logcat.LogPriority
import mihon.domain.extensionrepo.model.ExtensionRepo
import mihon.domain.extensionrepo.model.ExtensionRepoUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import java.util.zip.GZIPInputStream

class ExtensionRepoService(
    networkHelper: NetworkHelper,
    private val json: Json,
) {
    val client = networkHelper.client
    private val protoBuf = ProtoBuf {}

    suspend fun fetchRepoDetails(
        repo: String,
    ): ExtensionRepo? {
        val baseUrl = ExtensionRepoUrl.normalize(repo)
        if (baseUrl.isBlank()) return null
        return withIOContext {
            val failures = mutableListOf<Pair<String, Exception>>()

            suspend fun attempt(name: String, block: suspend () -> ExtensionRepo?): ExtensionRepo? {
                return try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failures += name to e
                    null
                }
            }

            // Legacy Mihon/Tachiyomi repositories publish metadata in repo.json. Newer stores
            // (Keiyoushi and friends) only publish a store index as index.pb or index.json, while
            // migrated legacy repos point to their v2 index from repo.json through index_v2.
            val legacy = try {
                fetchLegacyRepoMeta(baseUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures += "repo.json" to e
                null
            }
            if (legacy != null) {
                val indexV2 = legacy.indexV2?.takeIf { it.isNotBlank() }
                if (indexV2 != null) {
                    val store = attempt("index_v2") { fetchStoreDetails(resolveIndexUrl(baseUrl, indexV2), baseUrl) }
                    if (store != null) return@withIOContext store
                }
                return@withIOContext legacy.toExtensionRepo(baseUrl)
            }
            val protobuf = attempt("index.pb") { fetchStoreDetails("$baseUrl/index.pb", baseUrl) }
            if (protobuf != null) return@withIOContext protobuf
            val json = attempt("index.json") { fetchStoreDetails("$baseUrl/index.json", baseUrl) }
            if (json != null) return@withIOContext json

            val lastFailure = failures.lastOrNull()
            logcat(LogPriority.ERROR, lastFailure?.second) {
                val tried = lastFailure?.first?.let { " (last tried $it)" }.orEmpty()
                "Failed to fetch repo details for $baseUrl$tried"
            }
            null
        }
    }

    private suspend fun fetchLegacyRepoMeta(baseUrl: String): ExtensionRepoMetaDto {
        return with(json) {
            client.newCall(GET("$baseUrl/repo.json"))
                .awaitSuccess()
                .parseAs<ExtensionRepoMetaDto>(json)
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun fetchStoreDetails(indexUrl: String, baseUrl: String): ExtensionRepo? {
        val raw = client.newCall(GET(indexUrl))
            .awaitSuccess()
            .use { response -> response.body.source().use { it.readByteArray() } }
        val bytes = if (raw.size >= 2 && raw[0] == 0x1F.toByte() && raw[1] == 0x8B.toByte()) {
            GZIPInputStream(raw.inputStream()).use { it.readBytes() }
        } else {
            raw
        }
        val first = bytes.firstOrNull { !it.toInt().toChar().isWhitespace() }
        return if (first == '{'.code.toByte()) {
            json.decodeFromString(ExtensionStoreMetaDto.serializer(), bytes.decodeToString())
                .toExtensionRepo(baseUrl)
        } else {
            protoBuf.decodeFromByteArray(ExtensionStoreMetaProtoDto.serializer(), bytes)
                .toExtensionRepo(baseUrl)
        }
    }

    private fun resolveIndexUrl(baseUrl: String, indexUrl: String): String {
        val trimmed = indexUrl.trim()
        return baseUrl.toHttpUrlOrNull()?.resolve(trimmed)?.toString() ?: trimmed
    }
}
