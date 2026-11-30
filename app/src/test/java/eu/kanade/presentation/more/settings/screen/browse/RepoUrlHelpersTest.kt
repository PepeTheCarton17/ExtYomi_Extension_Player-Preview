package eu.kanade.presentation.more.settings.screen.browse

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class RepoUrlHelpersTest {

    @Test
    fun `pasted index file is normalized to its base`() {
        assertEquals(
            "https://example.com/repo",
            repoBaseUrl("https://example.com/repo/index.pb"),
        )
    }

    @Test
    fun `copied url uses the exact recorded source url`() {
        val source = "https://example.com/repo/index.pb"
        assertEquals(source, copiedRepoUrl("https://example.com/repo", source))
    }

    @Test
    fun `copied url falls back for older repos`() {
        assertEquals(
            "https://example.com/repo/index.min.json",
            copiedRepoUrl("https://example.com/repo", null),
        )
    }
}
