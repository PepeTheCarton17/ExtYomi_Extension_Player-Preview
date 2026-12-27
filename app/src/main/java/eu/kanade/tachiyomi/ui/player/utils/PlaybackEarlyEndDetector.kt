package eu.kanade.tachiyomi.ui.player.utils

import kotlin.math.abs

/**
 * Tells a video that really ended from one whose stream broke. When the demuxer hits a broken or
 * truncated stream it reports end of file, and with keep-open mpv then jumps to the last frame by
 * itself: without this the player would save that jump as progress, mark the episode seen and
 * autoplay the next one.
 *
 * Driven by the player: [start] when a video is handed to mpv, [onStartPosition] once its start
 * position is set, [onSeekRequested] for every seek the app asks for, [onPlaybackRestart] and
 * [onPosition] from mpv, and [endedEarly] once mpv reports the end of the file.
 */
class PlaybackEarlyEndDetector(
    private val maxJumpSeconds: Float = 30f,
    private val endMarginSeconds: Float = 60f,
) {

    private var lastPosition: Float? = null
    private var seekRequested = false
    private var jumpedFrom: Float? = null
    private var jumpLanding: Float? = null
    private var seekingToEnd = false

    @Synchronized
    fun start() {
        lastPosition = null
        seekRequested = false
        jumpedFrom = null
        jumpLanding = null
        seekingToEnd = false
    }

    /**
     * The video will start playing from [position]. mpv's events arrive late, so the position read
     * at the first playback restart can already be the jump: the start is the reference until then.
     */
    @Synchronized
    fun onStartPosition(position: Float) {
        lastPosition = position
        seekRequested = false
        jumpedFrom = null
        jumpLanding = null
        seekingToEnd = false
    }

    /**
     * The app asked mpv to seek, so the next position change is expected. When [target] and the
     * real [duration] are known and the seek goes to the end, an EOF right after it is expected
     * and must not be reported as a broken stream.
     */
    @Synchronized
    fun onSeekRequested(target: Float? = null, duration: Float? = null) {
        seekRequested = true
        seekingToEnd = target != null &&
            duration != null &&
            duration > 0f &&
            target >= duration - endMarginSeconds
        // A false unasked jump must not poison every later seek: the user may have dragged the
        // seekbar before the request was registered.
        jumpedFrom = null
        jumpLanding = null
    }

    /** mpv is ready to play from [position], after loading the file or a seek. */
    @Synchronized
    fun onPlaybackRestart(position: Float, duration: Float? = null) {
        if (rejectJumpLanding(position)) return
        if (isUnaskedJump(position, duration)) {
            if (jumpedFrom == null) {
                jumpedFrom = lastPosition
                jumpLanding = position
            }
            return
        }
        seekRequested = false
        jumpedFrom = null
        jumpLanding = null
        lastPosition = position
    }

    /**
     * mpv reached [position]. Returns false for a jump nobody asked for, which must not count as
     * watched time. A later normal position update is accepted again, so a detector false positive
     * can't freeze progress and chapter skipping for the rest of the video.
     */
    @Synchronized
    fun onPosition(position: Float, duration: Float? = null): Boolean {
        if (rejectJumpLanding(position)) return false
        if (isUnaskedJump(position, duration)) {
            if (jumpedFrom == null) {
                jumpedFrom = lastPosition
                jumpLanding = position
            }
            return false
        }
        jumpedFrom = null
        jumpLanding = null
        if (lastPosition != null) lastPosition = position
        return true
    }

    // After a rejected jump, repeated samples at the landing position are still the broken jump.
    // If playback advances normally from that landing, it was a false positive and is accepted.
    private fun rejectJumpLanding(position: Float): Boolean {
        if (seekRequested) return false
        val landing = jumpLanding ?: return false
        if (position > landing && position - landing <= maxJumpSeconds) {
            jumpedFrom = null
            jumpLanding = null
            lastPosition = position
            return false
        }
        return abs(position - landing) <= 0.5f
    }

    // mpv's jump to the last frame comes with a playback restart of its own, before or after the
    // position change, so both paths check it. Only a jump that lands near the end of the video
    // (when the duration is known) is the broken-stream jump; an internal forward jump in the
    // middle of the video is ordinary playback and must keep updating progress and chapters.
    private fun isUnaskedJump(position: Float, duration: Float?): Boolean {
        if (seekRequested) return false
        val last = lastPosition ?: return false
        if (position - last <= maxJumpSeconds) return false
        // Without a real duration every long forward step (resume position, HLS discontinuity or
        // playlist restart) would look like the jump to the last frame.
        if (duration == null || duration <= 0f) return false
        if (duration - position > endMarginSeconds) return false
        return true
    }

    /**
     * Whether the end of file mpv reported came before the video's last [endMarginSeconds].
     * [trustedDuration] is false when the duration comes only from episode metadata of a stream
     * that never reported its own (some HLS streams): a different cut can end well before the
     * metadata duration without being broken, so only a much shorter playback counts.
     */
    @Synchronized
    fun endedEarly(duration: Float, trustedDuration: Boolean = true): Boolean {
        if (jumpedFrom != null) return true
        if (seekingToEnd) return false
        if (duration <= 0f) return false
        val last = lastPosition ?: return false
        val margin = if (trustedDuration) {
            endMarginSeconds
        } else {
            maxOf(endMarginSeconds, duration * 0.5f)
        }
        return duration - last > margin
    }
}
