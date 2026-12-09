/*
 * Adapted from Hayai (https://github.com/HayaiApp/hayai, Apache-2.0) and LNReader
 * (https://github.com/LNReader/lnreader, MIT).
 */
package eu.kanade.tachiyomi.novelplugin.source

import android.content.Context
import eu.kanade.tachiyomi.novelplugin.InstalledNovelPlugin
import eu.kanade.tachiyomi.novelplugin.NovelPluginDescriptor
import eu.kanade.tachiyomi.novelplugin.NovelPluginException
import eu.kanade.tachiyomi.novelplugin.NovelRuntimeSource
import eu.kanade.tachiyomi.novelplugin.pluginFailure
import eu.kanade.tachiyomi.novelplugin.pluginRequire
import eu.kanade.tachiyomi.novelplugin.runtime.NovelPluginInstance
import eu.kanade.tachiyomi.novelplugin.runtime.NovelPluginRuntime
import eu.kanade.tachiyomi.source.CatalogueSource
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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import logcat.LogPriority
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import tachiyomi.core.common.util.system.logcat
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * A [CatalogueSource] backed by an LNReader-compatible JavaScript plugin.
 *
 * JS never runs on the caller's thread: every source owns a single-thread executor and a cached
 * QuickJS runtime. The runtime is recreated once if it was closed underneath an in-flight call.
 */
