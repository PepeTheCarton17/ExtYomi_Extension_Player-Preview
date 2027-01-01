/*
 * Copyright 2024 Abdallah Mehiz
 * https://github.com/abdallahmehiz/mpvKt
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package eu.kanade.tachiyomi.ui.player

import android.content.Context
import android.os.Build
import android.os.Environment
import android.util.AttributeSet
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.SurfaceHolder
import eu.kanade.tachiyomi.network.NetworkPreferences
import eu.kanade.tachiyomi.ui.player.controls.components.panels.toColorHexString
import eu.kanade.tachiyomi.ui.player.settings.AdvancedPlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.AudioPreferences
import eu.kanade.tachiyomi.ui.player.settings.DecoderPreferences
import eu.kanade.tachiyomi.ui.player.settings.PlayerPreferences
import eu.kanade.tachiyomi.ui.player.settings.SubtitlePreferences
import eu.kanade.tachiyomi.util.system.DeviceCapabilities
import `is`.xyz.mpv.BaseMPVView
import `is`.xyz.mpv.KeyMapping
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVLib
import logcat.LogPriority
import logcat.logcat
import uy.kohesive.injekt.injectLazy
import kotlin.reflect.KProperty

class AniyomiMPVView(context: Context, attributes: AttributeSet) : BaseMPVView(context, attributes) {

    private val playerPreferences: PlayerPreferences by injectLazy()
    private val decoderPreferences: DecoderPreferences by injectLazy()
    private val subtitlePreferences: SubtitlePreferences by injectLazy()
    private val audioPreferences: AudioPreferences by injectLazy()
    private val advancedPreferences: AdvancedPlayerPreferences by injectLazy()
    private val networkPreferences: NetworkPreferences by injectLazy()

    var isExiting = false

    /** Called after a surface is attached to mpv, e.g. to flush a loadfile that waited for it. */
    var onSurfaceAvailable: (() -> Unit)? = null

    private var destroyed = false

    @Volatile
    private var surfaceAttached = false

    val hasSurface: Boolean
        get() = surfaceAttached

    private fun getPropertyInt(property: String): Int? {
        return MPVLib.getPropertyInt(property)
    }

    private fun getPropertyBoolean(property: String): Boolean? {
        return MPVLib.getPropertyBoolean(property)
    }

    private fun getPropertyDouble(property: String): Double? {
        return MPVLib.getPropertyDouble(property)
    }

    private fun getPropertyString(property: String): String? {
        return MPVLib.getPropertyString(property)
    }

    val duration: Int?
        get() = getPropertyInt("duration")

    var timePos: Int?
        get() = getPropertyInt("time-pos")
        set(position) = MPVLib.setPropertyInt("time-pos", position!!)

    var paused: Boolean?
        get() = getPropertyBoolean("pause")
        set(paused) = MPVLib.setPropertyBoolean("pause", paused!!)

    val hwdecActive: String
        get() = getPropertyString("hwdec-current") ?: "no"

    val videoH: Int?
        get() = getPropertyInt("video-params/h")

    /**
     * Returns the video aspect ratio. Rotation is taken into account.
     */
    fun getVideoOutAspect(): Double? {
        return getPropertyDouble("video-params/aspect")?.let {
            if (it < 0.001) return 0.0
            if ((getPropertyInt("video-params/rotate") ?: 0) % 180 == 90) 1.0 / it else it
        }
    }

    inner class TrackDelegate(private val name: String) {
        operator fun getValue(thisRef: Any?, property: KProperty<*>): Int {
            val v = getPropertyString(name)
            // we can get null here for "no" or other invalid value
            return v?.toIntOrNull() ?: -1
        }
        operator fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) {
            if (value == -1) {
                MPVLib.setPropertyString(name, "no")
            } else {
                MPVLib.setPropertyInt(name, value)
            }
        }
    }

    var sid: Int by TrackDelegate("sid")
    var secondarySid: Int by TrackDelegate("secondary-sid")
    var aid: Int by TrackDelegate("aid")

    fun initOptions(vo: String) {
        val isWsa = DeviceCapabilities.isWindowsSubsystemForAndroid
        if (isWsa && !decoderPreferences.wsaPlayerDefaultsApplied().get()) {
            // WSA's H.264 decoder cannot expose a DynamicANWBuffer to mpv. GPU-next renders well on
            // its virtual GPU, but hardware decoding has to stay off. Apply once so the user sees
            // (and can still change) these values in player settings.
            decoderPreferences.gpuNext().set(true)
            decoderPreferences.tryHWDecoding().set(false)
            decoderPreferences.wsaPlayerDefaultsApplied().set(true)
            logcat(LogPriority.INFO) { "WSA detected: enabling GPU-next and disabling hardware decoding" }
        }

        setVo(if (decoderPreferences.gpuNext().get()) "gpu-next" else "gpu")
        MPVLib.setOptionString("profile", "fast")
        MPVLib.setOptionString(
            "hwdec",
            when {
                isWsa -> Decoder.SW.value
                decoderPreferences.tryHWDecoding().get() -> "auto"
                else -> "no"
            },
        )
        when (decoderPreferences.videoDebanding().get()) {
            Debanding.None -> {}
            Debanding.CPU -> MPVLib.setOptionString("vf", "gradfun=radius=12")
            Debanding.GPU -> MPVLib.setOptionString("deband", "yes")
        }

        if (decoderPreferences.useYUV420P().get()) {
            MPVLib.setOptionString("vf", "format=yuv420p")
        }
        if (decoderPreferences.reduceTearing().get()) {
            // Sync the video clock to the display's refresh rate and interpolate frames to it.
            // This is the strongest mpv-level lever against tearing/judder; oversample keeps the
            // interpolation cheap enough for mobile GPUs. May not fully remove tearing on every ROM.
            MPVLib.setOptionString("video-sync", "display-resample")
            MPVLib.setOptionString("interpolation", "yes")
            MPVLib.setOptionString("tscale", "oversample")
        }
        MPVLib.setOptionString("msg-level", "all=" + if (networkPreferences.verboseLogging().get()) "v" else "warn")

        MPVLib.setOptionString("ytdl", "no")
        MPVLib.setOptionString("tls-verify", "yes")
        MPVLib.setOptionString("tls-ca-file", "${context.filesDir.path}/${PlayerActivity.MPV_DIR}/cacert.pem")

        // Limit demuxer cache since the defaults are too high for mobile devices
        val cacheMegs = playerPreferences.playerBufferMegabytes().get().takeIf { it > 0 }
            ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) 64 else 32
        MPVLib.setOptionString("demuxer-max-bytes", "${cacheMegs * 1024 * 1024}")
        MPVLib.setOptionString("demuxer-max-back-bytes", "${cacheMegs * 1024 * 1024}")

        // A connection that drops in the middle of an HLS segment otherwise loses the rest of it.
        // mpv passes demuxer-lavf-o to segment requests, so the segment resumes with a Range request.
        MPVLib.setOptionString("network-timeout", "60")
        MPVLib.setOptionString(
            "demuxer-lavf-o",
            if (playerPreferences.retryFailedVideoParts().get()) {
                "reconnect=1,reconnect_on_network_error=1,reconnect_on_http_error=5xx," +
                    "reconnect_delay_max=15,seg_max_retry=10"
            } else {
                "reconnect=1,reconnect_on_network_error=1,reconnect_delay_max=5"
            },
        )

        // By default ffmpeg analyzes up to 5 MB or 5 seconds before playing, which downloads the
        // first segments of an HLS stream even when playback resumes much later.
        if (playerPreferences.fastVideoStart().get()) {
            MPVLib.setOptionString("demuxer-lavf-probesize", "$FAST_START_PROBE_BYTES")
            MPVLib.setOptionString("demuxer-lavf-analyzeduration", "$FAST_START_ANALYZE_SECONDS")
        }
        //
        val screenshotDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
        screenshotDir.mkdirs()
        MPVLib.setOptionString("screenshot-directory", screenshotDir.path)

        VideoFilters.entries.forEach {
            MPVLib.setOptionString(it.mpvProperty, it.preference(decoderPreferences).get().toString())
        }

        MPVLib.setOptionString("speed", playerPreferences.playerSpeed().get().toString())
        // workaround for <https://github.com/mpv-player/mpv/issues/14651>
        MPVLib.setOptionString("vd-lavc-film-grain", "cpu")

        setupSubtitlesOptions()
        setupAudioOptions()
    }

    /**
     * Creates the mpv instance for this surface. Replaces the old BaseMPVView.initialize from the
     * static library: options are set before nativeInit, properties after it.
     */
    fun initialize(configDir: String, cacheDir: String, logLvl: String) {
        destroyed = false
        surfaceAttached = false
        val instance = MPV(context.applicationContext) { mpv ->
            this.mpv = mpv
            MPVLib.attach(mpv)
            mpv.setOptionString("config", "yes")
            mpv.setOptionString("config-dir", configDir)
            mpv.setOptionString("gpu-shader-cache-dir", cacheDir)
            mpv.setOptionString("icc-cache-dir", cacheDir)
            initOptions("gpu")
        }
        // The library constructor sets --idle=once. With that mode mpv's playback loop exits
        // after the first file ends or fails to open, and every later loadfile (quality change,
        // failover, next episode) is accepted but never played. Keep the loop alive for the
        // whole session; the player owns one libmpv instance across all videos.
        instance.setOptionString("idle", "yes")
        instance.setOptionString("force-window", "no")
        instance.setPropertyBoolean("pause", true)
        instance.setPropertyBoolean("keep-open", true)
        instance.setPropertyBoolean("input-default-bindings", true)
        postInitOptions()
        observeProperties()
        // The view may already have a valid surface (hero reused after the player closed).
        if (!surfaceAttached && holder.surface?.isValid == true) {
            surfaceCreated(holder)
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (destroyed || surfaceAttached) return
        super.surfaceCreated(holder)
        surfaceAttached = mpv?.isInitialized == true
        if (surfaceAttached) onSurfaceAvailable?.invoke()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        // After destroy the JNI context is null; BaseMPVView.surfaceChanged would abort the process.
        if (destroyed || mpv?.isInitialized != true) return
        super.surfaceChanged(holder, format, width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (destroyed) {
            surfaceAttached = false
            return
        }
        super.surfaceDestroyed(holder)
        surfaceAttached = false
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        onSurfaceAvailable = null
        val instance = mpv ?: return
        MPVLib.detach(instance)
        instance.detachSurface()
        instance.close()
        surfaceAttached = false
    }

    fun observeProperties() {
        for ((name, format) in observedProps) MPVLib.observeProperty(name, format)
    }

    fun postInitOptions() {
        MPVLib.setPropertyBoolean("keep-open", true)
        MPVLib.setPropertyBoolean("input-default-bindings", true)
        advancedPreferences.playerStatisticsPage().get().let {
            if (it != 0) {
                MPVLib.command(arrayOf("script-binding", "stats/display-stats-toggle"))
                MPVLib.command(arrayOf("script-binding", "stats/display-page-$it"))
            }
        }
    }

    fun onKey(event: KeyEvent): Boolean {
        if ((event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) ||
            KeyEvent.isModifierKey(event.keyCode)
        ) {
            return false
        }

        var mapped = KeyMapping[event.keyCode]
        if (mapped == null) {
            // Fallback to produced glyph
            if (!event.isPrintingKey) {
                if (event.repeatCount == 0) {
                    logcat(LogPriority.DEBUG) { "Unmapped non-printable key ${event.keyCode}" }
                }
                return false
            }

            val ch = event.unicodeChar
            if (ch.and(KeyCharacterMap.COMBINING_ACCENT) != 0) {
                return false // dead key
            }
            mapped = ch.toChar().toString()
        }

        if (event.repeatCount > 0) {
            return true // eat event but ignore it, mpv has its own key repeat
        }

        val mod: MutableList<String> = mutableListOf()
        event.isShiftPressed && mod.add("shift")
        event.isCtrlPressed && mod.add("ctrl")
        event.isAltPressed && mod.add("alt")
        event.isMetaPressed && mod.add("meta")

        val action = if (event.action == KeyEvent.ACTION_DOWN) "keydown" else "keyup"
        mod.add(mapped)
        MPVLib.command(arrayOf(action, mod.joinToString("+")))

        return true
    }

    private val observedProps = mapOf(
        "chapter" to MPVLib.mpvFormat.MPV_FORMAT_INT64,
        "chapter-list" to MPVLib.mpvFormat.MPV_FORMAT_NONE,
        "track-list" to MPVLib.mpvFormat.MPV_FORMAT_NONE,

        "time-pos" to MPVLib.mpvFormat.MPV_FORMAT_INT64,
        "demuxer-cache-time" to MPVLib.mpvFormat.MPV_FORMAT_INT64,
        "duration" to MPVLib.mpvFormat.MPV_FORMAT_INT64,
        "volume" to MPVLib.mpvFormat.MPV_FORMAT_INT64,
        "volume-max" to MPVLib.mpvFormat.MPV_FORMAT_INT64,

        "sid" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "secondary-sid" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "aid" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "sub-text" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "sub-start" to MPVLib.mpvFormat.MPV_FORMAT_DOUBLE,
        "sub-end" to MPVLib.mpvFormat.MPV_FORMAT_DOUBLE,

        "speed" to MPVLib.mpvFormat.MPV_FORMAT_DOUBLE,
        "video-params/aspect" to MPVLib.mpvFormat.MPV_FORMAT_DOUBLE,

        "hwdec-current" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "hwdec" to MPVLib.mpvFormat.MPV_FORMAT_STRING,

        "pause" to MPVLib.mpvFormat.MPV_FORMAT_FLAG,
        "paused-for-cache" to MPVLib.mpvFormat.MPV_FORMAT_FLAG,
        "seeking" to MPVLib.mpvFormat.MPV_FORMAT_FLAG,
        "eof-reached" to MPVLib.mpvFormat.MPV_FORMAT_FLAG,

        "user-data/aniyomi/show_text" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/toggle_ui" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/show_panel" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/software_keyboard" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/set_button_title" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/reset_button_title" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/toggle_button" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/switch_episode" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/pause" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/seek_by" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/seek_to" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/seek_by_with_text" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/seek_to_with_text" to MPVLib.mpvFormat.MPV_FORMAT_STRING,
        "user-data/aniyomi/launch_int_picker" to MPVLib.mpvFormat.MPV_FORMAT_STRING,

        "user-data/current-anime/intro-length" to MPVLib.mpvFormat.MPV_FORMAT_INT64,
    )

    private fun setupAudioOptions() {
        MPVLib.setOptionString("alang", audioPreferences.preferredAudioLanguages().get())
        MPVLib.setOptionString("audio-delay", (audioPreferences.audioDelay().get() / 1000.0).toString())
        MPVLib.setOptionString("audio-pitch-correction", audioPreferences.enablePitchCorrection().get().toString())
        MPVLib.setOptionString("volume-max", (audioPreferences.volumeBoostCap().get() + 100).toString())
    }

    private fun setupSubtitlesOptions() {
        MPVLib.setOptionString("sub-delay", (subtitlePreferences.subtitlesDelay().get() / 1000.0).toString())
        MPVLib.setOptionString("sub-speed", subtitlePreferences.subtitlesSpeed().get().toString())
        MPVLib.setOptionString(
            "secondary-sub-delay",
            (subtitlePreferences.subtitlesSecondaryDelay().get() / 1000.0).toString(),
        )

        MPVLib.setOptionString("sub-font", subtitlePreferences.subtitleFont().get())
        if (subtitlePreferences.overrideSubsASS().get()) {
            MPVLib.setOptionString("sub-ass-override", "force")
            MPVLib.setOptionString("sub-ass-justify", "yes")
        }
        MPVLib.setOptionString("sub-font-size", subtitlePreferences.subtitleFontSize().get().toString())
        MPVLib.setOptionString("sub-bold", if (subtitlePreferences.boldSubtitles().get()) "yes" else "no")
        MPVLib.setOptionString("sub-italic", if (subtitlePreferences.italicSubtitles().get()) "yes" else "no")
        MPVLib.setOptionString("sub-justify", subtitlePreferences.subtitleJustification().get().value)
        MPVLib.setOptionString("sub-color", subtitlePreferences.textColorSubtitles().get().toColorHexString())
        MPVLib.setOptionString(
            "sub-back-color",
            subtitlePreferences.backgroundColorSubtitles().get().toColorHexString(),
        )
        MPVLib.setOptionString("sub-border-color", subtitlePreferences.borderColorSubtitles().get().toColorHexString())
        MPVLib.setOptionString("sub-border-size", subtitlePreferences.subtitleBorderSize().get().toString())
        MPVLib.setOptionString("sub-border-style", subtitlePreferences.borderStyleSubtitles().get().value)
        MPVLib.setOptionString("sub-shadow-offset", subtitlePreferences.shadowOffsetSubtitles().get().toString())
        MPVLib.setOptionString("sub-pos", subtitlePreferences.subtitlePos().get().toString())
        MPVLib.setOptionString("sub-scale", subtitlePreferences.subtitleFontScale().get().toString())
    }
}

private const val FAST_START_PROBE_BYTES = 2 * 1024 * 1024
private const val FAST_START_ANALYZE_SECONDS = 2
