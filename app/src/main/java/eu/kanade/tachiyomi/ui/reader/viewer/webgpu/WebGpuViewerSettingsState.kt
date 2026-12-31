package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import eu.kanade.tachiyomi.ui.reader.setting.GeneralSettings
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.viewer.LongStripSettings
import eu.kanade.tachiyomi.ui.reader.viewer.PagedSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import tachiyomi.core.common.preference.Preference

/**
 * The settings a WebGPU viewer reads from preferences, kept current as any preference they're
 * made of changes.
 */
internal class WebGpuViewerSettingsState(
    private val preferences: ReaderPreferences,
    private val scope: CoroutineScope,
) {

    val general = settings(
        preferences.readerTheme(),
        preferences.keepScreenOn(),
        preferences.grayscale(),
        preferences.invertedColors(),
        preferences.fullscreen(),
        preferences.cutoutShort(),
        preferences.readWithLongTap(),
        preferences.pageTransitions(),
        preferences.doubleTapAnimSpeed(),
        preferences.readWithVolumeKeys(),
        preferences.readWithVolumeKeysInverted(),
        preferences.alwaysShowChapterTransition(),
        preferences.showNavigationOverlayOnStart(),
    ) {
        GeneralSettings(
            theme = ReaderPreferences.ReaderTheme.fromValue(readerTheme().get()),
            keepScreenOn = keepScreenOn().get(),
            grayscale = grayscale().get(),
            invertedColors = invertedColors().get(),
            fullscreen = fullscreen().get(),
            drawUnderCutout = cutoutShort().get(),
            longTapEnabled = readWithLongTap().get(),
            usePageTransitions = pageTransitions().get(),
            doubleTapAnimDuration = doubleTapAnimSpeed().get(),
            volumeKeysEnabled = readWithVolumeKeys().get(),
            volumeKeysInverted = readWithVolumeKeysInverted().get(),
            alwaysShowChapterTransition = alwaysShowChapterTransition().get(),
            navigationOverlayOnStart = showNavigationOverlayOnStart().get(),
        )
    }

    val paged = settings(
        preferences.imageScaleType(),
        preferences.zoomStart(),
        preferences.cropBorders(),
        preferences.landscapeZoom(),
        preferences.navigateToPan(),
    ) {
        PagedSettings(
            page = PagedSettings.Page(
                imageScaleType = ReaderPreferences.ScaleType.fromValue(imageScaleType().get()),
                zoomStart = ReaderPreferences.ZoomStartType.fromValue(zoomStart().get()),
                cropBorders = cropBorders().get(),
                landscapeZoom = landscapeZoom().get(),
            ),
            navigateToPan = navigateToPan().get(),
        )
    }

    val longStrip = settings(
        preferences.cropBordersWebtoon(),
        preferences.webtoonDisableZoomOut(),
    ) {
        LongStripSettings(
            cropBorders = cropBordersWebtoon().get(),
            zoomOutDisabled = webtoonDisableZoomOut().get(),
        )
    }

    val webgpuPaged = settings(
        preferences.dualPageView(),
        preferences.transitionAnimation(),
        preferences.transitionAnimationDual(),
        preferences.cutoutMode(),
        preferences.cutoutModeDual(),
        preferences.disableDoubleTapGestures(),
        preferences.imageFilters(),
        preferences.tileFilters(),
        preferences.upscaler(),
        preferences.downscaler(),
        preferences.fastRenderingOnly(),
        preferences.holdUntilFinal(),
        preferences.cropInsteadOfZoom(),
    ) {
        WebGpuPagedSettings(
            page = WebGpuPagedSettings.Page(
                dualPageView = dualPageView().get(),
                transitionAnimation = transitionAnimation().get(),
                transitionAnimationDual = transitionAnimationDual().get(),
                cutoutMode = cutoutMode().get(),
                cutoutModeDual = cutoutModeDual().get(),
                cropInsteadOfZoom = cropInsteadOfZoom().get(),
            ),
            common = WebGpuSettings(
                doubleTapGesturesDisabled = disableDoubleTapGestures().get(),
                fastRenderingOnly = fastRenderingOnly().get(),
                holdUntilFinal = holdUntilFinal().get(),
                imageFilters = imageFilters().get(),
                tileFilters = tileFilters().get(),
                upscaler = upscaler().get().firstOrNull(),
                downscaler = downscaler().get().firstOrNull(),
            ),
        )
    }

    val webgpuLongStrip = settings(
        preferences.continuousMinWidth(),
        preferences.continuousGap(),
        preferences.disableDoubleTapGestures(),
        preferences.imageFilters(),
        preferences.tileFilters(),
        preferences.upscaler(),
        preferences.downscaler(),
        preferences.fastRenderingOnly(),
        preferences.holdUntilFinal(),
    ) {
        WebGpuLongStripSettings(
            page = WebGpuLongStripSettings.Page(
                continuousMinWidth = continuousMinWidth().get(),
                continuousGap = continuousGap().get(),
            ),
            common = WebGpuSettings(
                doubleTapGesturesDisabled = disableDoubleTapGestures().get(),
                fastRenderingOnly = fastRenderingOnly().get(),
                holdUntilFinal = holdUntilFinal().get(),
                imageFilters = imageFilters().get(),
                tileFilters = tileFilters().get(),
                upscaler = upscaler().get().firstOrNull(),
                downscaler = downscaler().get().firstOrNull(),
            ),
        )
    }

    private fun <T> settings(vararg sources: Preference<*>, read: ReaderPreferences.() -> T): StateFlow<T> {
        return sources.map { it.changes() }
            .merge()
            .map { preferences.read() }
            .stateIn(scope, SharingStarted.Eagerly, preferences.read())
    }
}