class NovelPluginSource(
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
    val version: String = plugin.version
    override val iconUrl: String = plugin.resolvedIconUrl(installedPlugin.repositoryUrl).orEmpty()
    override val siteUrl: String = plugin.site.trim().trimEnd('/').ifBlank { DEFAULT_SITE }

    override val id: Long = plugin.sourceId()
    override val name: String = plugin.name
    override val lang: String = plugin.normalizedLanguage()
    override val supportsLatest: Boolean = true
    override val isNovelSource: Boolean = true

    override fun toString(): String = "$name (${lang.uppercase()}) (JS)"

    // QuickJS caches its JNI environment per thread, so every call must use the same thread.
    private val jsExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "NovelPlugin-$pluginId").apply { isDaemon = true }
    }
    private val jsDispatcher = jsExecutor.asCoroutineDispatcher()

    private val instanceMutex = Mutex()

    // Serialises whole plugin calls: evaluations suspend while polling, and the shared VM plus the
    // fallback cheerio cache are not reentrant.
    private val executionMutex = Mutex()
    private val instanceLock = Any()

    @Volatile private var cachedInstance: NovelPluginInstance? = null

    @Volatile private var closed = false

    private val parseNovelMutex = Mutex()
    private val parseChapterMutex = Mutex()
    private val parseNovelCache = ConcurrentHashMap<String, Pair<String, Long>>()
    private val parseChapterCache = ConcurrentHashMap<String, Pair<String, Long>>()

    override suspend fun getPopularManga(page: Int): MangasPage =
        browse {
            parseMangasPage(
                executePluginMethod(popularCall(page, latest = false)),
                page,
            )
        }

    override suspend fun getLatestUpdates(page: Int): MangasPage =
        browse {
            parseMangasPage(
                executePluginMethod(popularCall(page, latest = true)),
                page,
            )
        }

    override suspend fun getSearchManga(
        page: Int,
        query: String,
        filters: FilterList,
    ): MangasPage {
        val call = if (query.isBlank()) {
            popularCall(page, latest = false)
        } else {
            "plugin.searchNovels('${escapeJsString(query)}', $page)"
        }
        return browse { parseMangasPage(executePluginMethod(call), page) }
    }

    override fun getFilterList(): FilterList = FilterList()

    override suspend fun getMangaDetails(manga: SManga): SManga =
        try {
            parseNovelDetails(parseNovelCached(manga.url), manga)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logcat(LogPriority.ERROR, error) { "NovelPluginSource[$pluginId]: details failed" }
            manga
        }

    override suspend fun getChapterList(manga: SManga): List<SChapter> =
        try {
            val result = parseNovelCached(manga.url)
            val chapters = parseChapterList(result).toMutableList()
            val totalPages = runCatching {
                json.parseToJsonElement(result).jsonObject["totalPages"].asStringOrNull()?.toIntOrNull() ?: 1
            }.getOrDefault(1)

            if (totalPages > 1 || chapters.isEmpty()) {
                val path = escapeJsString(pluginPath(manga.url))
                val hasParsePage = executePluginMethod("typeof plugin.parsePage === 'function'") == "true"
                val maxPages = totalPages.coerceAtLeast(1).coerceAtMost(MAX_CHAPTER_PAGES)
                val startPage = if (chapters.isEmpty()) 1 else 2
                if (totalPages > MAX_CHAPTER_PAGES) {
                    logcat(LogPriority.WARN) {
                        "NovelPluginSource[$pluginId]: capping $totalPages chapter pages to $MAX_CHAPTER_PAGES"
                    }
                }
                if (hasParsePage && startPage <= maxPages) {
                    for (page in startPage..maxPages) {
                        runCatching {
                            parsePageChapters(executePluginMethod("plugin.parsePage('$path', $page)"))
                        }.onSuccess { chapters += it }
                            .onFailure { error ->
                                if (error is CancellationException) throw error
                                logcat(LogPriority.WARN, error) {
                                    "NovelPluginSource[$pluginId]: chapter page $page failed"
                                }
                            }
                    }
                }
            }

            // LNReader plugins usually return newest-first, but some sites return oldest-first.
            // Correct the order before assigning synthetic numbers, otherwise the numbers end up
            // inverted (newest = 1) and any consumer that sorts by number breaks.
            val numbered = chapters.mapNotNull { it.chapter_number.takeIf { number -> number >= 0f } }
            val alreadyOldestFirst = numbered.size >= 2 && numbered.first() < numbered.last()
            if (!alreadyOldestFirst) chapters.reverse()
            chapters.forEachIndexed { index, chapter ->
                if (chapter.chapter_number < 0f) {
                    chapter.chapter_number = (index + 1).toFloat()
                }
            }
            chapters
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logcat(LogPriority.ERROR, error) { "NovelPluginSource[$pluginId]: chapter list failed" }
            throw error
        }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        if (chapter.url.isBlank()) {
            logcat(LogPriority.ERROR) { "NovelPluginSource[$pluginId]: chapter url is blank" }
            return emptyList()
        }
        return listOf(Page(0, chapter.url))
    }

    override suspend fun fetchPageText(page: Page): String {
        pluginRequire(page.url.isNotBlank()) {
            "Plugin $pluginId returned a chapter without URL"
        }
        return try {
            extractChapterText(parseChapterCached(page.url))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logcat(LogPriority.ERROR, error) { "NovelPluginSource[$pluginId]: chapter text failed" }
            throw error
        }
    }

    override fun isSamePlugin(other: InstalledNovelPlugin): Boolean =
        installedPlugin.descriptor.version == other.descriptor.version &&
            installedPlugin.codeSha256 == other.codeSha256

    override fun close() {
        if (closed) return
        closed = true
        // QuickJS' JNI environment is tied to the thread that created it, so tear the runtime
        // down on the same executor instead of the caller (manager/UI) thread.
        runCatching {
            jsExecutor.execute {
                synchronized(instanceLock) {
                    runCatching { cachedInstance?.close() }
                    cachedInstance = null
                }
                jsExecutor.shutdown()
            }
        }.onFailure {
            jsExecutor.shutdownNow()
        }
    }

    private suspend fun browse(block: suspend () -> MangasPage): MangasPage =
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logcat(LogPriority.ERROR, error) { "NovelPluginSource[$pluginId]: browse failed" }
            // Let the paging layer show a retry/error instead of silently rendering an empty list.
            throw error
        }

    private fun popularCall(page: Int, latest: Boolean): String =
        "plugin.popularNovels($page, { showLatestNovels: $latest, filters: (plugin.filters || {}) })"

    private suspend fun parseNovelCached(mangaUrl: String): String {
        pluginRequire(mangaUrl.isNotBlank()) { "Plugin $pluginId received a novel without URL" }
        val path = escapeJsString(pluginPath(mangaUrl))
        return parseNovelMutex.withLock {
            val now = System.currentTimeMillis()
            parseNovelCache[path]?.takeIf { (now - it.second) < CACHE_TTL_MS }?.let { return@withLock it.first }
            val result = executePluginMethod("plugin.parseNovel('$path')")
            if (result.length <= MAX_CACHE_ENTRY_CHARS) {
                parseNovelCache[path] = result to now
                trimCache(parseNovelCache)
            }
            result
        }
    }

    private suspend fun parseChapterCached(chapterUrl: String): String {
        pluginRequire(chapterUrl.isNotBlank()) { "Plugin $pluginId received a chapter without URL" }
        val path = escapeJsString(pluginPath(chapterUrl))
        return parseChapterMutex.withLock {
            val now = System.currentTimeMillis()
            parseChapterCache[path]?.takeIf { (now - it.second) < CACHE_TTL_MS }?.let { return@withLock it.first }
            val result = executePluginMethod("plugin.parseChapter('$path')")
            if (result.length <= MAX_CACHE_ENTRY_CHARS) {
                parseChapterCache[path] = result to now
                trimCache(parseChapterCache)
            }
            result
        }
    }

    private fun trimCache(cache: ConcurrentHashMap<String, Pair<String, Long>>) {
        if (cache.size <= MAX_CACHE_ENTRIES) return
        cache.entries
            .sortedBy { it.value.second }
            .take(cache.size - MAX_CACHE_ENTRIES)
            .forEach { cache.remove(it.key) }
    }

    private suspend fun executePluginMethod(methodCall: String): String =
        withContext(jsDispatcher) {
            executionMutex.withLock {
                if (closed) pluginFailure("Plugin $pluginId is closed")
                try {
                    runAttempt(methodCall)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (!closed && isClosedRuntimeError(error)) {
                        logcat(LogPriority.WARN) {
                            "NovelPluginSource[$pluginId]: runtime was closed, recreating once"
                        }
                        invalidateInstance()
                        runAttempt(methodCall)
                    } else {
                        throw error
                    }
                }
            }
        }

    private suspend fun runAttempt(methodCall: String): String =
        withTimeoutOrNull(EXECUTION_TIMEOUT_MS + TIMEOUT_GRACE_MS) {
            attempt(methodCall)
        } ?: run {
            invalidateInstance()
            pluginFailure("Plugin $pluginId did not respond within ${EXECUTION_TIMEOUT_MS / 1000} seconds")
        }

    private suspend fun attempt(methodCall: String): String {
        val instance = getOrCreateInstance()
        val token = "extyomi_${System.nanoTime()}"
        var result: String? = null
        var pluginError: String? = null
        try {
            instance.execute(bootstrapScript(token, methodCall))
            val deadline = System.currentTimeMillis() + EXECUTION_TIMEOUT_MS
            var done = false
            while (System.currentTimeMillis() < deadline) {
                if (instance.execute("!!globalThis.__extyomi_done_$token") == true) {
                    done = true
                    break
                }
                delay(POLL_INTERVAL_MS)
                instance.execute("null")
            }
            if (!done) {
                invalidateInstance()
                pluginFailure("Plugin $pluginId did not respond within ${EXECUTION_TIMEOUT_MS / 1000} seconds")
            }
            pluginError = instance.execute("globalThis.__extyomi_error_$token") as? String
            result = instance.execute("globalThis.__extyomi_result_$token") as? String
        } finally {
            runCatching {
                instance.execute(
                    """
                    delete globalThis.__extyomi_result_$token;
                    delete globalThis.__extyomi_error_$token;
                    delete globalThis.__extyomi_done_$token;
                    if (globalThis.__clearCheerioCache) { globalThis.__clearCheerioCache(); }
                    """.trimIndent(),
                )
            }
        }

        if (!pluginError.isNullOrEmpty() && pluginError != "null") {
            throw NovelPluginException(
                "Plugin $pluginId failed: ${pluginError.orEmpty().take(MAX_ERROR_CHARS)}",
            )
        }
        return result ?: "null"
    }

    private fun bootstrapScript(token: String, methodCall: String): String =
        """
        (function() {
            globalThis.__extyomi_result_$token = null;
            globalThis.__extyomi_error_$token = null;
            globalThis.__extyomi_done_$token = false;
            try {
                var maybePromise = ($methodCall);
                Promise.resolve(maybePromise).then(function(result) {
                    try {
                        globalThis.__extyomi_result_$token = JSON.stringify(result);
                    } catch (e) {
                        globalThis.__extyomi_result_$token = 'null';
                    }
                    globalThis.__extyomi_done_$token = true;
                }).catch(function(e) {
                    globalThis.__extyomi_error_$token =
                        (e && e.stack) ? (String(e) + '\n' + e.stack) : String(e);
                    globalThis.__extyomi_done_$token = true;
                });
            } catch (e) {
                globalThis.__extyomi_error_$token =
                    (e && e.stack) ? (String(e) + '\n' + e.stack) : String(e);
                globalThis.__extyomi_done_$token = true;
            }
        })();
        """.trimIndent()

    private suspend fun getOrCreateInstance(): NovelPluginInstance {
        if (closed) pluginFailure("Plugin $pluginId is closed")
        return instanceMutex.withLock {
            if (closed) pluginFailure("Plugin $pluginId is closed")
            synchronized(instanceLock) { cachedInstance }?.let { return@withLock it }
            val created = NovelPluginRuntime(appContext, pluginId, siteUrl, jsDispatcher).open(jsCode)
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

    private fun isClosedRuntimeError(error: Throwable): Boolean {
        val message = error.message.orEmpty()
        return message.contains("context is destroyed", ignoreCase = true) ||
            message.contains("vm is not cached", ignoreCase = true)
    }

    private fun parseMangasPage(
        jsonResult: String,
        page: Int,
    ): MangasPage {
        if (jsonResult == "null" || jsonResult.isBlank()) {
            return MangasPage(emptyList(), false)
        }
        return runCatching {
            val parsed = json.parseToJsonElement(jsonResult)
            val mangaArray: JsonArray
            var explicitHasNext: Boolean? = null
            when (parsed) {
                is JsonArray -> mangaArray = parsed
                is JsonObject -> {
                    mangaArray = parsed["novels"]?.jsonArray
                        ?: parsed["results"]?.jsonArray
                        ?: return@runCatching MangasPage(emptyList(), false)
                    explicitHasNext = parsed["hasNextPage"].asStringOrNull()?.toBooleanStrictOrNull()
                }
                else -> return@runCatching MangasPage(emptyList(), false)
            }
            val mangas = mangaArray.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val title = obj.stringOrNull("name")?.decodeEntities() ?: return@mapNotNull null
                val path = obj.stringOrNull("path")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                runCatching {
                    SManga.create().apply {
                        this.title = title
                        url = pluginPath(path)
                        thumbnail_url = resolveCover(obj.stringOrNull("cover"))
                        author = obj.stringOrNull("author")?.decodeEntities()
                    }
                }.getOrNull()
            }
            val hasNext = explicitHasNext ?: (mangas.isNotEmpty() && mangas.size >= PAGE_SIZE_HINT)
            MangasPage(mangas, hasNext)
        }.getOrElse {
            logcat(LogPriority.ERROR, it) { "NovelPluginSource[$pluginId]: failed to parse page $page" }
            MangasPage(emptyList(), false)
        }
    }

    private fun parseNovelDetails(
        jsonResult: String,
        existing: SManga,
    ): SManga {
        if (jsonResult == "null" || jsonResult.isBlank()) return existing
        return runCatching {
            val obj = json.parseToJsonElement(jsonResult).jsonObject
            SManga.create().apply {
                url = existing.url
                title = obj.stringOrNull("name")?.decodeEntities() ?: existing.title
                author = obj.stringOrNull("author")?.decodeEntities() ?: existing.author
                artist = obj.stringOrNull("artist")?.decodeEntities() ?: existing.artist
                description = (
                    obj.stringOrNull("summary")
                        ?: obj.stringOrNull("desc")
                        ?: obj.stringOrNull("description")
                    )
                    ?.let(::normalizeHtmlDescription)
                    ?.let { stripInvalidChars(it) }
                    ?: existing.description
                genre = obj["genres"].asStringList()?.joinToString(", ")
                    ?: obj["tags"].asStringList()?.joinToString(", ")
                    ?: obj.stringOrNull("genre")?.decodeEntities()
                    ?: existing.genre
                thumbnail_url = resolveCover(obj.stringOrNull("cover")) ?: existing.thumbnail_url
                status = when (obj.stringOrNull("status")) {
                    "Ongoing" -> SManga.ONGOING
                    "Completed" -> SManga.COMPLETED
                    "On Hiatus", "OnHiatus" -> SManga.ON_HIATUS
                    "Cancelled" -> SManga.CANCELLED
                    "Licensed" -> SManga.LICENSED
                    "Publishing Finished", "PublishingFinished" -> SManga.PUBLISHING_FINISHED
                    else -> existing.status
                }
                initialized = true
            }
        }.getOrElse {
            logcat(LogPriority.ERROR, it) { "NovelPluginSource[$pluginId]: failed to parse details" }
            existing
        }
    }

    private fun parseChapterList(jsonResult: String): List<SChapter> {
        if (jsonResult == "null" || jsonResult.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(jsonResult) }
            .getOrElse {
                logcat(LogPriority.ERROR, it) { "NovelPluginSource[$pluginId]: failed to parse chapters" }
                return emptyList()
            }
        val chapters = when (root) {
            is JsonObject -> root["chapters"]?.jsonArray ?: return emptyList()
            is JsonArray -> root
            else -> return emptyList()
        }
        return runCatching { parseChapterArray(chapters) }
            .getOrElse {
                logcat(LogPriority.ERROR, it) { "NovelPluginSource[$pluginId]: failed to read chapters" }
                emptyList()
            }
    }

    private fun parsePageChapters(jsonResult: String): List<SChapter> {
        if (jsonResult == "null" || jsonResult.isBlank()) return emptyList()
        val root = runCatching { json.parseToJsonElement(jsonResult) }
            .getOrElse {
                logcat(LogPriority.ERROR, it) { "NovelPluginSource[$pluginId]: failed to parse chapter page" }
                return emptyList()
            }
        val chapters = when (root) {
            is JsonObject -> root["chapters"]?.jsonArray ?: return emptyList()
            is JsonArray -> root
            else -> return emptyList()
        }
        return runCatching { parseChapterArray(chapters) }
            .getOrElse {
                logcat(LogPriority.ERROR, it) { "NovelPluginSource[$pluginId]: failed to read chapter page" }
                emptyList()
            }
    }

    private fun parseChapterArray(chapters: JsonArray): List<SChapter> =
        chapters.mapIndexedNotNull { index, element ->
            val obj = element as? JsonObject ?: return@mapIndexedNotNull null
            val path = obj.stringOrNull("path")?.takeIf(String::isNotBlank) ?: return@mapIndexedNotNull null
            runCatching {
                SChapter.create().apply {
                    name = obj.stringOrNull("name")?.decodeEntities() ?: "Chapter ${index + 1}"
                    url = pluginPath(path)
                    chapter_number = obj.stringOrNull("chapterNumber")?.toFloatOrNull() ?: -1f
                    date_upload = obj.stringOrNull("releaseTime")
                        ?.let { parseReleaseTime(it) }
                        ?: 0L
                }
            }.getOrNull()
        }

    private fun extractChapterText(result: String): String {
        val raw = if (result.startsWith("{")) {
            runCatching {
                val obj = json.parseToJsonElement(result).jsonObject
                pickContentField(obj) ?: decodeJsonStringIfQuoted(result)
            }.getOrElse { decodeJsonStringIfQuoted(result) }
        } else {
            decodeJsonStringIfQuoted(result)
        }
        return normalizePluginContent(raw)
    }

    private fun pickContentField(obj: JsonObject): String? =
        obj.stringOrNull("chapterText")
            ?: obj.stringOrNull("text")
            ?: obj.stringOrNull("content")
            ?: obj.stringOrNull("html")

    private fun decodeJsonStringIfQuoted(value: String): String {
        if (value.isBlank() || value == "null") return ""
        return runCatching {
            val element = json.parseToJsonElement(value)
            if (element is JsonPrimitive) element.contentOrNull ?: "" else value
        }.getOrDefault(value)
    }

    private fun resolveCover(value: String?): String? {
        val cover = value?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        return when {
            cover.startsWith("http://", ignoreCase = true) ||
                cover.startsWith("https://", ignoreCase = true) -> cover
            cover.startsWith("//") -> "https:$cover"
            cover.startsWith("/") -> siteUrl + cover
            else -> "$siteUrl/$cover"
        }
    }

    private fun parseReleaseTime(value: String): Long {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return 0L
        if (trimmed.contains('T')) {
            runCatching { java.time.Instant.parse(trimmed).toEpochMilli() }
                .getOrNull()
                ?.let { return it }
        }
        RELATIVE_DATE.find(trimmed)?.let { match ->
            val amount = match.groupValues[1].toLongOrNull() ?: return@let
            val unitMillis = when (match.groupValues[2].lowercase()) {
                "second" -> 1_000L
                "minute" -> 60_000L
                "hour" -> 3_600_000L
                "day" -> 86_400_000L
                "week" -> 604_800_000L
                "month" -> 2_592_000_000L
                "year" -> 31_536_000_000L
                else -> return@let
            }
            return System.currentTimeMillis() - amount * unitMillis
        }
        DATE_FORMATS.forEach { format ->
            runCatching {
                SimpleDateFormat(format, Locale.US).parse(trimmed)?.time
            }.getOrNull()?.let { return it }
        }
        return 0L
    }

    private fun pluginPath(value: String): String {
        val trimmed = value.trim()
        return when {
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("/") -> trimmed
            else -> "/$trimmed"
        }
    }

    private fun String.decodeEntities(): String =
        stripInvalidChars(Parser.unescapeEntities(this, true))

    private fun escapeJsString(value: String): String =
        value
            .replace("\\", "\\\\")
            .replace("'", "\\'")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\u2028", "\\u2028")
            .replace("\u2029", "\\u2029")

    companion object {
        private const val DEFAULT_SITE = "https://example.com"
        private const val EXECUTION_TIMEOUT_MS = 60_000L
        private const val TIMEOUT_GRACE_MS = 10_000L
        private const val POLL_INTERVAL_MS = 100L
        private const val CACHE_TTL_MS = 60_000L
        private const val MAX_CACHE_ENTRIES = 4
        private const val MAX_CACHE_ENTRY_CHARS = 2_000_000
        private const val MAX_CHAPTER_PAGES = 100
        private const val MAX_ERROR_CHARS = 4_000
        private const val PAGE_SIZE_HINT = 20

        private val RELATIVE_DATE = Regex(
            """(\d+)\s+(second|minute|hour|day|week|month|year)s?\s+ago""",
            RegexOption.IGNORE_CASE,
        )
        private val DATE_FORMATS = listOf(
            "yyyy-MM-dd",
            "MMMM dd, yyyy",
            "MMMM d, yyyy",
            "MMM dd, yyyy",
            "MMM d, yyyy",
            "dd MMMM yyyy",
            "dd MMM yyyy",
            "dd/MM/yyyy",
            "MM/dd/yyyy",
        )
        private val INVALID_CHARS = Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\uFFFE\\uFFFF]")
        private val HTML_TAG_REGEX = Regex(
            "<(?:p|div|br|span|h[1-6]|ul|ol|li|a|img|table|blockquote|strong|em|b|i|code)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val DOUBLE_ENCODED_ENTITY_REGEX = Regex(
            "&amp;([a-zA-Z][a-zA-Z0-9]{1,30}|#[0-9]{1,7}|#x[0-9a-fA-F]{1,6});",
        )

        internal fun stripInvalidChars(value: String): String =
            if (value.isEmpty()) value else INVALID_CHARS.replace(value, "")

        internal fun looksLikeHtml(value: String): Boolean = HTML_TAG_REGEX.containsMatchIn(value)

        internal fun normalizePluginContent(raw: String): String {
            val normalized = if (!looksLikeHtml(raw)) {
                Parser.unescapeEntities(raw, false)
            } else {
                fixDoubleEncodedEntities(raw)
            }
            return stripInvalidChars(normalized)
        }

        internal fun fixDoubleEncodedEntities(html: String): String {
            if (!html.contains("&amp;")) return html
            return html.replace(DOUBLE_ENCODED_ENTITY_REGEX) { "&${it.groupValues[1]};" }
        }
    }
}

private fun JsonObject.stringOrNull(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonElement?.asStringOrNull(): String? =
    (this as? JsonPrimitive)?.contentOrNull

private fun JsonElement?.asStringList(): List<String>? =
    when (this) {
        is JsonArray -> mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotBlank) }
            .takeIf { it.isNotEmpty() }
        is JsonPrimitive ->
            contentOrNull
                ?.split(',')
                ?.map(String::trim)
                ?.filter(String::isNotBlank)
                ?.takeIf { it.isNotEmpty() }
        else -> null
    }

private fun normalizeHtmlDescription(value: String): String =
    runCatching { Jsoup.parseBodyFragment(value).text().trim() }.getOrDefault(value)
