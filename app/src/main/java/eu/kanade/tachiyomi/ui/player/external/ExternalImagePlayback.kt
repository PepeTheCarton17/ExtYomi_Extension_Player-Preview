package eu.kanade.tachiyomi.ui.player.external

import android.app.Application
import eu.kanade.tachiyomi.source.manga.ExternalImageSource
import eu.kanade.tachiyomi.source.model.SManga
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.entries.manga.interactor.GetMangaByUrlAndSourceId
import tachiyomi.domain.entries.manga.model.Manga
import tachiyomi.domain.entries.manga.repository.MangaRepository
import tachiyomi.domain.items.chapter.interactor.GetChapterByUrlAndMangaId
import tachiyomi.domain.items.chapter.model.Chapter
import tachiyomi.domain.items.chapter.repository.ChapterRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

data class PreparedExternalImage(
    val mangaId: Long,
    val chapterId: Long,
)

/**
 * Turns an image URL into a hidden one-page manga chapter so the normal reader handles zoom,
 * history, sharing and downloads. The entry is reused when the same URL is opened again.
 */
object ExternalImagePlayback {

    private val app: Application by lazy { Injekt.get() }
    private val getMangaByUrlAndSourceId: GetMangaByUrlAndSourceId by lazy { Injekt.get() }
    private val mangaRepository: MangaRepository by lazy { Injekt.get() }
    private val getChapterByUrlAndMangaId: GetChapterByUrlAndMangaId by lazy { Injekt.get() }
    private val chapterRepository: ChapterRepository by lazy { Injekt.get() }

    suspend fun prepare(url: String, title: String? = null): PreparedExternalImage? {
        val normalized = ExternalUrlRouter.normalize(url) ?: return null
        if (ExternalUrlRouter.kind(normalized) != ExternalUrlKind.IMAGE) return null
        val fallbackTitle = normalized.substringAfterLast('/').substringBefore('?').ifBlank { "Imagen" }
        val entryTitle = title?.takeIf { it.isNotBlank() } ?: fallbackTitle
        val now = System.currentTimeMillis()

        return try {
            val manga = getMangaByUrlAndSourceId.await(normalized, ExternalImageSource.ID)
                ?: run {
                    val created = Manga.create().copy(
                        source = ExternalImageSource.ID,
                        url = normalized,
                        title = entryTitle,
                        favorite = false,
                        dateAdded = now,
                        lastUpdate = now,
                        status = SManga.UNKNOWN.toLong(),
                        thumbnailUrl = "android.resource://${app.packageName}/mipmap/ic_default_source",
                        initialized = true,
                        lastModifiedAt = now,
                        version = 1,
                    )
                    val id = mangaRepository.insertManga(created)
                        ?: getMangaByUrlAndSourceId.await(normalized, ExternalImageSource.ID)?.id
                        ?: return null
                    created.copy(id = id)
                }

            val chapter = getChapterByUrlAndMangaId.await(normalized, manga.id)
                ?: run {
                    val inserted = chapterRepository.addAllChapters(
                        listOf(
                            Chapter.create().copy(
                                mangaId = manga.id,
                                url = normalized,
                                name = entryTitle,
                                dateFetch = now,
                                dateUpload = now,
                                chapterNumber = 1.0,
                                sourceOrder = 1,
                                lastModifiedAt = now,
                                version = 1,
                            ),
                        ),
                    ).firstOrNull()
                    inserted
                        ?: getChapterByUrlAndMangaId.await(normalized, manga.id)
                        ?: return null
                }

            PreparedExternalImage(manga.id, chapter.id)
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e) { "External image: could not create manga entry" }
            null
        }
    }
}
