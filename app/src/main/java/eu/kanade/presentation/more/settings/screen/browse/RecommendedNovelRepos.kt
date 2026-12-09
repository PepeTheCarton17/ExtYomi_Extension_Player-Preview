package eu.kanade.presentation.more.settings.screen.browse

/**
 * Repos that are known to work with the novel runtime shipped by the app.
 *
 * Keeping them in one place makes the "recommended repos" card honest: it only offers formats the
 * app can actually execute today.
 */
internal data class RecommendedNovelRepo(
    val name: String,
    val url: String,
    val kind: NovelRepoKind,
)

internal val recommendedNovelRepos = listOf(
    RecommendedNovelRepo(
        name = "NovelSourcery",
        url = "https://raw.githubusercontent.com/NovelSourcery/extensions/repo/index.pb",
        kind = NovelRepoKind.APK,
    ),
    RecommendedNovelRepo(
        name = "LNReader",
        url = "https://raw.githubusercontent.com/LNReader/lnreader-plugins/plugins/v3.0.0/.dist/plugins.min.json",
        kind = NovelRepoKind.LNREADER_JS,
    ),
    RecommendedNovelRepo(
        name = "Shosetsu + IReader",
        url = "https://raw.githubusercontent.com/wasu-code/novel-compat-shosetsu/repo/index.min.json",
        kind = NovelRepoKind.APK,
    ),
)
