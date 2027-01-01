package eu.kanade.tachiyomi.ui.watchparty

import androidx.compose.runtime.Composable
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.entries.anime.AnimeScreen
import eu.kanade.tachiyomi.ui.watchparty.room.ChooseTitleForRoom
import eu.kanade.tachiyomi.ui.watchparty.servers.WatchPartyServersScreen
import eu.kanade.tachiyomi.ui.watchparty.settings.WatchPartySettingsScreen

/** Voyager entry point for the watch party lobby and room. */
class WatchPartyRouteScreen : Screen() {
    @Composable
    override fun Content() {
        WatchPartyScreen()
    }
}

/** Voyager entry point for the watch party preferences. */
class WatchPartySettingsRouteScreen : Screen() {
    @Composable
    override fun Content() {
        WatchPartySettingsScreen()
    }
}

/** Voyager entry point for the watch party server list. */
class WatchPartyServersRouteScreen : Screen() {
    @Composable
    override fun Content() {
        WatchPartyServersScreen()
    }
}

/**
 * The page of an anime opened from a room. Wraps [AnimeScreen] so that a guest looking for the title
 * the room watches still gets the bar to choose it.
 */
class WatchPartyAnimeRouteScreen(
    private val animeId: Long,
    private val fromSource: Boolean = false,
) : Screen() {
    @Composable
    override fun Content() {
        ChooseTitleForRoom(animeId) {
            AnimeScreen(animeId, fromSource).Content()
        }
    }
}
