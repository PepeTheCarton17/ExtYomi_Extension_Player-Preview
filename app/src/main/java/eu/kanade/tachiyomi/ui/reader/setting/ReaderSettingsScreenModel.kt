package eu.kanade.tachiyomi.ui.reader.setting

import cafe.adriel.voyager.core.model.ScreenModel
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.entries.manga.model.readingMode
import eu.kanade.domain.entries.manga.model.webtoonVerdict
import eu.kanade.presentation.util.ioCoroutineScope
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class ReaderSettingsScreenModel(
    readerState: StateFlow<ReaderViewModel.State>,
    val hasDisplayCutout: Boolean,
    val onChangeReadingMode: (ReadingMode) -> Unit,
    val onChangeOrientation: (ReaderOrientation) -> Unit,
    val preferences: ReaderPreferences = Injekt.get(),
    private val basePreferences: BasePreferences = Injekt.get(),
) : ScreenModel {

    val viewerFlow = readerState
        .map { it.viewer }
        .distinctUntilChanged()
        .stateIn(ioCoroutineScope, SharingStarted.Lazily, null)

    val mangaFlow = readerState
        .map { it.manga }
        .distinctUntilChanged()
        .stateIn(ioCoroutineScope, SharingStarted.Lazily, null)

    val isHighQualityRenderer = basePreferences.highQualityRenderer().changes()
        .stateIn(
            ioCoroutineScope,
            SharingStarted.Lazily,
            basePreferences.highQualityRenderer().get(),
        )

    val readingMode = combine(
        mangaFlow,
        preferences.defaultReadingMode().changes(),
        preferences.detectWebtoons().changes(),
    ) { manga, default, detectWebtoons ->
        WebtoonDetection.resolveReadingMode(
            seriesMode = ReadingMode.fromPreference(manga?.readingMode?.toInt()),
            appDefault = ReadingMode.fromPreference(default),
            detectEnabled = detectWebtoons,
            verdict = manga?.webtoonVerdict ?: WebtoonVerdict.UNDECIDED,
        )
    }
        .stateIn(
            ioCoroutineScope,
            SharingStarted.Lazily,
            WebtoonDetection.resolveReadingMode(
                seriesMode = ReadingMode.fromPreference(readerState.value.manga?.readingMode?.toInt()),
                appDefault = ReadingMode.fromPreference(preferences.defaultReadingMode().get()),
                detectEnabled = preferences.detectWebtoons().get(),
                verdict = readerState.value.manga?.webtoonVerdict ?: WebtoonVerdict.UNDECIDED,
            ),
        )
}
