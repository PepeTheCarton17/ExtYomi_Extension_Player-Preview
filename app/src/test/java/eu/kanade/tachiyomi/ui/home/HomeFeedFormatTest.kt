package eu.kanade.tachiyomi.ui.home

import eu.kanade.domain.ui.model.ContentFormat
import eu.kanade.tachiyomi.ui.home.StandaloneFeedScreenModel.ContinueItem
import eu.kanade.tachiyomi.ui.home.StandaloneFeedScreenModel.FeedItem
import eu.kanade.tachiyomi.ui.home.StandaloneFeedScreenModel.FeedRow
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HomeFeedFormatTest {

    @Test
    fun `manga tab excludes novel entries while novel tab includes them`() {
        val manga = item(sourceKind = "manga")
        val novel = item(sourceKind = "novel")
        assertTrue(manga.matches(FeedFormat.MANGA))
        assertFalse(novel.matches(FeedFormat.MANGA))
        assertTrue(novel.matches(FeedFormat.NOVEL))
        assertFalse(manga.matches(FeedFormat.NOVEL))
    }

    @Test
    fun `global light novel entries belong to novel tab`() {
        val novel = item(contentFormats = setOf(ContentFormat.LIGHT_NOVEL))
        assertTrue(novel.matches(FeedFormat.NOVEL))
        assertFalse(novel.matches(FeedFormat.MANGA))
    }

    @Test
    fun `popular and recent tabs use extension rows`() {
        val popular = FeedRow(key = "source:anime:1", kind = "anime")
        val latest = FeedRow(key = "latest:anime:1", kind = "anime", latest = true)
        val category = FeedRow(key = "genre:anime:action", kind = "anime", category = "Action")
        assertTrue(popular.matchesFormat(FeedFormat.POPULAR))
        assertFalse(latest.matchesFormat(FeedFormat.POPULAR))
        assertTrue(latest.matchesFormat(FeedFormat.RECENT))
        assertFalse(popular.matchesFormat(FeedFormat.RECENT))
        assertFalse(category.matchesFormat(FeedFormat.POPULAR))
        assertTrue(category.matchesFormat(FeedFormat.ALL))
    }

    @Test
    fun `novel continue entries are excluded from manga tab`() {
        val manga = continueItem(isAnime = false, isNovel = false)
        val novel = continueItem(isAnime = false, isNovel = true)
        assertTrue(manga.matches(FeedFormat.MANGA))
        assertFalse(novel.matches(FeedFormat.MANGA))
        assertTrue(novel.matches(FeedFormat.NOVEL))
        assertFalse(manga.matches(FeedFormat.NOVEL))
    }

    @Test
    fun `novel tab searches manga novel type and requires novel sources`() {
        assertTrue(FeedFormat.NOVEL.toNekoyomiSearchType() == NekoyomiSearchType.NOVEL)
        val state = StandaloneFeedScreenModel.State(availableKinds = setOf("anime", "manga"))
        assertFalse(formatHasActiveSources(state, FeedFormat.NOVEL))
        assertTrue(formatHasActiveSources(state, FeedFormat.ANIME))
    }

    private fun continueItem(isAnime: Boolean, isNovel: Boolean) = ContinueItem(
        id = 1L,
        episodeId = null,
        chapterId = null,
        title = "Title",
        subtitle = "",
        coverUrl = null,
        isAnime = isAnime,
        isNovel = isNovel,
    )

    private fun item(
        sourceKind: String? = null,
        contentFormats: Set<ContentFormat> = emptySet(),
    ) = FeedItem(
        id = 1L,
        title = "Title",
        coverUrl = null,
        isAnime = false,
        rating = "",
        synopsis = "",
        format = "",
        genres = emptyList(),
        sourceKind = sourceKind,
        contentFormats = contentFormats,
    )
}
