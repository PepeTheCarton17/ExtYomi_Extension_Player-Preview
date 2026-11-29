package eu.kanade.presentation.more.settings.screen.browse

/**
 * Same normalization the create-repo interactors use, so the exact URL the user pasted can be
 * stored under the canonical base URL that ends up in the repository table.
 */
internal fun repoBaseUrl(url: String): String = url.trim()
    .trimEnd('/')
    .removeSuffix("/index.min.json")
    .removeSuffix("/index.json")
    .removeSuffix("/index.pb")
    .trimEnd('/')

/** Old repos (and repos received from a peer) have no recorded source URL; keep the legacy value. */
internal fun copiedRepoUrl(baseUrl: String, sourceUrl: String?): String =
    sourceUrl?.takeIf { it.isNotBlank() } ?: "$baseUrl/index.min.json"
