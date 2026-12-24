package eu.kanade.domain.extension.manga.interactor

import android.content.pm.PackageInfo
import eu.kanade.domain.source.service.SourcePreferences
import mihon.domain.extensionrepo.manga.repository.MangaExtensionRepoRepository
import tachiyomi.core.common.preference.getAndSet

class TrustMangaExtension(
    private val mangaExtensionRepoRepository: MangaExtensionRepoRepository,
    private val preferences: SourcePreferences,
) {

    suspend fun isTrusted(pkgInfo: PackageInfo, fingerprints: List<String>): Boolean {
        val hashes = fingerprints.map(::normalizeFingerprint).filter { it.isNotBlank() }
        val signatureHash = hashes.lastOrNull() ?: return false
        val trustedFingerprints = mangaExtensionRepoRepository.getAll()
            .map { normalizeFingerprint(it.signingKeyFingerprint) }
            .filter { it.isNotBlank() }
            .toHashSet()
        trustedFingerprints += preferences.novelRepoFingerprints().map(::normalizeFingerprint)
        if (hashes.any { it in trustedFingerprints }) return true

        val pkgName = pkgInfo.packageName
        return preferences.trustedExtensions().get().any { entry ->
            if (!entry.startsWith("$pkgName:")) return@any false
            val rest = entry.removePrefix("$pkgName:")
            if (normalizeFingerprint(rest) == signatureHash) return@any true
            // Legacy entries carried a versionCode; the same signing certificate stays trusted
            // across updates, so match the hash even when the version differs.
            rest.contains(':') &&
                normalizeFingerprint(rest.substringAfter(':')) == signatureHash
        }
    }

    @Suppress("UNUSED_PARAMETER")
    fun trust(pkgName: String, versionCode: Long, signatureHash: String) {
        val normalizedHash = normalizeFingerprint(signatureHash)
        if (pkgName.isBlank() || normalizedHash.isBlank()) return
        preferences.trustedExtensions().getAndSet { exts ->
            // Trust the signing certificate for this package instead of one exact version, so
            // extensions from a configured repo stay trusted after an update. One entry per package.
            exts.filterNot { it.startsWith("$pkgName:") }.toMutableSet().also {
                it += "$pkgName:$normalizedHash"
            }
        }
    }

    fun revokeAll() {
        preferences.trustedExtensions().delete()
    }
}

private fun normalizeFingerprint(value: String): String = value.trim().lowercase()
    .removePrefix("sha256:")
    .removePrefix("sha-256:")
    .replace(":", "")
    .replace(" ", "")
