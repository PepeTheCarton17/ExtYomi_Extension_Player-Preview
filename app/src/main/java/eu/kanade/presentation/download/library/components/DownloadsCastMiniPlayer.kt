package eu.kanade.presentation.download.library.components

import androidx.compose.runtime.Composable
import eu.kanade.tachiyomi.ui.entries.anime.cast.AnimeCastController
import eu.kanade.tachiyomi.ui.entries.anime.cast.AnimeCastMiniPlayer

/** The anime screen's cast mini player, kept above the navigation bar of the downloads screens. */
@Composable
internal fun DownloadsCastMiniPlayer(controller: AnimeCastController) {
    AnimeCastMiniPlayer(controller)
}
