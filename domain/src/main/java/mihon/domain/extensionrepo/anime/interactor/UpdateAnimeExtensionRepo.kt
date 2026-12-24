package mihon.domain.extensionrepo.anime.interactor

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import mihon.domain.extensionrepo.anime.repository.AnimeExtensionRepoRepository
import mihon.domain.extensionrepo.exception.SaveExtensionRepoException
import mihon.domain.extensionrepo.model.ExtensionRepo
import mihon.domain.extensionrepo.service.ExtensionRepoService

class UpdateAnimeExtensionRepo(
    private val repository: AnimeExtensionRepoRepository,
    private val service: ExtensionRepoService,
) {

    suspend fun awaitAll() = coroutineScope {
        repository.getAll()
            .map { async { await(it) } }
            .awaitAll()
    }

    suspend fun await(repo: ExtensionRepo) {
        val newRepo = service.fetchRepoDetails(repo.baseUrl) ?: return
        if (newRepo.signingKeyFingerprint.isBlank() ||
            newRepo.signingKeyFingerprint.startsWith("NOFINGERPRINT")
        ) {
            return
        }
        if (
            repo.signingKeyFingerprint.isBlank() ||
            repo.signingKeyFingerprint.startsWith("NOFINGERPRINT") ||
            repo.signingKeyFingerprint == newRepo.signingKeyFingerprint
        ) {
            val existing = repository.getRepoBySigningKeyFingerprint(newRepo.signingKeyFingerprint)
            if (existing != null && existing.baseUrl != newRepo.baseUrl) return
            try {
                repository.upsertRepo(newRepo)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SaveExtensionRepoException) {
                // Another repository row already owns this fingerprint; trust checks read all rows.
            }
        }
    }
}
