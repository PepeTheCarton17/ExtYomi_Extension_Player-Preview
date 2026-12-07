package eu.kanade.tachiyomi.ui.stats

import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import cafe.adriel.voyager.navigator.tab.TabOptions
import eu.kanade.domain.ui.StandaloneScope
import eu.kanade.presentation.components.TabbedScreen
import eu.kanade.presentation.util.Tab
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.stats.anime.animeStatsTab
import eu.kanade.tachiyomi.ui.stats.manga.mangaStatsTab
import eu.kanade.tachiyomi.ui.stats.novel.novelStatsTab
import kotlinx.collections.immutable.toPersistentList
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

data object StatsTab : Tab {

    override val options: TabOptions
        @Composable
        get() {
            val isSelected = LocalTabNavigator.current.current.key == key
            val image = AnimatedImageVector.animatedVectorResource(R.drawable.anim_updates_enter)
            return TabOptions(
                index = 8u,
                title = stringResource(MR.strings.label_stats),
                icon = rememberAnimatedVectorPainter(image, isSelected),
            )
        }

    @Composable
    override fun Content() {
        val context = LocalContext.current

        // A standalone app only knows one content kind, so it shows a single stats section.
        val tabs = buildList {
            when {
                StandaloneScope.appliesTo(StandaloneScope.KIND_ANIME) -> add(animeStatsTab())
                StandaloneScope.appliesTo(StandaloneScope.KIND_MANGA) -> add(mangaStatsTab())
                StandaloneScope.appliesTo(StandaloneScope.KIND_NOVEL) -> add(novelStatsTab())
                else -> {
                    add(animeStatsTab())
                    add(mangaStatsTab())
                    add(novelStatsTab())
                }
            }
        }.toPersistentList()
        val state = rememberPagerState { tabs.size }

        TabbedScreen(
            titleRes = MR.strings.label_stats,
            tabs = tabs,
            state = state,
        )

        LaunchedEffect(Unit) {
            (context as? MainActivity)?.ready = true
        }
    }
}
