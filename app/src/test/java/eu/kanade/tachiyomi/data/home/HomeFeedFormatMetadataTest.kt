package eu.kanade.tachiyomi.data.home

import eu.kanade.domain.ui.model.ContentFormat
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HomeFeedFormatMetadataTest {

    @Test
    fun `movie aliases in genres or api format are detected`() {
        assertTrue(
            ContentFormat.MOVIE in HomeFeedFormatMetadata.detect(
                source = null,
                genres = listOf("Películas"),
                apiFormat = "",
            ),
        )
        assertTrue(
            ContentFormat.MOVIE in HomeFeedFormatMetadata.detect(
                source = null,
                genres = emptyList(),
                apiFormat = "MOVIE",
            ),
        )
    }

    @Test
    fun `series and tv show aliases are detected`() {
        assertTrue(
            ContentFormat.SERIES in HomeFeedFormatMetadata.detect(
                source = null,
                genres = listOf("TV Show"),
                apiFormat = "",
            ),
        )
        assertTrue(
            ContentFormat.SERIES in HomeFeedFormatMetadata.detect(
                source = null,
                genres = emptyList(),
                apiFormat = "TV",
            ),
        )
    }

    @Test
    fun `extension format hook is read without requiring an interface`() {
        assertTrue(
            ContentFormat.MOVIE in HomeFeedFormatMetadata.detect(
                source = HookedSource(),
                genres = emptyList(),
                apiFormat = "",
            ),
        )
    }

    @Test
    fun `source names identify movie and series extensions`() {
        assertTrue(ContentFormat.MOVIE in HomeFeedFormatMetadata.detectName("NetMovie"))
        assertTrue(ContentFormat.MOVIE in HomeFeedFormatMetadata.detectName("Cinejoy"))
        assertTrue(ContentFormat.MOVIE in HomeFeedFormatMetadata.detectName("PelisPlus"))
        assertTrue(ContentFormat.SERIES in HomeFeedFormatMetadata.detectName("Dramanice"))
        assertTrue(ContentFormat.SERIES in HomeFeedFormatMetadata.detectName("MyAsianTV"))
        assertTrue(HomeFeedFormatMetadata.detectName("NovelJsPlugin").isEmpty())
    }

    @Test
    fun `drama genre does not turn normal anime into a series`() {
        val formats = HomeFeedFormatMetadata.detect(
            source = null,
            genres = listOf("Action", "Drama", "Romance"),
            apiFormat = "",
        )
        assertTrue(ContentFormat.SERIES !in formats)
    }

    @Test
    fun `short word fragments do not trigger format tabs`() {
        assertTrue(
            HomeFeedFormatMetadata.detect(
                source = null,
                genres = listOf("Medicine", "ATV"),
                apiFormat = "",
            ).isEmpty(),
        )
    }

    @Test
    fun `novel format is detected from api format`() {
        assertTrue(
            ContentFormat.LIGHT_NOVEL in HomeFeedFormatMetadata.detect(
                source = null,
                genres = emptyList(),
                apiFormat = "NOVEL",
            ),
        )
    }

    @Test
    fun `novel aliases and spaced variants are detected`() {
        for (alias in listOf("Web Novel", "WEB_NOVEL", "LightNovel", "Novelas")) {
            val formats = HomeFeedFormatMetadata.detect(
                source = null,
                genres = listOf(alias),
                apiFormat = "",
            )
            assertTrue(formats.any { it == ContentFormat.WEBNOVEL || it == ContentFormat.LIGHT_NOVEL }, alias)
        }
    }

    @Test
    fun `source object name is used when extension has no format hook`() {
        assertTrue(
            ContentFormat.MOVIE in HomeFeedFormatMetadata.detect(
                source = NamedSource(),
                genres = emptyList(),
                apiFormat = "",
            ),
        )
    }

    class HookedSource {
        fun getContentFormats(): Collection<String> = listOf("Movies")
    }

    class NamedSource {
        fun getName(): String = "NetMovie"
    }
}
