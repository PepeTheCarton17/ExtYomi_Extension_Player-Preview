package eu.kanade.tachiyomi.ui.entries.anime.cast

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import eu.kanade.tachiyomi.ui.player.cast.CastMiniController
import eu.kanade.tachiyomi.ui.player.cast.components.ConnectedCast
import eu.kanade.tachiyomi.ui.player.cast.dlna.DlnaMiniController

@Composable
fun AnimeCastMiniPlayer(controller: AnimeCastController) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .navigationBarsPadding(),
    ) {
        val modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
        if (controller.connected == ConnectedCast.DLNA) {
            DlnaMiniController(modifier)
        } else {
            CastMiniController(castManager = controller.castManager, modifier = modifier)
        }
    }
}
