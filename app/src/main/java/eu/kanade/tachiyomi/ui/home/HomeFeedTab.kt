package eu.kanade.tachiyomi.ui.home

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import cafe.adriel.voyager.navigator.tab.TabOptions
import eu.kanade.presentation.util.Tab
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Global Animetail-style Home feed for the generator app. */
data object HomeFeedTab : Tab {

    internal val feedSettingsRequested = mutableStateOf(false)
    internal val feedSearchQuery = mutableStateOf<String?>(null)
    internal val feedSearchExtensions = mutableStateOf(false)

    // Increments on every explicit Search so the source search re-runs even when the query did not
    // change (e.g. the user just pinned/unpinned extensions and pressed Search again).
    internal val feedSearchNonce = mutableStateOf(0)

    override val options: TabOptions
        @Composable
        get() {
            val isSelected = LocalTabNavigator.current.current.key == key
            return TabOptions(
                index = 0u,
                title = stringResource(MR.strings.label_home),
                icon = rememberVectorPainter(Icons.Outlined.Home),
            )
        }

    override suspend fun onReselect(navigator: Navigator) {
        // Re-tapping the selected Home opens its in-place search, like Explore does. The feed
        // settings stay one tap away on the toolbar's tune icon.
        if (feedSearchQuery.value == null) {
            feedSearchQuery.value = ""
        }
    }

    @Composable
    override fun Content() {
        HomeFeedTabContent(
            isExplore = false,
            searchQuery = feedSearchQuery.value,
            onSearchQueryChange = { feedSearchQuery.value = it },
            searchExtensions = feedSearchExtensions.value,
            onSearchExtensionsChange = {
                feedSearchExtensions.value = it
                if (it) feedSearchNonce.value++
            },
            searchNonce = feedSearchNonce.value,
        )
    }
}

/**
 * The same feed can be the Home tab or the first Explore tab. Explore already has its own
 * "Inicio" tab label, so the sheet must not repeat it there.
 */
@Composable
fun HomeFeedTabContent(
    isExplore: Boolean,
    searchQuery: String?,
    onSearchQueryChange: (String?) -> Unit,
    searchExtensions: Boolean,
    onSearchExtensionsChange: (Boolean) -> Unit,
    searchNonce: Int,
) {
    val screenModel = HomeFeedTab.rememberScreenModel("home-feed") { StandaloneFeedScreenModel() }
    UrlPlaybackOverlay {
        StandaloneHomeFeedScreen(
            screen = HomeFeedTab,
            screenModel = screenModel,
            requestSettings = HomeFeedTab.feedSettingsRequested.value,
            onSettingsHandled = { HomeFeedTab.feedSettingsRequested.value = false },
            isExplore = isExplore,
            searchQuery = searchQuery,
            onSearchQueryChange = onSearchQueryChange,
            searchExtensions = searchExtensions,
            onSearchExtensionsChange = onSearchExtensionsChange,
            searchNonce = searchNonce,
        )
    }
}
