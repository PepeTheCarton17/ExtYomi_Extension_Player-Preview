package eu.kanade.tachiyomi.novelplugin

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Mangayomi publishes JavaScript extensions in `novel_index.json` / `index.json` arrays:
 *
 * ```json
 * {"name":"Wordrain69","id":422341482,"baseUrl":"https://…","lang":"en",
 *  "sourceCodeUrl":"https://…/wordrain69.js","version":"0.0.4","itemType":2}
 * ```
 *
 * Unlike LNReader, the descriptor carries a numeric id and the runtime is [MProvider] with
 * `Client`/`Document` helpers. Only novel entries (`itemType = 2` or `isManga = false`) are kept;
 * manga/anime entries from a combined `index.json` are ignored.
 */
internal object MangayomiRepositoryDocument {

    private const val MAX_NAME_CHARS = 256
    private const val MAX_URL_CHARS = 2048
    private const val MAX_ENTRIES = 5_000

    fun decode(
        json: Json,
        text: String,
        repositoryUrl: String,
    ): List<NovelPluginDescriptor> {
        val root = json.parseToJsonElement(text)
        val entries = when (root) {
            is JsonArray -> root
            is JsonObject -> {
                (root["novels"] as? JsonArray)
                    ?: (root["sources"] as? JsonArray)
                    ?: (root["plugins"] as? JsonArray)
                    ?: return emptyList()
            }
            else -> return emptyList()
        }
        pluginRequire(entries.size <= MAX_ENTRIES) {
            "Mangayomi repository publishes too many entries"
        }
        return entries.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            runCatching { parseEntry(obj, repositoryUrl) }.getOrNull()
        }
    }

    private fun parseEntry(
        obj: JsonObject,
        repositoryUrl: String,
    ): NovelPluginDescriptor {
        val itemType = obj["itemType"]?.jsonPrimitive?.intOrNull
        val isManga = obj["isManga"]?.jsonPrimitive?.booleanOrNull
        if (itemType != null && itemType != 2) return rejected("not a novel entry")
        if (isManga == true) return rejected("manga entry")

        val name = obj.string("name")?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_NAME_CHARS }
            ?: return rejected("missing name")
        val baseUrl = obj.string("baseUrl")?.trim()?.takeIf { it.length in 1..MAX_URL_CHARS }
            ?: return rejected("missing baseUrl")
        val codeUrl = obj.string("sourceCodeUrl")?.trim()?.takeIf { it.length in 1..MAX_URL_CHARS }
            ?: return rejected("missing sourceCodeUrl")
        val numericId = obj["id"]?.jsonPrimitive?.longOrNull
        val id = if (numericId != null) {
            "mangayomi-$numericId"
        } else {
            "mangayomi-" + name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
        }
        requireValidPluginId(id)
        val lang = obj.string("lang")?.trim()?.takeIf { it.isNotEmpty() } ?: "all"
        val version = obj.string("version")?.trim()?.takeIf { it.isNotEmpty() } ?: "1"
        val iconUrl = obj.string("iconUrl")?.trim().orEmpty()

        val metadata = buildMap {
            obj.string("apiUrl")?.let { put("apiUrl", it) }
            obj.string("dateFormat")?.let { put("dateFormat", it) }
            obj.string("dateFormatLocale")?.let { put("dateFormatLocale", it) }
            obj.string("typeSource")?.let { put("typeSource", it) }
            obj.string("pkgPath")?.let { put("pkgPath", it) }
            obj.string("notes")?.let { put("notes", it) }
            obj.string("additionalParams")?.let { put("additionalParams", it) }
            obj["hasCloudflare"]?.jsonPrimitive?.booleanOrNull?.let { put("hasCloudflare", it.toString()) }
            obj["isNsfw"]?.jsonPrimitive?.booleanOrNull?.let { put("isNsfw", it.toString()) }
            itemType?.let { put("itemType", it.toString()) }
            numericId?.let { put("numericId", it.toString()) }
        }

        return NovelPluginDescriptor(
            id = id,
            name = name,
            site = baseUrl,
            lang = lang,
            version = version,
            url = codeUrl,
            iconUrl = iconUrl,
            runtime = NovelPluginRuntimeKind.MANGAYOMI,
            metadata = metadata,
        ).validate(repositoryUrl)
    }

    private fun JsonObject.string(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)

    private fun rejected(reason: String): Nothing =
        throw NovelPluginException("Invalid Mangayomi entry: $reason")
}
