package eu.kanade.domain.extension

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ExtensionRepoOriginTest {

    private val repoNames = mapOf(
        "https://example.com/repo" to "Example Repo",
        "https://other.com/repo" to "Other Repo",
    )

    @Test
    fun `hidden repository hides only its origin label`() {
        val hidden = ExtensionRepoOrigin.normalizedHiddenRepos(setOf("https://example.com/repo/"))
        assertTrue(ExtensionRepoOrigin.isHidden("https://example.com/repo", hidden))
        assertNull(
            ExtensionRepoOrigin.visibleLabel("https://example.com/repo", repoNames, hidden),
        )
        assertEquals(
            "Other Repo",
            ExtensionRepoOrigin.visibleLabel("https://other.com/repo", repoNames, hidden),
        )
    }

    @Test
    fun `hidden index url matches the extension base url`() {
        val hidden = ExtensionRepoOrigin.normalizedHiddenRepos(
            setOf("https://example.com/repo/index.min.json"),
        )
        assertTrue(ExtensionRepoOrigin.isHidden("https://example.com/repo", hidden))
    }

    @Test
    fun `visible repository keeps its origin label`() {
        val hidden = ExtensionRepoOrigin.normalizedHiddenRepos(setOf("https://other.com/repo"))
        assertFalse(ExtensionRepoOrigin.isHidden("https://example.com/repo", hidden))
        assertEquals(
            "Example Repo",
            ExtensionRepoOrigin.visibleLabel("https://example.com/repo", repoNames, hidden),
        )
        assertNull(ExtensionRepoOrigin.visibleLabel(null, repoNames, hidden))
    }
}
