package eu.kanade.tachiyomi.ui.main

import kotlinx.coroutines.channels.Channel

/**
 * In-process navigation requests that must survive a screen pop.
 *
 * The resolver extension is installed from the Extensions tab. Settings and the URL dialog are
 * outside that tab (settings is a root screen), so they cannot use LocalTabNavigator directly.
 * HomeScreen consumes this channel and selects the Browse tab before opening the anime extensions.
 */
object MainNavigation {
    val openAnimeExtensions = Channel<Unit>(Channel.BUFFERED)
}
