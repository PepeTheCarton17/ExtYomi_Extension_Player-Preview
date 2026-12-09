package eu.kanade.tachiyomi.novelplugin.source

import eu.kanade.tachiyomi.novelplugin.InstalledNovelPlugin
import eu.kanade.tachiyomi.novelplugin.NovelPluginDescriptor
import eu.kanade.tachiyomi.novelplugin.NovelRuntimeSource
import eu.kanade.tachiyomi.novelplugin.runtime.ShosetsuPluginRuntime
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import okhttp3.OkHttpClient
import tachiyomi.core.common.util.system.logcat
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/**
 * A novel source backed by a real Shosetsu Lua extension.
 *
 * The extension keeps Shosetsu's own link model (usually relative links expanded by the script),
 * so URLs are stored exactly as the script returns them and passed back to `parseNovel` /
 * `getPassage`. WebView navigation uses the script's `baseURL` via [siteUrl].
 */
class ShosetsuPluginSource(
    private val installedPlugin: InstalledNovelPlugin,
    private val script: String,
    private val client: OkHttpClient,
) : NovelRuntimeSource {
    private val plugin: NovelPluginDescriptor = installedPlugin.descriptor
    private val scriptBaseUrl: String? = BASE_URL_PATTERN.find(script)
        ?.groupValues
        ?.getOrNull(1)
        ?.trim()
        ?.trimEnd('/')
        ?.takeIf(String::isNotBlank)

    override val pluginId: String = plugin.id
    override val codeSha256: String = installedPlugin.codeSha256
    override val id: Long = plugin.sourceId()
    override val name: String = plugin.name
    override val lang: String = plugin.normalizedLanguage()
    override val supportsLatest: Boolean = true
    override val isNovelSource: Boolean = true

    override val siteUrl: String
        get() = runtime?.siteUrl
            ?.takeIf(String::isNotBlank)
            ?: scriptBaseUrl
            ?: plugin.site.trim().trimEnd('/')

    val version: String = plugin.version
    override val iconUrl: String = plugin.resolvedIconUrl(installedPlugin.repositoryUrl).orEmpty()

    override fun toString(): String = "$name (${lang.uppercase()}) (Shosetsu)"

    private val openMutex = Mutex()

    @Volatile private var runtime: ShosetsuPluginRuntime? = null

    @Volatile private var closed = false

    private val detailsCache = ConcurrentHashMap<String, Pair<Long, ShosetsuPluginRuntime.ShosetsuNovelInfo>>()

    override fun isSamePlugin(other: InstalledNovelPlugin): Boolean =
        other.descriptor.id == pluginId && other.codeSha256 == codeSha256

    override suspend fun getPopularManga(page: Int): MangasPage =
        browse {
            val result = ensureRuntime().popular(page)
            MangasPage(result.novels.map(::toSManga), result.hasNextPage)
        }

    override suspend fun getLatestUpdates(page: Int): MangasPage =
        browse {
            val result = ensureRuntime().latest(page)
            MangasPage(result.novels.map(::toSManga), result.hasNextPage)
        }

    override suspend fun getSearchManga(page: Int, query: String, filters: FilterList): MangasPage =
        browse {
            val result = ensureRuntime().search(query, page)
            MangasPage(result.novels.map(::toSManga), result.hasNextPage)
        }

    override suspend fun getMangaDetails(manga: SManga): SManga = browse {
        val info = details(manga.url, loadChapters = true)
        manga.apply {
            info.title?.let { title = it }
            info.imageUrl?.let { thumbnail_url = it }
            info.description?.let { description = it }
            if (info.authors.isNotEmpty()) author = info.authors.joinToString(", ")
            if (info.genres.isNotEmpty()) genre = info.genres.joinToString(", ")
            status = info.status.toSMangaStatus()
        }
    }

    override suspend fun getChapterList(manga: SManga): List<SChapter> = browse {
        val info = details(manga.url, loadChapters = true)
        info.chapters.mapIndexed { index, chapter ->
            SChapter.create().apply {
                name = chapter.title
                url = chapter.link
                chapter_number = chapter.order
                    .takeIf { it > 0 }
                    ?.toFloat()
                    ?: index.toFloat()
                date_upload = parseRelease(chapter.release)
            }
        }
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> =
        listOf(Page(0, chapter.url))

    override suspend fun fetchPageText(page: Page): String = browse {
        ensureRuntime().passage(page.url)
    }

    override fun getFilterList(): FilterList = FilterList()

    private suspend fun details(url: String, loadChapters: Boolean): ShosetsuPluginRuntime.ShosetsuNovelInfo {
        val cached = detailsCache[url]
        if (cached != null && System.currentTimeMillis() - cached.first < DETAILS_TTL_MS) {
            return cached.second
        }
        val info = ensureRuntime().details(url, loadChapters)
        detailsCache[url] = System.currentTimeMillis() to info
        return info
    }

    private suspend fun ensureRuntime(): ShosetsuPluginRuntime {
        if (closed) throw IllegalStateException("Shosetsu plugin $pluginId is closed")
        runtime?.let { return it }
        return openMutex.withLock {
            runtime?.let { return@withLock it }
            val created = ShosetsuPluginRuntime(installedPlugin, client)
            try {
                created.open(script)
            } catch (error: Throwable) {
                created.close()
                throw error
            }
            runtime = created
            created
        }
    }

    private suspend fun <T> browse(block: suspend () -> T): T =
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            logcat(LogPriority.ERROR, error) { "ShosetsuPluginSource[$pluginId]: request failed" }
            throw error
        }

    private fun toSManga(novel: ShosetsuPluginRuntime.ShosetsuNovel): SManga = SManga.create().apply {
        title = novel.title
        url = novel.link
        thumbnail_url = novel.imageUrl
    }

    private fun Int.toSMangaStatus(): Int = when (this) {
        1 -> SManga.ONGOING
        2, 4 -> SManga.COMPLETED
        5 -> 5 // cancelled
        6 -> 6 // hiatus
        else -> SManga.UNKNOWN
    }

    private fun parseRelease(release: String?): Long {
        val value = release?.trim().orEmpty()
        if (value.isEmpty()) return 0L
        value.toLongOrNull()?.let { number ->
            return if (number in 1..9_999_999_999L) {
                if (number < 100_000_000_000L) number * 1000 else number
            } else {
                number
            }
        }
        return runCatching {
            LocalDate.parse(value.take(10))
                .atStartOfDay(ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        }.getOrDefault(0L)
    }

    override fun close() {
        if (closed) return
        closed = true
        detailsCache.clear()
        runtime?.close()
        runtime = null
    }

    companion object {
        private const val DETAILS_TTL_MS = 60_000L
        private val BASE_URL_PATTERN = Regex(
            """(?m)^\s*local\s+baseURL\s*=\s*["']([^"']+)["']""",
        )
    }
}
