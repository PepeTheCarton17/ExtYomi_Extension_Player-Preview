package eu.kanade.tachiyomi.util.devicesync

/**
 * Portable player/reader tastes that can optionally travel when the sender enables "device
 * preferences". They are still opt-in per device because they change habits, but unlike decoder,
 * screen, path, theme or mpv settings they do not depend on the receiving device's hardware.
 *
 * Deliberately excluded (local-only): decoder/HW flags, mpv conf/scripts, audio channel config,
 * external player, orientation/aspect/fullscreen/PiP, brightness/volume, zoom/paddings/novel
 * text size, cutout/reader theme/image scale, download paths/create_folder and WSA defaults.
 */
object DeviceSyncDeviceSettings {

    val KEYS = setOf(
        // Playback speed and preferred audio/subtitle languages.
        "pref_player_speed",
        "pref_audio_lang",
        "pref_subtitle_lang",
        "pref_subtitle_whitelist",
        "pref_subtitle_blacklist",
        // Portable subtitle appearance (font, colours, borders, size, alignment).
        "pref_subtitle_font",
        "pref_subtitles_font_size",
        "pref_sub_scale",
        "pref_sub_border_size",
        "pref_bold_subtitles",
        "pref_italic_subtitles",
        "pref_text_color_subtitles",
        "pref_border_color_subtitles",
        "pref_border_style_subtitles",
        "sub_shadow_offset",
        "pref_background_color_subtitles",
        "pref_sub_justify",
        "pref_override_subtitles_ass",
        // Intro/ending skip taste and lengths (not device codec/screen behaviour).
        "pref_opening_skip_mode",
        "pref_ending_skip_mode",
        "pref_enable_skip_intro",
        "pref_enable_netflixStyle_aniskip",
        "pref_enable_auto_skip_ani_skip",
        "pref_enable_ani_skip",
        "pref_disabled_ani_skip_chapters",
        "pref_waiting_time_aniskip",
        "pref_default_intro_length",
        "pref_skip_length_preference",
        // Default reading mode preference (direction), not reader layout/theme/scale.
        "pref_default_reading_mode_key",
    )
}
