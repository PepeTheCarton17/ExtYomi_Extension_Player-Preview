package eu.kanade.tachiyomi.novelplugin

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * IReader publishes a self-contained Kotlin/JS bundle plus `js-index.json` entries:
 *
 * ```json
 * {"pkg":"ireader.freewebnovel.en","name":"FreeWebNovel","id":3970612267773145070,
 *  "lang":"en","code":20,"version":"2.20","file":"sources-bundle.js",
 *  "initFunction":"initFreeWebNovel","iconUrl":"..."}
 * ```
 *
 * The bundle exports `initFunction()` which registers the source in `SourceBridge`.
 */
internal object IReaderRepositoryDocument {

    private const val MAX_ENTRIES = 2_000

    fun decode(
        json: Json,
        text: String,
        repositoryUrl: String,
    ): List<NovelPluginDescriptor> {
        val root = json.parseToJsonElement(text)
        val entries = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["sources"] as? JsonArray) ?: (root["plugins"] as? JsonArray)
            else -> null
        } ?: return emptyList()
        pluginRequire(entries.size <= MAX_ENTRIES) { "IReader repository publishes too many entries" }
        return entries.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            runCatching { parseEntry(obj, repositoryUrl) }.getOrNull()
        }
    }

    private fun parseEntry(obj: JsonObject, repositoryUrl: String): NovelPluginDescriptor {
        val pkg = obj.string("pkg") ?: return rejected("missing pkg")
        val name = obj.string("name") ?: return rejected("missing name")
        val initFunction = obj.string("initFunction") ?: return rejected("missing initFunction")
        val file = obj.string("file") ?: return rejected("missing file")
        requireValidPluginId("ireader-$pkg")
        return NovelPluginDescriptor(
            id = "ireader-$pkg",
            name = name,
            site = obj.string("baseUrl").orEmpty(),
            lang = obj.string("lang") ?: "all",
            version = obj.string("version") ?: "1",
            url = file,
            iconUrl = obj.string("iconUrl").orEmpty(),
            runtime = NovelPluginRuntimeKind.IREADER,
            metadata = buildMap {
                put("pkg", pkg)
                put("bridgeId", bridgeId(initFunction))
                put("initFunction", initFunction)
                obj.string("description")?.let { put("description", it) }
                obj["nsfw"]?.jsonPrimitive?.booleanOrNull?.let { put("nsfw", it.toString()) }
            },
        ).validate(repositoryUrl)
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)

    /** `initFreeWebNovel` registers the source as `freewebnovel` in SourceBridge. */
    private fun bridgeId(initFunction: String): String =
        initFunction.removePrefix("init").lowercase().ifBlank { "source" }

    private fun rejected(reason: String): Nothing =
        throw NovelPluginException("Invalid IReader entry: $reason")
}
