package eu.kanade.presentation.more.settings.screen.browse

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NovelRepoFormatDetectorTest {

    @Test
    fun `a github page also probes the raw repository`() {
        val candidates = NovelRepoFormatDetector.candidateUrls(
            "https://github.com/capthehacker99/ShosetLazyExtensions",
        )

        assertTrue(
            candidates.any {
                it == "https://raw.githubusercontent.com/capthehacker99/ShosetLazyExtensions/master/index.json"
            },
        )
        assertTrue(
            candidates.any {
                it == "https://raw.githubusercontent.com/capthehacker99/ShosetLazyExtensions/main/index.json"
            },
        )
    }
}
