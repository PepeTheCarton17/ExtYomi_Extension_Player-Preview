package eu.kanade.tachiyomi.ui.player.external

import android.content.Context
import android.net.Uri
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.util.storage.DiskUtil
import eu.kanade.tachiyomi.util.storage.ImportResult
import eu.kanade.tachiyomi.util.storage.LocalSourceImporter
import eu.kanade.tachiyomi.util.storage.LocalSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import logcat.LogPriority
import okhttp3.Request
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.entries.manga.interactor.GetMangaByUrlAndSourceId
import tachiyomi.domain.entries.manga.model.Manga
import tachiyomi.domain.entries.manga.repository.MangaRepository
import tachiyomi.domain.items.chapter.interactor.GetChapterByUrlAndMangaId
import tachiyomi.domain.items.chapter.model.Chapter
import tachiyomi.domain.items.chapter.repository.ChapterRepository
import tachiyomi.domain.source.manga.service.MangaSourceManager
import tachiyomi.source.local.entries.novel.LocalNovelSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.IOException

data class PreparedExternalNovel(
    val mangaId: Long,
    val chapterId: Long,
)

/**
 * EPUB URLs are imported into the local novel source and opened with the normal novel reader.
 * That keeps text layout, TTS, history and the novel library working exactly like a local book.
 */
object ExternalEpubPlayback {

    private val network: NetworkHelper by lazy { Injekt.get() }
    private val importers: MangaSourceManager by lazy { Injekt.get() }
    private val getMangaByUrlAndSourceId: GetMangaByUrlAndSourceId by lazy { Injekt.get() }
    private val mangaRepository: MangaRepository by lazy { Injekt.get() }
    private val getChapterByUrlAndMangaId: GetChapterByUrlAndMangaId by lazy { Injekt.get() }
    private val chapterRepository: ChapterRepository by lazy { Injekt.get() }

    suspend fun prepare(context: Context, url: String, title: String? = null): PreparedExternalNovel? {
        val normalized = ExternalUrlRouter.normalize(url) ?: return null
        if (ExternalUrlRouter.kind(normalized) != ExternalUrlKind.EPUB) return null
        val fallbackTitle = normalized.substringAfterLast('/').substringBefore('?')
            .removeSuffix(".epub")
            .ifBlank { "Novela" }
        val entryTitle = title?.takeIf { it.isNotBlank() } ?: fallbackTitle
        val temp = download(context, normalized) ?: return null
        return try {
            importers.isInitialized.first { it }
            val result = LocalSourceImporter(context).import(
                type = LocalSourceType.NOVEL,
                title = entryTitle,
                sources = listOf(UniFile.fromFile(temp) ?: return null),
            )
            if (result !is ImportResult.Done) return null
            val source = importers.get(LocalNovelSource.ID) as? LocalNovelSource ?: return null
            val folderName = DiskUtil.buildValidFilename(entryTitle)
            val sManga = SManga.create().apply {
                this.url = folderName
                this.title = entryTitle
            }
            val detailed = source.getMangaDetails(sManga)
            val sChapter = source.getChapterList(detailed).firstOrNull() ?: return null
            val now = System.currentTimeMillis()
            val manga = getMangaByUrlAndSourceId.await(detailed.url, LocalNovelSource.ID)
                ?: run {
                    val created = Manga.create().copy(
                        source = LocalNovelSource.ID,
                        url = detailed.url,
                        title = detailed.title.ifBlank { entryTitle },
                        favorite = false,
                        dateAdded = now,
                        lastUpdate = now,
                        status = detailed.status.toLong(),
                        thumbnailUrl = detailed.thumbnail_url,
                        initialized = true,
                        lastModifiedAt = now,
                        version = 1,
                        isNovel = true,
                    )
                    val id = mangaRepository.insertManga(created)
                        ?: getMangaByUrlAndSourceId.await(detailed.url, LocalNovelSource.ID)?.id
                        ?: return null
                    created.copy(id = id)
                }
            val chapter = getChapterByUrlAndMangaId.await(sChapter.url, manga.id)
                ?: run {
                    val inserted = chapterRepository.addAllChapters(
                        listOf(
                            Chapter.create().copy(
                                mangaId = manga.id,
                                url = sChapter.url,
                                name = sChapter.name,
                                dateFetch = now,
                                dateUpload = sChapter.date_upload.takeIf { it > 0 } ?: now,
                                chapterNumber = sChapter.chapter_number.toDouble(),
                                sourceOrder = 1,
                                lastModifiedAt = now,
                                version = 1,
                            ),
                        ),
                    ).firstOrNull()
                    inserted ?: getChapterByUrlAndMangaId.await(sChapter.url, manga.id) ?: return null
                }
            PreparedExternalNovel(manga.id, chapter.id)
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e) { "External EPUB: import failed" }
            null
        } finally {
            temp.delete()
        }
    }

    private suspend fun download(context: Context, url: String): File? = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "external_epub").apply { mkdirs() }
        val rawName = url.substringAfterLast('/').substringBefore('?').ifBlank { "book.epub" }
        val name = if (rawName.endsWith(".epub", ignoreCase = true)) rawName else "$rawName.epub"
        val target = File(dir, "${System.currentTimeMillis()}-$name")
        try {
            when {
                url.startsWith("content://") -> {
                    context.contentResolver.openInputStream(Uri.parse(url))?.use { input ->
                        target.outputStream().use { input.copyTo(it) }
                    } ?: return@withContext null
                }
                url.startsWith("file://") -> {
                    val source = Uri.parse(url).path?.let(::File) ?: return@withContext null
                    source.copyTo(target, overwrite = true)
                }
                else -> {
                    val request = Request.Builder().url(url).build()
                    network.client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                        response.body.byteStream().use { input ->
                            target.outputStream().use { input.copyTo(it) }
                        }
                    }
                }
            }
            target.takeIf { it.length() > 0 }
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e) { "External EPUB: download failed" }
            target.delete()
            null
        }
    }
}
