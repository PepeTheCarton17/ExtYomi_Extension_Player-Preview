package eu.kanade.tachiyomi.novelplugin

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * Version-tolerant view of an LNReader repository document.
 *
 * LNReader publishes the descriptor list as the root array. Older/third-party repositories use
 * a `plugins` or `sources` envelope. Entries are decoded one by one so a single broken descriptor
 * cannot hide every other plugin in the repository.
 */
internal data class NovelPluginRepositoryDocument(
    val plugins: List<NovelPluginDescriptor>,
    val invalidEntries: Int = 0,
) {
    companion object {
        fun decode(json: Json, value: String): NovelPluginRepositoryDocument {
            val root = try {
                json.parseToJsonElement(value)
            } catch (error: Exception) {
                throw NovelPluginException("Repository document is not valid JSON", error)
            }
            val entries = when (root) {
                is JsonArray -> root
                is JsonObject -> root["plugins"] as? JsonArray
                    ?: root["sources"] as? JsonArray
                    ?: pluginFailure("Repository document has no plugin array")
                else -> pluginFailure("Repository document is not a JSON array or object")
            }
            var invalid = 0
            val plugins = entries.mapNotNull { element ->
                val decoded = runCatching {
                    json.decodeFromJsonElement<NovelPluginDescriptor>(element)
                }.getOrNull()
                if (decoded == null) {
                    invalid++
                    null
                } else {
                    decoded.withCompatibleOptionalSite()
                }
            }
            return NovelPluginRepositoryDocument(plugins, invalid)
        }
    }
}

/** Optional catalogue metadata must not make an otherwise valid plugin unavailable. */
private fun NovelPluginDescriptor.withCompatibleOptionalSite(): NovelPluginDescriptor {
    if (site.isBlank()) return this
    return if (runCatching { requirePublicHttpUrl(site, "site") }.isSuccess) {
        this
    } else {
        copy(site = "")
    }
}
