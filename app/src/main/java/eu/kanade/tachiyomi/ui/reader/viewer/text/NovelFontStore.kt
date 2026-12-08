package eu.kanade.tachiyomi.ui.reader.viewer.text

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import uy.kohesive.injekt.injectLazy
import java.io.File

/**
 * A font the novel viewer can render with.
 *
 * [id] is the value stored in `ReaderPreferences.novelFontId`; [cssFamily] is what goes into the
 * `font-family` CSS rule (a system family for the built-ins, the id itself for stored fonts).
 */
data class NovelFont(
    val id: String,
    val name: String,
    val cssFamily: String,
    val isBuiltIn: Boolean = false,
)

/** A family listed in the Google Fonts directory, with the URL of its regular .ttf. */
data class GoogleFont(
    val family: String,
    val ttfUrl: String,
)

/**
 * Owns the fonts the novel reader can use: the three built-ins, fonts imported from a file the user
 * picked and Google Fonts downloaded on demand.
 *
 * Stored fonts live in `filesDir/novel-fonts` as `<id>.<ext>` and their display names are kept in a
 * small `index.json` next to them (they can't be recovered from the file reliably). The WebView can't
 * reach `file://` URLs, so [fontFaceRule] embeds the font bytes as a base64 `@font-face` rule.
 */
class NovelFontStore(private val context: Context) {

    private val network: NetworkHelper by injectLazy()

    private var googleFontsCache: List<GoogleFont>? = null

    private val typefaceCache = HashMap<String, Typeface>()

    private val directory: File
        get() = File(context.filesDir, FONT_DIRECTORY).apply { mkdirs() }

    private val indexFile: File
        get() = File(directory, INDEX_FILE)

    /** The built-in families. They map to system fonts and need no `@font-face` rule. */
    fun builtInFonts(): List<NovelFont> = BUILT_IN_FONTS

    /** Fonts the user imported or downloaded, sorted by display name. */
    fun installedFonts(): List<NovelFont> {
        val names = readIndex()
        return listFontFiles()
            .map { file ->
                val id = file.nameWithoutExtension
                NovelFont(
                    id = id,
                    name = names[file.name].orEmpty().ifBlank { id },
                    cssFamily = id,
                )
            }
            .sortedBy { it.name.lowercase() }
    }

    /** Every font the reader can resolve, built-ins first. */
    fun allFonts(): List<NovelFont> = builtInFonts() + installedFonts()

    /** Looks [id] up among the built-ins and the installed fonts; null when it no longer exists. */
    fun resolve(id: String): NovelFont? = allFonts().firstOrNull { it.id == id }

    /**
     * The `@font-face` rule that makes [font] available to the WebView, or an empty string for the
     * built-ins. Reading and encoding the file is cached per path + modification time.
     */
    fun fontFaceRule(font: NovelFont): String {
        if (font.isBuiltIn) return ""
        val file = fileFor(font.id) ?: return ""
        val encoded = FontBase64Cache.read(file) ?: return ""
        val isOpenType = file.extension.equals("otf", ignoreCase = true)
        val mime = if (isOpenType) "font/otf" else "font/ttf"
        val format = if (isOpenType) "opentype" else "truetype"
        return "@font-face{font-family:'${font.cssFamily}';" +
            "src:url(data:$mime;base64,$encoded) format('$format');" +
            "font-weight:normal;font-style:normal;}"
    }

    /** The platform typeface of a stored font, used to preview its name in the picker. */
    @Synchronized
    fun typeface(font: NovelFont): Typeface? {
        if (font.isBuiltIn) return null
        val file = fileFor(font.id) ?: return null
        typefaceCache[file.absolutePath]?.let { return it }
        val typeface = runCatching { Typeface.createFromFile(file) }.getOrNull() ?: return null
        typefaceCache[file.absolutePath] = typeface
        return typeface
    }

