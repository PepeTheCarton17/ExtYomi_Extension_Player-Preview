package eu.kanade.tachiyomi.novelplugin.source

import android.content.Context
import eu.kanade.tachiyomi.novelplugin.InstalledNovelPlugin
import eu.kanade.tachiyomi.novelplugin.NovelPluginDescriptor
import eu.kanade.tachiyomi.novelplugin.NovelPluginException
import eu.kanade.tachiyomi.novelplugin.NovelRuntimeSource
import eu.kanade.tachiyomi.novelplugin.runtime.MangayomiPluginRuntime
import eu.kanade.tachiyomi.novelplugin.runtime.NovelPluginInstance
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * A [CatalogueSource]/[NovelSource] backed by a Mangayomi JavaScript extension.
 *
 * Mangayomi's contract is method based (`getPopular`, `getDetail`, `getHtmlContent`) instead of
 * LNReader's request/selector modules; [MangayomiPluginRuntime] provides the `MProvider`,
 * `Client` and `Document` shims.
 */
class MangayomiPluginSource(
    context: Context,
    private val installedPlugin: InstalledNovelPlugin,
    private val jsCode: String,
) : NovelRuntimeSource {
    private val plugin: NovelPluginDescriptor = installedPlugin.descriptor
    private val appContext = context.applicationContext
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    override val pluginId: String = plugin.id
    override val codeSha256: String = installedPlugin.codeSha256
    override val id: Long = plugin.sourceId()
    override val name: String = plugin.name
    override val lang: String = plugin.normalizedLanguage()
    override val supportsLatest: Boolean = true
    override val isNovelSource: Boolean = true

    val version: String = plugin.version
    val iconUrl: String = plugin.resolvedIconUrl(installedPlugin.repositoryUrl).orEmpty()
    val siteUrl: String = plugin.site.trim().trimEnd('/')

    override fun toString(): String = "$name (${lang.uppercase()}) (Mangayomi)"

    private val jsExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "MangayomiPlugin-$pluginId").apply { isDaemon = true }
    }
    private val jsDispatcher = jsExecutor.asCoroutineDispatcher()

    private val instanceMutex = Mutex()
    private val executionMutex = Mutex()
    private val instanceLock = Any()
    private val callCounter = AtomicLong()

    @Volatile private var cachedInstance: NovelPluginInstance? = null

    @Volatile private var closed = false

    private val chapterCache = ConcurrentHashMap<String, Pair<Long, List<SChapter>>>()

    private val sourceJson: String by lazy {
        val metadata = plugin.metadata
        buildJsonObject {
            put("name", plugin.name)
            put("lang", plugin.lang)
            put("baseUrl", siteUrl)
            put("apiUrl", metadata["apiUrl"].orEmpty())
            put("id", metadata["numericId"]?.toLongOrNull() ?: 0L)
            put("itemType", metadata["itemType"]?.toIntOrNull() ?: 2)
            put("version", plugin.version)
            put("iconUrl", iconUrl)
            put("pkgPath", metadata["pkgPath"].orEmpty())
            put("typeSource", metadata["typeSource"] ?: "single")
            put("dateFormat", metadata["dateFormat"].orEmpty())
            put("dateFormatLocale", metadata["dateFormatLocale"].orEmpty())
            put("hasCloudflare", metadata["hasCloudflare"]?.toBoolean() ?: false)
            put("isNsfw", metadata["isNsfw"]?.toBoolean() ?: false)
            put("notes", metadata["notes"].orEmpty())
            put("additionalParams", metadata["additionalParams"].orEmpty())
        }.toString()
    }

    override fun isSamePlugin(other: InstalledNovelPlugin): Boolean =
        other.descriptor.id == pluginId && other.codeSha256 == codeSha256

    override suspend fun getPopularManga(page: Int): MangasPage =
        browse { parseMangasPage(executeJson("plugin.getPopular($page)"), page) }

    override suspend fun getLatestUpdates(page: Int): MangasPage =
        browse { parseMangasPage(executeJson("plugin.getLatestUpdates($page)"), page) }

    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage =
        browse {
            val queryLiteral = JsonPrimitive(query).toString()
            parseMangasPage(executeJson("plugin.search($queryLiteral, $page, [])"), page)
        }

    override suspend fun getMangaDetails(manga: SManga): SManga {
        val details = fetchDetails(manga.url)
        chapterCache[manga.url] = System.currentTimeMillis() to parseChapters(details)
        return manga.apply {
            thumbnail_url = details.string("imageUrl")?.let(::resolveUrl) ?: thumbnail_url
            description = details.string("description") ?: description
            genre = details.stringList("genre").joinToString(", ").takeIf(String::isNotBlank) ?: genre
            author = details.stringList("author").joinToString(", ").takeIf(String::isNotBlank) ?: author
            artist = details.stringList("artist").joinToString(", ").takeIf(String::isNotBlank) ?: artist
            status = details.statusCode()
        }
    }

    override suspend fun getChapterList(manga: SManga): List<SChapter> {
        val cached = chapterCache[manga.url]
        if (cached != null && System.currentTimeMillis() - cached.first < CACHE_TTL_MS) {
            return cached.second
        }
        val details = fetchDetails(manga.url)
        val chapters = parseChapters(details)
        chapterCache[manga.url] = System.currentTimeMillis() to chapters
        return chapters
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> =
        listOf(Page(0, chapter.url))

    override suspend fun fetchPageText(page: Page): String {
        val urlLiteral = JsonPrimitive(page.url).toString()
        return runCatching {
            val raw = executeJson("plugin.getHtmlContent('', $urlLiteral)")
            val element = runCatching { json.parseToJsonElement(raw) }.getOrNull()
            (element as? JsonPrimitive)?.contentOrNull ?: raw
        }.getOrElse {
            logcat(LogPriority.ERROR, it) { "MangayomiPluginSource[$pluginId]: text failed" }
            ""
        }
    }

    override fun getFilterList(): FilterList = FilterList()

    private suspend fun fetchDetails(url: String): JsonObject {
        val urlLiteral = JsonPrimitive(url).toString()
        val raw = executeJson("plugin.getDetail($urlLiteral)")
        val element = json.parseToJsonElement(raw)
        return (element as? JsonObject) ?: throw NovelPluginException("Plugin $pluginId returned no details")
    }

    private fun parseMangasPage(
        jsonResult: String,
        page: Int,
    ): MangasPage {
        if (jsonResult.isBlank() || jsonResult == "null") return MangasPage(emptyList(), false)
        return runCatching {
            val root = json.parseToJsonElement(jsonResult) as? JsonObject
                ?: return@runCatching MangasPage(emptyList(), false)
            val array = root["list"]?.jsonArray
                ?: root["novels"]?.jsonArray
                ?: return@runCatching MangasPage(emptyList(), false)
            val mangas = array.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val title = obj.string("name")?.decodeEntities() ?: return@mapNotNull null
                val link = obj.string("link") ?: obj.string("url") ?: return@mapNotNull null
                SManga.create().apply {
                    this.title = title
                    url = link
                    thumbnail_url = obj.string("imageUrl")?.let(::resolveUrl)
                    author = obj.string("author")?.decodeEntities()
                }
            }
            val hasNext = root["hasNextPage"]?.jsonPrimitive?.booleanOrNull
                ?: (mangas.isNotEmpty() && mangas.size >= PAGE_SIZE_HINT)
            MangasPage(mangas, hasNext)
        }.getOrElse {
            logcat(LogPriority.ERROR, it) { "MangayomiPluginSource[$pluginId]: page $page parse failed" }
            MangasPage(emptyList(), false)
        }
    }

    private fun parseChapters(details: JsonObject): List<SChapter> {
        val array = details["chapters"]?.jsonArray ?: return emptyList()
        val parsed = array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val title = obj.string("name")?.decodeEntities() ?: return@mapNotNull null
            val url = obj.string("url") ?: return@mapNotNull null
            SChapter.create().apply {
                name = title
                this.url = url
                date_upload = obj.string("dateUpload")?.toLongOrNull() ?: 0L
                scanlator = obj.string("scanlator")
            }
        }.toMutableList()
        // Mangayomi sources normally publish newest-first; Tachiyomi readers expect oldest-first.
        if (parsed.any { it.date_upload <= 0L } && parsed.size > 1) {
            parsed.reverse()
        } else if (parsed.size > 1) {
            parsed.sortBy(SChapter::date_upload)
        }
        parsed.forEachIndexed { index, chapter -> chapter.chapter_number = (index + 1).toFloat() }
        return parsed
    }

    private fun JsonObject.string(key: String): String? =
        this[key]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank)

    private fun JsonObject.stringList(key: String): List<String> {
        val element = this[key] ?: return emptyList()
        return when (element) {
            is JsonArray -> element.mapNotNull { it as? JsonPrimitive }.mapNotNull { it.contentOrNull }
            is JsonPrimitive -> element.contentOrNull?.takeIf(String::isNotBlank)?.let { listOf(it) }.orEmpty()
            else -> emptyList()
        }.filter(String::isNotBlank)
    }

    private fun JsonObject.statusCode(): Int =
        this["status"]?.jsonPrimitive?.intOrNull?.coerceIn(0, 5) ?: SManga.UNKNOWN

    private fun resolveUrl(value: String): String {
        if (value.startsWith("http://") || value.startsWith("https://")) return value
        if (siteUrl.isBlank()) return value
        return if (value.startsWith('/')) "$siteUrl$value" else "$siteUrl/$value"
    }

    private fun String.decodeEntities(): String =
        org.jsoup.parser.Parser.unescapeEntities(this, false)

    private suspend fun browse(block: suspend () -> MangasPage): MangasPage =
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logcat(LogPriority.ERROR, error) { "MangayomiPluginSource[$pluginId]: browse failed" }
            MangasPage(emptyList(), false)
        }

    private suspend fun executeJson(call: String): String =
        withContext(jsDispatcher) {
            executionMutex.withLock {
                if (closed) pluginFailure("Plugin $pluginId is closed")
                runAttempt(call)
            }
        }

    private suspend fun runAttempt(call: String): String =
        withTimeoutOrNull(EXECUTION_TIMEOUT_MS + TIMEOUT_GRACE_MS) {
            attempt(call)
        } ?: run {
            invalidateInstance()
            pluginFailure("Plugin $pluginId did not respond within ${EXECUTION_TIMEOUT_MS / 1000} seconds")
        }

    private suspend fun attempt(call: String): String {
        val instance = getOrCreateInstance()
        val token = "mg_${callCounter.incrementAndGet()}_${System.nanoTime()}"
        try {
            instance.execute(
                """
                globalThis.__mgDone_$token = false;
                globalThis.__mgError_$token = null;
                globalThis.__mgResult_$token = null;
                (async function() {
                    try {
                        globalThis.__mgResult_$token = JSON.stringify(await ($call));
                    } catch (e) {
                        globalThis.__mgError_$token = (e && e.stack) ? String(e) + '\n' + e.stack : String(e);
                    } finally {
                        globalThis.__mgDone_$token = true;
                    }
                })();
                """.trimIndent(),
            )
            val deadline = System.currentTimeMillis() + EXECUTION_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                if (instance.execute("!!globalThis.__mgDone_$token") == true) break
                delay(POLL_INTERVAL_MS)
                instance.execute("null")
            }
            if (instance.execute("!!globalThis.__mgDone_$token") != true) {
                invalidateInstance()
                pluginFailure("Plugin $pluginId did not respond within ${EXECUTION_TIMEOUT_MS / 1000} seconds")
            }
            val error = instance.execute("globalThis.__mgError_$token") as? String
            if (!error.isNullOrBlank()) {
                throw NovelPluginException("Plugin $pluginId failed: ${error.take(MAX_ERROR_CHARS)}")
            }
            return instance.execute("globalThis.__mgResult_$token") as? String ?: "null"
        } finally {
            runCatching {
                instance.execute(
                    "globalThis.__mgDone_$token = null; globalThis.__mgError_$token = null; " +
                        "globalThis.__mgResult_$token = null;",
                )
            }
        }
    }

    private suspend fun getOrCreateInstance(): NovelPluginInstance {
        if (closed) pluginFailure("Plugin $pluginId is closed")
        return instanceMutex.withLock {
            if (closed) pluginFailure("Plugin $pluginId is closed")
            synchronized(instanceLock) { cachedInstance }?.let { return@withLock it }
            val created = MangayomiPluginRuntime(appContext, pluginId, siteUrl, jsDispatcher)
                .open(jsCode, sourceJson)
            synchronized(instanceLock) { cachedInstance = created }
            created
        }
    }

    private fun invalidateInstance() {
        synchronized(instanceLock) {
            runCatching { cachedInstance?.close() }
            cachedInstance = null
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching {
            jsExecutor.execute {
                synchronized(instanceLock) {
                    runCatching { cachedInstance?.close() }
                    cachedInstance = null
                }
                jsExecutor.shutdown()
            }
        }.onFailure { jsExecutor.shutdownNow() }
    }

    private fun pluginFailure(message: String): Nothing = throw NovelPluginException(message)

    companion object {
        private const val EXECUTION_TIMEOUT_MS = 60_000L
        private const val TIMEOUT_GRACE_MS = 10_000L
        private const val POLL_INTERVAL_MS = 100L
        private const val CACHE_TTL_MS = 60_000L
        private const val MAX_ERROR_CHARS = 4_000
        private const val PAGE_SIZE_HINT = 20
    }
}
