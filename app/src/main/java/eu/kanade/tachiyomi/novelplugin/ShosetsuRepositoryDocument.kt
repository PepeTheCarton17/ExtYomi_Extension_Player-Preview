package eu.kanade.tachiyomi.novelplugin

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Shosetsu repositories publish a root object with `libraries` and `scripts`:
 *
 * ```json
 * {"libraries":[{"name":"Madara","ver":"2.9.2"}],
 *  "scripts":[{"name":"Fans Translations","fileName":"FansTranslations","id":40159,
 *              "lang":"en","ver":"0.1.2","libVer":"1.0.0","imageURL":"..."}]}
 * ```
 *
 * Scripts live at `src/<lang>/<fileName>.lua` and libraries at `lib/<name>.lua`, both relative to
 * the index. Dependencies are declared in the script's first-line metadata comment and resolved by
 * `Require` at runtime.
 */
internal object ShosetsuRepositoryDocument {

    private const val MAX_ENTRIES = 5_000

    fun decode(
        json: Json,
        text: String,
        repositoryUrl: String,
    ): List<NovelPluginDescriptor> {
        val root = json.parseToJsonElement(text) as? JsonObject ?: return emptyList()
        val scripts = root["scripts"] as? JsonArray ?: return emptyList()
        pluginRequire(scripts.size <= MAX_ENTRIES) { "Shosetsu repository publishes too many entries" }
        val repoBase = repositoryBase(repositoryUrl)
        return scripts.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            runCatching { parseEntry(obj, repoBase, repositoryUrl) }.getOrNull()
        }
    }

    private fun parseEntry(
        obj: JsonObject,
        repoBase: String,
        repositoryUrl: String,
    ): NovelPluginDescriptor {
        val id = obj.string("id") ?: return rejected("missing id")
        val name = obj.string("name") ?: return rejected("missing name")
        val fileName = (obj.string("fileName") ?: obj.string("file") ?: return rejected("missing fileName"))
            .removeSuffix(".lua")
        val lang = obj.string("lang") ?: "all"
        pluginRequire(fileName.matches(FILE_NAME)) { "Invalid Shosetsu file name" }
        requireValidPluginId("shosetsu-$id")
        val version = obj.string("ver") ?: obj.string("version") ?: "1"
        return NovelPluginDescriptor(
            id = "shosetsu-$id",
            name = name,
            site = "",
            lang = lang,
            version = version,
            url = "src/$lang/$fileName.lua",
            iconUrl = obj.string("imageURL") ?: obj.string("iconUrl").orEmpty(),
            runtime = NovelPluginRuntimeKind.SHOSETSU,
            metadata = buildMap {
                put("fileName", fileName)
                put("repoBase", repoBase)
                obj.string("libVer")?.let { put("libVer", it) }
                obj.string("author")?.let { put("author", it) }
                obj["nsfw"]?.jsonPrimitive?.booleanOrNull?.let { put("nsfw", it.toString()) }
            },
        ).validate(repositoryUrl)
    }

    private fun repositoryBase(repositoryUrl: String): String {
        val clean = repositoryUrl.substringBefore('?').substringBefore('#')
        return clean.substringBeforeLast('/', clean).trimEnd('/') + "/"
    }

    private fun JsonObject.string(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return primitive.contentOrNull?.takeIf(String::isNotBlank)
    }

    private fun rejected(reason: String): Nothing =
        throw NovelPluginException("Invalid Shosetsu entry: $reason")

    private val FILE_NAME = Regex("[A-Za-z0-9._-]{1,128}")
}
