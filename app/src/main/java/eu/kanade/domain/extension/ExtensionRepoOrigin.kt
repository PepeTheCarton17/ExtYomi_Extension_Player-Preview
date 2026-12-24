package eu.kanade.domain.extension

import mihon.domain.extensionrepo.model.ExtensionRepoUrl

/**
 * Controls where an extension came from in extension lists. Hiding a repository only hides that
 * origin label; the extension itself stays listed and installable.
 */
object ExtensionRepoOrigin {

    fun normalizedHiddenRepos(repos: Set<String>): Set<String> =
        repos.mapTo(mutableSetOf()) { ExtensionRepoUrl.normalize(it) }

    fun isHidden(repoUrl: String?, normalizedHiddenRepos: Set<String>): Boolean =
        !repoUrl.isNullOrBlank() && ExtensionRepoUrl.normalize(repoUrl) in normalizedHiddenRepos

    fun visibleLabel(
        repoUrl: String?,
        repoNames: Map<String, String>,
        normalizedHiddenRepos: Set<String>,
    ): String? {
        if (repoUrl == null || isHidden(repoUrl, normalizedHiddenRepos)) return null
        return repoNames[repoUrl]
    }
}
