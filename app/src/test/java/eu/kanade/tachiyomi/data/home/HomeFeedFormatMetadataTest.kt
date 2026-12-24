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

    class HookedSource {
        fun getContentFormats(): Collection<String> = listOf("Movies")
    }
}
