package eu.kanade.tachiyomi.ui.reader.setting

import android.os.Build
import androidx.compose.ui.graphics.BlendMode
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.WebGpuShader
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.WebGpuShaders
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.i18n.MR

class ReaderPreferences(
    private val preferenceStore: PreferenceStore,
) {

    // region General

    fun pageTransitions() = preferenceStore.getBoolean("pref_enable_transitions_key", true)

    fun flashOnPageChange() = preferenceStore.getBoolean("pref_reader_flash", false)

    fun flashDurationMillis() = preferenceStore.getInt("pref_reader_flash_duration", MILLI_CONVERSION)

    fun flashPageInterval() = preferenceStore.getInt("pref_reader_flash_interval", 1)

    fun flashColor() = preferenceStore.getEnum("pref_reader_flash_mode", FlashColor.BLACK)

    fun doubleTapAnimSpeed() = preferenceStore.getInt("pref_double_tap_anim_speed", 500)

    fun showPageNumber() = preferenceStore.getBoolean("pref_show_page_number_key", true)

    fun showReadingMode() = preferenceStore.getBoolean("pref_show_reading_mode", true)

    fun fullscreen() = preferenceStore.getBoolean("fullscreen", true)

    fun cutoutShort() = preferenceStore.getBoolean("cutout_short", true)

    fun keepScreenOn() = preferenceStore.getBoolean("pref_keep_screen_on_key", true)

    fun defaultReadingMode() = preferenceStore.getInt(
        "pref_default_reading_mode_key",
        ReadingMode.RIGHT_TO_LEFT.flagValue,
    )

    fun detectWebtoons() = preferenceStore.getBoolean("pref_detect_webtoons", true)

    fun defaultOrientationType() = preferenceStore.getInt(
        "pref_default_orientation_type_key",
        ReaderOrientation.FREE.flagValue,
    )

    fun webtoonDoubleTapZoomEnabled() = preferenceStore.getBoolean(
        "pref_enable_double_tap_zoom_webtoon",
        true,
    )

    fun imageScaleType() = preferenceStore.getInt("pref_image_scale_type_key", 1)

    fun zoomStart() = preferenceStore.getInt("pref_zoom_start_key", 1)

    fun readerTheme() = preferenceStore.getInt("pref_reader_theme_key", 1)

    fun alwaysShowChapterTransition() = preferenceStore.getBoolean(
        "always_show_chapter_transition",
        true,
    )

    fun preserveReadingPosition() = preferenceStore.getBoolean(
        "pref_preserve_reading_position",
        false,
    )

    fun cropBorders() = preferenceStore.getBoolean("crop_borders", false)

    fun navigateToPan() = preferenceStore.getBoolean("navigate_pan", true)

    fun landscapeZoom() = preferenceStore.getBoolean("landscape_zoom", true)

    fun cropBordersWebtoon() = preferenceStore.getBoolean("crop_borders_webtoon", false)

    fun webtoonSidePadding() = preferenceStore.getInt("webtoon_side_padding", WEBTOON_PADDING_MIN)

    // Auto-scroll speed level (1..10) for the webtoon reader; higher = faster.
    fun webtoonAutoScrollSpeed() = preferenceStore.getInt("webtoon_auto_scroll_speed", 3)

    // Text (novel) reader typography.
    // Text size, as a percentage. 100 = default WebView text size.
    fun novelTextScale() = preferenceStore.getInt("pref_novel_text_scale", 100)

    // Font family index: 0 = serif, 1 = sans-serif, 2 = monospace.
    fun novelFontFamily() = preferenceStore.getInt("pref_novel_font_family", 0)

    // Selected font id. Built-ins are "serif"/"sans"/"mono"; other ids are fonts imported by the
    // user or downloaded from Google Fonts. Kept separate from the legacy index above.
    fun novelFontId() = preferenceStore.getString("pref_novel_font_id", "")

    // Background and text colours of the novel viewer, as ARGB longs. 0 means "follow the reader
    // theme", so the stock behaviour is unchanged until the user picks a colour.
    fun novelBackgroundColor() = preferenceStore.getLong("pref_novel_background_color", 0L)

    fun novelTextColor() = preferenceStore.getLong("pref_novel_text_color", 0L)

    // Recently used and pinned colours, as comma-separated ARGB longs.
    fun novelColorHistory() = preferenceStore.getString("pref_novel_color_history", "")

    fun novelPinnedColors() = preferenceStore.getString("pref_novel_pinned_colors", "")

    // On-device translation target language (BCP-47/ML Kit code) and whether it is on.
    fun novelTranslationLanguage() = preferenceStore.getString("pref_novel_translation_language", "")

    fun novelTranslationEnabled() = preferenceStore.getBoolean("pref_novel_translation_enabled", false)

    // Start translating as soon as a novel is opened. Global default; a series can override it.
    fun novelAutoTranslate() = preferenceStore.getBoolean("pref_novel_auto_translate", true)

    // Whether the reader shows the translate action at all.
    fun novelTranslationAvailable() =
        preferenceStore.getBoolean("pref_novel_translation_available", true)

    // Per-series overrides. Explicit members win over the global default.
    fun novelAutoTranslateSeries() =
        preferenceStore.getStringSet("pref_novel_auto_translate_series", emptySet())

    fun novelAutoTranslateDisabledSeries() =
        preferenceStore.getStringSet("pref_novel_auto_translate_disabled_series", emptySet())

    fun isAutoTranslateEnabled(seriesKey: String): Boolean = when {
        seriesKey in novelAutoTranslateDisabledSeries().get() -> false
        seriesKey in novelAutoTranslateSeries().get() -> true
        else -> novelAutoTranslate().get()
    }

    fun novelTranslationLanguageFor(mangaId: Long) =
        novelTranslationLanguageForKey(mangaId.toString())

    /**
     * Per-novel translation language. The key is the database id when the novel is persisted, or
     * its relative URL for sources that provide an unbuilt entry (for example a JS plugin result
     * that has not been added to the library yet).
     */
    fun novelTranslationLanguageForKey(key: String) =
        preferenceStore.getString("pref_novel_translation_language_$key", "")

    // Text-to-speech for novels. The module flag mirrors whether the TTS controls are set up; the
    // rest is the playback configuration and the per-chapter reading position used to resume.
    fun novelTtsModuleInstalled() = preferenceStore.getBoolean("pref_novel_tts_module_installed", false)

    fun novelTtsEnabled() = preferenceStore.getBoolean("pref_novel_tts_enabled", false)

    fun novelTtsEngine() = preferenceStore.getString("pref_novel_tts_engine", "")

    fun novelTtsVoice() = preferenceStore.getString("pref_novel_tts_voice", "")

    fun novelTtsLanguage() = preferenceStore.getString("pref_novel_tts_language", "auto")

    fun novelTtsSpeed() = preferenceStore.getFloat("pref_novel_tts_speed", 1.0f)

    fun novelTtsPitch() = preferenceStore.getFloat("pref_novel_tts_pitch", 1.0f)

    fun novelTtsAutoNextChapter() = preferenceStore.getBoolean("pref_novel_tts_auto_next_chapter", true)

    fun novelTtsHighlight() = preferenceStore.getBoolean("pref_novel_tts_highlight", true)

    fun novelTtsResume() = preferenceStore.getBoolean("pref_novel_tts_resume", true)

    fun novelTtsBackgroundPlayback() = preferenceStore.getBoolean("pref_novel_tts_background", false)

    /**
     * Last spoken position in a chapter, encoded as `"pageIndex:paragraphIndex"`. Empty when the
     * chapter has never been read aloud. Stored in the preference store so it is backed up with it.
     */
    fun novelTtsProgress(chapterKey: String) = preferenceStore.getString("pref_novel_tts_progress_$chapterKey", "")

    // Line height, as a percentage (e.g. 170 = line-height 1.7).
    fun novelLineHeight() = preferenceStore.getInt("pref_novel_line_height", 170)

    // Horizontal page margin, in dp.
    fun novelMargin() = preferenceStore.getInt("pref_novel_margin", 20)

    // Whether the body text is justified (true) or start-aligned (false).
    fun novelJustify() = preferenceStore.getBoolean("pref_novel_justify", false)

    fun readerHideThreshold() = preferenceStore.getEnum("reader_hide_threshold", ReaderHideThreshold.LOW)

    fun folderPerManga() = preferenceStore.getBoolean("create_folder_per_manga", false)

    fun skipRead() = preferenceStore.getBoolean("skip_read", false)

    fun skipFiltered() = preferenceStore.getBoolean("skip_filtered", true)

    fun skipDupe() = preferenceStore.getBoolean("skip_dupe", false)

    fun webtoonDisableZoomOut() = preferenceStore.getBoolean("webtoon_disable_zoom_out", false)

    // endregion

    // region WebGpu

    fun transitionAnimation() = preferenceStore.getEnum("webgpu_transition_animation", TransitionAnimation.BASIC)

    fun transitionAnimationDual() = preferenceStore.getEnum(
        "webgpu_dual_transition_animation",
        TransitionAnimation.BASIC,
    )

    fun cutoutMode() = preferenceStore.getEnum("webgpu_cutout_mode", CutoutMode.AVOID)

    fun cutoutModeDual() = preferenceStore.getEnum("webgpu_dual_cutout_mode", CutoutMode.IGNORE)

    fun continuousMinWidth() = preferenceStore.getInt("webgpu_continuous_minwidth", 100)

    fun continuousGap() = preferenceStore.getInt("webgpu_continuous_gap", 10)

    fun fastRenderingOnly() = preferenceStore.getBoolean("webgpu_fast_rendering_only", false)

    fun holdUntilFinal() = preferenceStore.getBoolean("webgpu_hold_until_final", false)

    fun cropInsteadOfZoom() = preferenceStore.getBoolean("webgpu_crop_instead_of_zoom", false)

    fun disableDoubleTapGestures() = preferenceStore.getBoolean("webgpu_disable_double_tap_gestures", false)

    fun dualPageView() = preferenceStore.getEnum("pref_dual_page_view", DualPageView.NEVER)

    /** In run order. */
    fun imageFilters() = preferenceStore.getObject(
        "webgpu_image_filters",
        emptyList<WebGpuShader>(),
        WebGpuShaders::serialize,
        WebGpuShaders::deserialize,
    )

    /** In run order. */
    fun tileFilters() = preferenceStore.getObject(
        "webgpu_tile_filters",
        emptyList<WebGpuShader>(),
        WebGpuShaders::serialize,
        WebGpuShaders::deserialize,
    )

    /** At most one; none for the default. */
    fun upscaler() = preferenceStore.getObject(
        "webgpu_upscaler",
        emptyList<WebGpuShader>(),
        WebGpuShaders::serialize,
        WebGpuShaders::deserialize,
    )

    /** At most one; none for the default. */
    fun downscaler() = preferenceStore.getObject(
        "webgpu_downscaler",
        emptyList<WebGpuShader>(),
        WebGpuShaders::serialize,
        WebGpuShaders::deserialize,
    )

    // endregion

    // region Split two page spread

    fun dualPageSplitPaged() = preferenceStore.getBoolean("pref_dual_page_split", false)

    fun dualPageInvertPaged() = preferenceStore.getBoolean("pref_dual_page_invert", false)

    fun dualPageSplitWebtoon() = preferenceStore.getBoolean("pref_dual_page_split_webtoon", false)

    fun dualPageInvertWebtoon() = preferenceStore.getBoolean("pref_dual_page_invert_webtoon", false)

    fun dualPageRotateToFit() = preferenceStore.getBoolean("pref_dual_page_rotate", false)

    fun dualPageRotateToFitInvert() = preferenceStore.getBoolean(
        "pref_dual_page_rotate_invert",
        false,
    )

    fun dualPageRotateToFitWebtoon() = preferenceStore.getBoolean(
        "pref_dual_page_rotate_webtoon",
        false,
    )

    fun dualPageRotateToFitInvertWebtoon() = preferenceStore.getBoolean(
        "pref_dual_page_rotate_invert_webtoon",
        false,
    )

    // endregion

    // region Color filter

    fun customBrightness() = preferenceStore.getBoolean("pref_custom_brightness_key", false)

    fun customBrightnessValue() = preferenceStore.getInt("custom_brightness_value", 0)

    fun colorFilter() = preferenceStore.getBoolean("pref_color_filter_key", false)

    fun colorFilterValue() = preferenceStore.getInt("color_filter_value", 0)

    fun colorFilterMode() = preferenceStore.getInt("color_filter_mode", 0)

    fun grayscale() = preferenceStore.getBoolean("pref_grayscale", false)

    fun invertedColors() = preferenceStore.getBoolean("pref_inverted_colors", false)

    // endregion

    // region Controls

    fun readWithLongTap() = preferenceStore.getBoolean("reader_long_tap", true)

    fun readWithVolumeKeys() = preferenceStore.getBoolean("reader_volume_keys", false)

    fun readWithVolumeKeysInverted() = preferenceStore.getBoolean(
        "reader_volume_keys_inverted",
        false,
    )

    fun navigationModePager() = preferenceStore.getInt("reader_navigation_mode_pager", 0)

    fun navigationModeWebtoon() = preferenceStore.getInt("reader_navigation_mode_webtoon", 0)

    fun pagerNavInverted() = preferenceStore.getEnum(
        "reader_tapping_inverted",
        TappingInvertMode.NONE,
    )

    fun webtoonNavInverted() = preferenceStore.getEnum(
        "reader_tapping_inverted_webtoon",
        TappingInvertMode.NONE,
    )

    fun showNavigationOverlayNewUser() = preferenceStore.getBoolean(
        "reader_navigation_overlay_new_user",
        true,
    )

    fun showNavigationOverlayOnStart() = preferenceStore.getBoolean(
        "reader_navigation_overlay_on_start",
        false,
    )

    // endregion

    enum class FlashColor {
        BLACK,
        WHITE,
        WHITE_BLACK,
    }

    enum class TappingInvertMode(
        val titleRes: StringResource,
        val shouldInvertHorizontal: Boolean = false,
        val shouldInvertVertical: Boolean = false,
    ) {
        NONE(MR.strings.tapping_inverted_none),
        HORIZONTAL(MR.strings.tapping_inverted_horizontal, shouldInvertHorizontal = true),
        VERTICAL(MR.strings.tapping_inverted_vertical, shouldInvertVertical = true),
        BOTH(
            MR.strings.tapping_inverted_both,
            shouldInvertHorizontal = true,
            shouldInvertVertical = true,
        ),
    }

    enum class ReaderHideThreshold(val threshold: Int) {
        HIGHEST(5),
        HIGH(13),
        LOW(31),
        LOWEST(47),
    }

    /**
     * The [readerTheme] preference, stored as its [value].
     */
    enum class ReaderTheme(val value: Int) {
        WHITE(0),
        BLACK(1),
        GRAY(2),
        AUTOMATIC(3),
        BEIGE(4),
        ;

        companion object {
            fun fromValue(value: Int) = entries.find { it.value == value } ?: BLACK
        }
    }

    /**
     * The [imageScaleType] preference, stored as its [value], which is also the scale type the image view takes.
     */
    enum class ScaleType(val value: Int) {
        FIT_SCREEN(1),
        STRETCH(2),
        FIT_WIDTH(3),
        FIT_HEIGHT(4),
        ORIGINAL_SIZE(5),
        SMART_FIT(6),
        ;

        companion object {
            fun fromValue(value: Int) = entries.find { it.value == value } ?: FIT_SCREEN
        }
    }

    /**
     * The [zoomStart] preference, stored as its [value].
     */
    enum class ZoomStartType(val value: Int) {
        AUTOMATIC(1),
        LEFT(2),
        RIGHT(3),
        CENTER(4),
        ;

        companion object {
            fun fromValue(value: Int) = entries.find { it.value == value } ?: CENTER
        }
    }

    enum class TransitionAnimation(val titleRes: StringResource) {
        BASIC(MR.strings.transition_animation_basic),
        FLIP(MR.strings.transition_animation_flip),
        FLIP_LEFT(MR.strings.transition_animation_flip_left),
        FLIP_RIGHT(MR.strings.transition_animation_flip_right),
        STACK_LEFT(MR.strings.transition_animation_stack_left),
        STACK_RIGHT(MR.strings.transition_animation_stack_right),
        STACK_UP(MR.strings.transition_animation_stack_up),
        STACK_DOWN(MR.strings.transition_animation_stack_down),
        SPHERE(MR.strings.transition_animation_sphere),
        CUBE_INSIDE(MR.strings.transition_animation_cube_inside),
        CUBE_OUTSIDE(MR.strings.transition_animation_cube_outside),
        FADE(MR.strings.transition_animation_fade),
        FADE_WHITE(MR.strings.transition_animation_fade_white),
        NONE(MR.strings.transition_animation_none),
    }

    enum class CutoutMode(val titleRes: StringResource) {
        IGNORE(MR.strings.cutout_mode_ignore),
        AVOID(MR.strings.cutout_mode_avoid),
        SHIFT(MR.strings.cutout_mode_shift),
    }

    enum class DualPageView(val titleRes: StringResource) {
        NEVER(MR.strings.dual_page_view_never),
        ALWAYS(MR.strings.dual_page_view_always),
        WIDE(MR.strings.dual_page_view_wide),
    }

    companion object {
        const val WEBTOON_PADDING_MIN = 0
        const val WEBTOON_PADDING_MAX = 25

        const val MILLI_CONVERSION = 100

        val TapZones = listOf(
            MR.strings.label_default,
            MR.strings.l_nav,
            MR.strings.kindlish_nav,
            MR.strings.edge_nav,
            MR.strings.right_and_left_nav,
            MR.strings.disabled_nav,
        )

        val ImageScaleType = listOf(
            MR.strings.scale_type_fit_screen,
            MR.strings.scale_type_stretch,
            MR.strings.scale_type_fit_width,
            MR.strings.scale_type_fit_height,
            MR.strings.scale_type_original_size,
            MR.strings.scale_type_smart_fit,
        )

        val ImageScaleTypeWebGpuViewer = listOf(
            MR.strings.scale_type_fit_screen,
            MR.strings.scale_type_fit_width,
            MR.strings.scale_type_fit_height,
            MR.strings.scale_type_original_size,
        )

        val ZoomStart = listOf(
            MR.strings.zoom_start_automatic,
            MR.strings.zoom_start_left,
            MR.strings.zoom_start_right,
            MR.strings.zoom_start_center,
        )

        val ColorFilterMode = buildList {
            addAll(
                listOf(
                    MR.strings.label_default to BlendMode.SrcOver,
                    MR.strings.filter_mode_multiply to BlendMode.Modulate,
                    MR.strings.filter_mode_screen to BlendMode.Screen,
                ),
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                addAll(
                    listOf(
                        MR.strings.filter_mode_overlay to BlendMode.Overlay,
                        MR.strings.filter_mode_lighten to BlendMode.Lighten,
                        MR.strings.filter_mode_darken to BlendMode.Darken,
                    ),
                )
            }
        }
    }
}