    /** Copies the font the user picked with SAF into the store. Returns null when it isn't a font. */
    suspend fun importFromUri(uri: Uri): NovelFont? = withContext(Dispatchers.IO) {
        runCatching {
            val sourceName = displayName(uri).orEmpty().ifBlank { DEFAULT_FILE_NAME }
            val extension = extensionOf(uri, sourceName)
            val id = uniqueId(slug(sourceName.substringBeforeLast('.')))
            val file = File(directory, "$id.$extension")
            context.contentResolver.openInputStream(uri)?.use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            } ?: return@runCatching null
            if (file.length() == 0L) {
                file.delete()
                return@runCatching null
            }
            val name = sourceName.substringBeforeLast('.').ifBlank { id }
            writeIndex(readIndex() + (file.name to name))
            NovelFont(id = id, name = name, cssFamily = id)
        }.getOrNull()
    }

    /** Deletes a stored font. Built-ins can't be deleted and return false. */
    fun delete(font: NovelFont): Boolean {
        if (font.isBuiltIn) return false
        val file = fileFor(font.id) ?: return false
        val deleted = file.delete()
        if (deleted) {
            writeIndex(readIndex() - file.name)
            // Drop the cached bytes and typeface, or a large font stays in memory until process end.
            FontBase64Cache.invalidate(file)
            typefaceCache.remove(file.absolutePath)
        }
        return deleted
    }

    /**
     * The Google Fonts families. The directory is a 1 MB XML file, so it is fetched once per store
     * instance and then kept in memory.
     */
    suspend fun googleFonts(refresh: Boolean = false): List<GoogleFont> {
        if (!refresh) googleFontsCache?.let { return it }
        val fonts = withContext(Dispatchers.IO) { fetchGoogleFonts() }
        if (fonts.isNotEmpty()) googleFontsCache = fonts
        return fonts
    }

    /** Downloads [font]'s regular .ttf and makes it available as an installed font. */
    suspend fun downloadGoogleFont(font: GoogleFont): NovelFont? = withContext(Dispatchers.IO) {
        // Only the Google Fonts CDN may be contacted, even if a tampered directory points elsewhere.
        if (!font.ttfUrl.startsWith(ALLOWED_FONT_HOST)) return@withContext null
        runCatching {
            val request = Request.Builder().url(font.ttfUrl).build()
            val bytes = network.client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                response.body.readBytesCapped(MAX_FONT_BYTES) ?: return@runCatching null
            }
            if (!bytes.looksLikeFont()) return@runCatching null

            // Keep the id stable so a second download of the same family updates the stored one
            // instead of leaving the reader pointing at a stale file.
            val id = slug(font.family)
            val replaced = listFontFiles().filter { it.nameWithoutExtension == id }
            replaced.forEach { it.delete() }
            val file = File(directory, "$id.${extensionOfUrl(font.ttfUrl)}")
            file.writeBytes(bytes)
            writeIndex(
                readIndex().minus(replaced.map { it.name }.toSet()) + (file.name to font.family),
            )
            NovelFont(id = id, name = font.family, cssFamily = id)
        }.getOrNull()
    }

    private fun listFontFiles(): List<File> = directory.listFiles()
        .orEmpty()
        .filter { it.isFile && it.extension.lowercase() in FONT_EXTENSIONS }

    private fun fileFor(id: String): File? = listFontFiles().firstOrNull { it.nameWithoutExtension == id }

    private fun fetchGoogleFonts(): List<GoogleFont> = runCatching {
        val request = Request.Builder().url(GOOGLE_FONTS_DIRECTORY).build()
        network.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@runCatching emptyList()
            parseGoogleFonts(response.body.string())
        }
    }.getOrDefault(emptyList())

    private fun parseGoogleFonts(xml: String): List<GoogleFont> {
        if (xml.isBlank()) return emptyList()
        return Jsoup.parse(xml, "", Parser.xmlParser())
            .select("family")
            .mapNotNull { family ->
                val name = family.attr("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val variants = family.select("font")
                val regular = variants.firstOrNull { it.attr("weight") == "400" && it.attr("italic") == "0.0" }
                    ?: variants.firstOrNull()
                    ?: return@mapNotNull null
                val url = regular.attr("url").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val normalized = when {
                    url.startsWith("//") -> "https:$url"
                    url.startsWith("https://") -> url
                    else -> return@mapNotNull null
                }
                // Never follow the directory to a third-party host.
                if (!normalized.startsWith(ALLOWED_FONT_HOST)) return@mapNotNull null
                GoogleFont(family = name, ttfUrl = normalized)
            }
            .distinctBy { it.family.lowercase() }
            .sortedBy { it.family.lowercase() }
    }

    /** Reads at most [max] bytes, so a huge or lying response cannot exhaust memory. */
    private fun okhttp3.ResponseBody.readBytesCapped(max: Long): ByteArray? {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        byteStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                if (output.size() > max) return null
            }
        }
        return output.toByteArray()
    }

    /** TrueType (`0x00010000`), OpenType (`OTTO`) and collections (`ttcf`) all start like this. */
    private fun ByteArray.looksLikeFont(): Boolean {
        if (size < 4) return false
        val tag = ((this[0].toInt() and 0xFF) shl 24) or
            ((this[1].toInt() and 0xFF) shl 16) or
            ((this[2].toInt() and 0xFF) shl 8) or
            (this[3].toInt() and 0xFF)
        return tag == 0x00010000 || tag == 0x4F54544F || tag == 0x74746366
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver
            .query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull()

    private fun extensionOf(uri: Uri, sourceName: String): String {
        val fromName = sourceName.substringAfterLast('.', "").lowercase()
        if (fromName in FONT_EXTENSIONS) return fromName
        val mimeType = runCatching { context.contentResolver.getType(uri) }.getOrNull().orEmpty()
        return when {
            "otf" in mimeType -> "otf"
            "ttc" in mimeType -> "ttc"
            else -> "ttf"
        }
    }

    private fun extensionOfUrl(url: String): String {
        val extension = url.substringAfterLast('.', "").substringBefore('?').lowercase()
        return if (extension in FONT_EXTENSIONS) extension else "ttf"
    }

    private fun uniqueId(base: String): String {
        var candidate = base
        var suffix = 2
        while (fileFor(candidate) != null) {
            candidate = "$base-$suffix"
            suffix++
        }
        return candidate
    }

    private fun readIndex(): Map<String, String> = runCatching {
        val file = indexFile
        if (!file.exists()) return@runCatching emptyMap()
        val json = JSONObject(file.readText())
        json.keys().asSequence().associateWith { json.optString(it) }
    }.getOrDefault(emptyMap())

    private fun writeIndex(names: Map<String, String>) {
        runCatching {
            val json = JSONObject()
            names.forEach { (key, value) -> json.put(key, value) }
            indexFile.writeText(json.toString())
        }
    }

    /** Base64 of a stored font, cached per file and invalidated when the bytes change. */
    private object FontBase64Cache {
        private val entries = HashMap<String, Pair<String, String>>()

        @Synchronized
        fun read(file: File): String? {
            val signature = "${file.lastModified()}:${file.length()}"
            entries[file.absolutePath]?.let { (cachedSignature, encoded) ->
                if (cachedSignature == signature) return encoded
            }
            return runCatching {
                val encoded = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
                entries[file.absolutePath] = signature to encoded
                encoded
            }.getOrNull()
        }

        @Synchronized
        fun invalidate(file: File) {
            entries.remove(file.absolutePath)
        }
    }

    companion object {
        val SERIF = NovelFont(id = "serif", name = "Serif", cssFamily = "serif", isBuiltIn = true)
        val SANS = NovelFont(id = "sans", name = "Sans serif", cssFamily = "sans-serif", isBuiltIn = true)
        val MONO = NovelFont(id = "mono", name = "Monospace", cssFamily = "monospace", isBuiltIn = true)

        private val BUILT_IN_FONTS = listOf(SERIF, SANS, MONO)

        private const val FONT_DIRECTORY = "novel-fonts"
        private const val INDEX_FILE = "index.json"
        private const val DEFAULT_FILE_NAME = "font.ttf"
        private const val ALLOWED_FONT_HOST = "https://fonts.gstatic.com/"
        private const val MAX_FONT_BYTES = 8L * 1024 * 1024
        private const val GOOGLE_FONTS_DIRECTORY = "https://fonts.gstatic.com/s/a/directory.xml"
        private val FONT_EXTENSIONS = setOf("ttf", "otf", "ttc")

        /**
         * Filesystem-safe id derived from a font or family name. Stored ids are prefixed so they can
         * never collide with the built-in ids or with CSS generic families like `serif`.
         */
        private fun slug(value: String): String = "u-" + value
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .ifBlank { "font" }
    }
}
