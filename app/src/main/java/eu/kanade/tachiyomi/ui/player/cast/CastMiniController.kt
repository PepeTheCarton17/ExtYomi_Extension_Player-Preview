package eu.kanade.tachiyomi.ui.player.cast

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.player.CastManager

@Composable
fun CastMiniController(
    castManager: CastManager,
    modifier: Modifier = Modifier,
    onControllerClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val currentMedia by castManager.currentMedia.collectAsState()
    val isPlaying by castManager.isPlaying.collectAsState()
    val currentPosition by castManager.positionSeconds.collectAsState()
    val duration by castManager.durationSeconds.collectAsState()

    CastMiniBar(
        title = currentMedia?.title.orEmpty(),
        subtitle = currentMedia?.subtitle.orEmpty(),
        thumbnail = currentMedia?.thumbnail,
        isPlaying = isPlaying,
        positionSeconds = currentPosition,
        durationSeconds = duration,
        onClick = {
            val direct = castManager.backend == CastBackend.DIRECT
            openCastControls(context, direct)
            if (!direct) (context as? ComponentActivity)?.overrideOpenTransition()
        },
        onPrevious = castManager::previousVideo,
        onSeekBack = { castManager.seekRelative(-10) },
        onTogglePlay = castManager::togglePlayPause,
        onSeekForward = { castManager.seekRelative(10) },
        onNext = castManager::nextVideo,
        modifier = modifier,
        onControllerClick = onControllerClick,
    )
}

private fun ComponentActivity.overrideOpenTransition() {
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        overrideActivityTransition(android.app.Activity.OVERRIDE_TRANSITION_OPEN, R.anim.fade_in, R.anim.slide_out_up)
    } else {
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.fade_in, R.anim.slide_out_up)
    }
}
