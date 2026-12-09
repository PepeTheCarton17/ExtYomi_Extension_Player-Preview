package eu.kanade.tachiyomi.novelplugin.source

import android.content.Context
import eu.kanade.tachiyomi.novelplugin.InstalledNovelPlugin
import eu.kanade.tachiyomi.novelplugin.NovelPluginDescriptor
import eu.kanade.tachiyomi.novelplugin.NovelPluginException
import eu.kanade.tachiyomi.novelplugin.NovelRuntimeSource
import eu.kanade.tachiyomi.novelplugin.runtime.IReaderPluginRuntime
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
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * A novel source backed by an IReader self-contained JavaScript bundle.
 * IReader's `SourceBridge` already serializes its models, so this class only adapts JSON.
 */
class IReaderPluginSource(
    context: Context,
    private val installedPlugin: InstalledNovelPlugin,
    private val bundle: String,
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

    @Volatile private var siteUrlCache: String = plugin.site.trim().trimEnd('/')

    override val siteUrl: String
        get() = siteUrlCache

    private val packageId: String = plugin.metadata["bridgeId"]
        ?: plugin.metadata["pkg"].orEmpty()
    private val initFunction: String = plugin.metadata["initFunction"].orEmpty()
    private val chapterCache = HashMap<String, Pair<Long, List<SChapter>>>()

    val version: String = plugin.version
    override val iconUrl: String = plugin.resolvedIconUrl(installedPlugin.repositoryUrl).orEmpty()

    override fun toString(): String = "$name (${lang.uppercase()}) (IReader)"

    private val jsExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "IReaderPlugin-$pluginId").apply { isDaemon = true }
    }
    private val jsDispatcher = jsExecutor.asCoroutineDispatcher()
    private val instanceMutex = Mutex()
    private val executionMutex = Mutex()
    private val instanceLock = Any()
    private val callCounter = AtomicLong()

    @Volatile private var cachedInstance: NovelPluginInstance? = null

    @Volatile private var closed = false

    override fun isSamePlugin(other: InstalledNovelPlugin): Boolean =
        other.descriptor.id == pluginId && other.codeSha256 == codeSha256

    override suspend fun getPopularManga(page: Int): MangasPage =
        browse { parseMangasPage(bridge("getPopular", page, null)) }

    override suspend fun getLatestUpdates(page: Int): MangasPage =
        browse { parseMangasPage(bridge("getLatest", page, null)) }

    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage =
        browse { parseMangasPage(bridge("search", page, query)) }

    override suspend fun getMangaDetails(manga: SManga): SManga {
        val raw = bridge("getBookDetails", null, null, bookJson(manga))
        val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: return manga
        return manga.apply {
            title = obj.string("name") ?: obj.string("title") ?: title
            thumbnail_url = obj.string("imageUrl") ?: obj.string("cover") ?: thumbnail_url
            description = obj.string("description") ?: description
            author = obj.string("author") ?: author
            genre = obj.stringList("genres").joinToString(", ").takeIf(String::isNotBlank) ?: genre
            status = when (obj.string("status")?.lowercase()) {
                "completed", "complete" -> SManga.COMPLETED
                "ongoing", "publishing" -> SManga.ONGOING
                "hiatus" -> 6
                "cancelled", "canceled" -> 5
                else -> status
            }
        }
    }

    override suspend fun getChapterList(manga: SManga): List<SChapter> {
        val cached = chapterCache[manga.url]
        if (cached != null && System.currentTimeMillis() - cached.first < CACHE_TTL_MS) return cached.second
        val raw = bridge("getChapters", null, null, bookJson(manga))
        val element = runCatching { json.parseToJsonElement(raw) }.getOrNull()
        val array = (element as? JsonArray)
            ?: (element as? JsonObject)?.get("chapters")?.jsonArray
            ?: JsonArray(emptyList())
        val chapters = array.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val title = obj.string("name") ?: obj.string("title") ?: return@mapNotNull null
            val url = obj.string("url") ?: obj.string("link") ?: return@mapNotNull null
            SChapter.create().apply {
                name = title
                this.url = url
                chapter_number = (obj["chapterNumber"]?.jsonPrimitive?.doubleOrNull ?: -1.0).toFloat()
                date_upload = obj.string("dateUpload")?.toLongOrNull() ?: 0L
                scanlator = obj.string("scanlator")
            }
        }.sortedBy { it.chapter_number.takeIf { n -> n > 0f } ?: Float.MAX_VALUE }
        chapterCache[manga.url] = System.currentTimeMillis() to chapters
        return chapters
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> = listOf(Page(0, chapter.url))

    override suspend fun fetchPageText(page: Page): String {
        val chapterJson = buildJsonObject {
            put("url", page.url)
            put("link", page.url)
            put("name", "")
        }.toString()
        val raw = runCatching {
            bridge("getContentText", null, null, chapterJson)
        }.getOrNull().orEmpty()
        val element = runCatching { json.parseToJsonElement(raw) }.getOrNull()
        val texts = (element as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?: listOfNotNull((element as? JsonPrimitive)?.contentOrNull)
        return texts.filter(String::isNotBlank).joinToString("\n").ifBlank {
            // Some sources only implement getPageList/getContent; fall back to page text fields.
            runCatching { bridge("getContent", null, null, chapterJson) }.getOrNull().orEmpty()
        }
    }

    override fun getFilterList(): FilterList = FilterList()

    private fun bookJson(manga: SManga): String = buildJsonObject {
        put("url", manga.url)
        put("link", manga.url)
        put("name", manga.title)
        put("title", manga.title)
        manga.thumbnail_url?.let { put("imageUrl", it) }
    }.toString()

    private fun parseMangasPage(raw: String): MangasPage {
        val element = runCatching { json.parseToJsonElement(raw) }.getOrNull()
        val (array, hasNext) = when (element) {
            is JsonArray -> element to false
            is JsonObject -> {
                val list = element["mangas"]?.jsonArray
                    ?: element["list"]?.jsonArray
                    ?: element["novels"]?.jsonArray
                    ?: return MangasPage(emptyList(), false)
                list to (element["hasNextPage"]?.jsonPrimitive?.booleanOrNull ?: false)
            }
            else -> return MangasPage(emptyList(), false)
        }
        val mangas = array.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val title = obj.string("name") ?: obj.string("title") ?: return@mapNotNull null
            val url = obj.string("url") ?: obj.string("link") ?: return@mapNotNull null
            SManga.create().apply {
                this.title = title
                this.url = url
                thumbnail_url = obj.string("imageUrl") ?: obj.string("cover")
                author = obj.string("author")
            }
        }
        return MangasPage(mangas, hasNext)
    }

    private suspend fun bridge(
        method: String,
        page: Int?,
        query: String?,
        payloadJson: String? = null,
    ): String {
        val pkg = JsonPrimitive(packageId).toString()
        val call = when (method) {
            "getPopular", "getLatest" ->
                "globalThis.__extyomiIReader.SourceBridge.$method($pkg, ${page ?: 1})"
            "search" ->
                "globalThis.__extyomiIReader.SourceBridge.search($pkg, ${JsonPrimitive(query.orEmpty())}, ${page ?: 1})"
            "getBookDetails", "getChapters", "getContentText", "getContent" ->
                "globalThis.__extyomiIReader.SourceBridge.$method($pkg, ${payloadJson ?: "'{}'"})"
            else -> throw NovelPluginException("Unknown IReader bridge method $method")
        }
        return executeJson(call)
    }

    private suspend fun browse(block: suspend () -> MangasPage): MangasPage =
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logcat(LogPriority.ERROR, error) { "IReaderPluginSource[$pluginId]: browse failed" }
            throw error
        }

    private suspend fun executeJson(call: String): String = withContext(jsDispatcher) {
        executionMutex.withLock {
            if (closed) throw NovelPluginException("Plugin $pluginId is closed")
            runAttempt(call)
        }
    }

    private suspend fun runAttempt(call: String): String =
        withTimeoutOrNull(EXECUTION_TIMEOUT_MS + TIMEOUT_GRACE_MS) {
            attempt(call)
        } ?: run {
            invalidateInstance()
            throw NovelPluginException("Plugin $pluginId did not respond in time")
        }

    private suspend fun attempt(call: String): String {
        val instance = getOrCreateInstance()
        cacheSiteUrl(instance)
        val token = "ireader_${callCounter.incrementAndGet()}_${System.nanoTime()}"
        try {
            instance.execute(
                """
                globalThis.__irDone_$token = false;
                globalThis.__irError_$token = null;
                globalThis.__irResult_$token = null;
                (async function() {
                    try {
                        globalThis.__irResult_$token = await ($call);
                    } catch (e) {
                        globalThis.__irError_$token = (e && e.stack) ? String(e) + '\n' + e.stack : String(e);
                    } finally {
                        globalThis.__irDone_$token = true;
                    }
                })();
                """.trimIndent(),
            )
            val deadline = System.currentTimeMillis() + EXECUTION_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                if (instance.execute("!!globalThis.__irDone_$token") == true) break
                delay(POLL_INTERVAL_MS)
                instance.execute("null")
            }
            if (instance.execute("!!globalThis.__irDone_$token") != true) {
                invalidateInstance()
                throw NovelPluginException("Plugin $pluginId did not respond in time")
            }
            val error = instance.execute("globalThis.__irError_$token") as? String
            if (!error.isNullOrBlank()) {
                throw NovelPluginException("Plugin $pluginId failed: ${error.take(MAX_ERROR_CHARS)}")
            }
            return instance.execute("globalThis.__irResult_$token") as? String ?: "null"
        } finally {
            runCatching {
                instance.execute(
                    "globalThis.__irDone_$token = null; globalThis.__irError_$token = null; " +
                        "globalThis.__irResult_$token = null;",
                )
            }
        }
    }

    /**
     * IReader's index has no site URL; each source reports it from `SourceBridge.getSourceInfo`.
     * Cache it on the first call so WebView/login can open the real site instead of a local stub.
     */
    private suspend fun cacheSiteUrl(instance: NovelPluginInstance) {
        if (siteUrlCache.isNotBlank()) return
        val raw = runCatching {
            instance.execute(
                "String(globalThis.__extyomiIReader.SourceBridge.getSourceInfo(${JsonPrimitive(packageId)}))",
            ) as? String
        }.getOrNull().orEmpty()
        if (raw.isBlank()) return
        val base = runCatching {
            json.parseToJsonElement(raw).jsonObject["baseUrl"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()
        if (!base.isNullOrBlank()) siteUrlCache = base.trim().trimEnd('/')
    }

    private suspend fun getOrCreateInstance(): NovelPluginInstance {
        if (closed) throw NovelPluginException("Plugin $pluginId is closed")
        return instanceMutex.withLock {
            synchronized(instanceLock) { cachedInstance }?.let { return@withLock it }
            val runtime = IReaderPluginRuntime(appContext, pluginId, jsDispatcher)
            val created = runtime.open(bundle, initFunction, packageId)
            if (runtime.siteUrl.isNotBlank()) siteUrlCache = runtime.siteUrl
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

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)

    private fun JsonObject.stringList(key: String): List<String> {
        val element = this[key] ?: return emptyList()
        return when (element) {
            is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            is JsonPrimitive -> element.contentOrNull?.let(::listOf).orEmpty()
            else -> emptyList()
        }.filter(String::isNotBlank)
    }

    companion object {
        private const val EXECUTION_TIMEOUT_MS = 60_000L
        private const val TIMEOUT_GRACE_MS = 10_000L
        private const val POLL_INTERVAL_MS = 100L
        private const val CACHE_TTL_MS = 60_000L
        private const val MAX_ERROR_CHARS = 4_000
    }
}
