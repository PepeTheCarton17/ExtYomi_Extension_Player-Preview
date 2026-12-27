// Ported/adapted from Animetail r10013 (Apache-2.0)
package eu.kanade.tachiyomi.ui.player.utils

import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.animesource.model.ChapterType
import tachiyomi.i18n.aniyomi.AYMR
import kotlin.math.floor

/** What the player does when playback enters an opening or an ending chapter. */
enum class ChapterSkipMode(val titleRes: StringResource) {
    Off(AYMR.strings.pref_chapter_skip_off),
    Button(AYMR.strings.pref_chapter_skip_button),
    Countdown(AYMR.strings.pref_chapter_skip_countdown),
    AutoSkip(AYMR.strings.pref_chapter_skip_auto),

    /** Endings only: start the next episode after a countdown that can be cancelled. */
    PlayNext(AYMR.strings.pref_chapter_skip_play_next),
    ;

    companion object {
        val OpeningModes = listOf(Off, Button, Countdown, AutoSkip)
        val EndingModes = listOf(Off, Button, Countdown, AutoSkip, PlayNext)
    }
}

/**
 * Decides what to do with the opening and ending chapters of an episode, from the merged chapter
 * list only (extension timestamps, AniSkip or anything else that types chapters).
 *
 * Openings, mixed openings and recaps follow the opening mode; endings follow the ending mode.
 * Other chapters are never skipped.
 *
 * Each chapter is acted on automatically at most once per episode: after it was skipped, its
 * countdown was cancelled (with the button or by seeking forward during it), or the user seeked
 * backwards into it, re-entering it only shows the skip button. An automatic skip whose seek did
 * not move playback out of the chapter stays pending until playback reaches the chapter end,
 * ignoring transient positions before that target and retrying with a cap.
 *
 * Driven by the player: [onPosition] on every position update, [onButtonPressed] when the skip
 * button is pressed. The player calls it from more than one thread, so both are synchronized.
 */
class ChapterSkipPlanner {

    data class Chapter(val start: Float, val type: ChapterType, val name: String)

    data class Settings(
        val openingMode: ChapterSkipMode,
        val endingMode: ChapterSkipMode,
        val countdownSeconds: Int,
        val hasNextEpisode: Boolean,
    )

    sealed interface Action {
        /** Not in a skippable chapter: hide the skip button. */
        data object None : Action

        data class ShowSkipButton(val chapter: Chapter) : Action

        /**
         * Counting down to skipping [chapter] or, with [playNext], to the next episode. [started] is
         * true on the first update of the countdown.
         */
        data class CountingDown(
            val chapter: Chapter,
            val secondsLeft: Int,
            val started: Boolean,
            val playNext: Boolean,
        ) : Action

        data class SkipTo(val chapter: Chapter, val position: Float) : Action

        /** Skipping [chapter] reaches the end of the video. */
        data class EndOfEpisode(val chapter: Chapter) : Action

        data class PlayNext(val chapter: Chapter) : Action
    }

    private class Countdown(val chapterStart: Float, val startPosition: Float)

    private class PendingAutoSkip(
        val chapterStart: Float,
        val target: Float,
        var lastPosition: Float,
        var attempts: Int = 1,
        var seekInFlight: Boolean = false,
        var seekOrigin: Float = lastPosition,
        var seekStartedAtNanos: Long = 0L,
    )

    private var episodeKey: Any? = null
    private var lastPosition: Float? = null
    private val handledChapterStarts = mutableSetOf<Float>()
    private val closedAtEndStarts = mutableSetOf<Float>()
    private var countdown: Countdown? = null
    private var pendingAutoSkip: PendingAutoSkip? = null

    /** The chapter whose skip button was last shown, used if the position maps to an untyped shim. */
    private var lastShownChapter: Chapter? = null

    /**
     * Forgets which chapters were already handled. Called when the chapter list is rebuilt (new
     * file/quality or AniSkip merged after the source timestamps), so AniSkip segments are not
     * mistaken for an already-skipped opening and left as a button.
     */
    @Synchronized
    fun reset() {
        episodeKey = null
        lastPosition = null
        handledChapterStarts.clear()
        closedAtEndStarts.clear()
        countdown = null
        pendingAutoSkip = null
        lastShownChapter = null
    }

    /**
     * The user sought manually (seek bar, gestures, buttons). A pending automatic skip belongs to
     * an earlier position: cancel it so the user can watch the chapter again, offering the button.
     */
    @Synchronized
    fun onUserSeek() {
        closedAtEndStarts.clear()
        val pending = pendingAutoSkip ?: return
        pendingAutoSkip = null
        handledChapterStarts += pending.chapterStart
        countdown = null
        lastShownChapter = null
    }

    /** The app handed a seek to mpv; do not spam more seeks until playback restarts. */
    @Synchronized
    fun onSeekStarted(nowNanos: Long = System.nanoTime()) {
        pendingAutoSkip?.let { pending ->
            pending.seekInFlight = true
            if (pending.lastPosition.isFinite()) pending.seekOrigin = pending.lastPosition
            pending.seekStartedAtNanos = nowNanos
        }
    }

    /** mpv restarted playback after a seek: the pending skip may retry if still inside. */
    @Synchronized
    fun onSeekFinished(position: Float? = null) {
        pendingAutoSkip?.takeIf { it.seekInFlight }?.let { pending ->
            pending.seekInFlight = false
            if (position != null && position.isFinite()) pending.lastPosition = position
        }
    }

    @Synchronized
    fun onPosition(
        episodeKey: Any?,
        position: Float,
        duration: Float,
        chapters: List<Chapter>,
        settings: Settings,
        nowNanos: Long = System.nanoTime(),
    ): Action {
        if (episodeKey != this.episodeKey) {
            this.episodeKey = episodeKey
            lastPosition = null
            handledChapterStarts.clear()
            closedAtEndStarts.clear()
            countdown = null
            pendingAutoSkip = null
            lastShownChapter = null
        }
        val seekedBackwards = lastPosition?.let { position < it - BACKWARD_SEEK_TOLERANCE } == true
        val seekedForwards = lastPosition?.let { position > it + FORWARD_SEEK_TOLERANCE } == true
        lastPosition = position

        val pending = pendingAutoSkip
        if (pending != null) {
            if (position >= pending.target) {
                // The seek finally left the chapter: mark it handled and process this position
                // normally below.
                handledChapterStarts += pending.chapterStart
                pendingAutoSkip = null
            } else {
                var seekAbandoned = false
                if (pending.seekInFlight) {
                    // The exact seek may take seconds on a network stream; old positions keep
                    // arriving while it runs. Do not send another seek that would restart it, but
                    // don't stay stuck forever if mpv never reports PLAYBACK_RESTART (ignored seek
                    // or an event dropped while the activity was paused).
                    val elapsedNanos = nowNanos - pending.seekStartedAtNanos
                    val timedOut = elapsedNanos >= SEEK_IN_FLIGHT_TIMEOUT_NANOS
                    val playbackAdvanced = elapsedNanos >= SEEK_IN_FLIGHT_MIN_ADVANCE_NANOS &&
                        position >= pending.seekOrigin + AUTO_SKIP_RETRY_ADVANCE
                    if (!timedOut && !playbackAdvanced) return Action.None
                    pending.seekInFlight = false
                    pending.lastPosition = Float.NEGATIVE_INFINITY
                    seekAbandoned = true
                }
                val pendingChapter = chapterAt(position, duration, chapters)?.first
                if (pendingChapter == null || pendingChapter.start != pending.chapterStart) {
                    if (!seekAbandoned) {
                        // Transient sample from earlier in the file (0, a keyframe before the
                        // chapter or another chapter): keep the skip pending and wait for
                        // playback to reach its target.
                        return none()
                    }
                    // The seek never restarted and playback is elsewhere: let the normal handling
                    // below evaluate the current chapter instead of waiting forever.
                    pendingAutoSkip = null
                } else if (modeFor(pendingChapter, settings) == ChapterSkipMode.AutoSkip) {
                    if (pending.attempts >= AUTO_SKIP_MAX_ATTEMPTS) {
                        // Stop retrying ignored seeks; offering the button avoids an endless
                        // skip loop while still letting the user skip manually.
                        countdown = null
                        lastShownChapter = pendingChapter
                        return Action.ShowSkipButton(pendingChapter)
                    }
                    if (position >= pending.lastPosition + AUTO_SKIP_RETRY_ADVANCE) {
                        // Wait for playback to advance before retrying, so an ongoing seek isn't
                        // interrupted.
                        pending.lastPosition = position
                        pending.attempts += 1
                        countdown = null
                        lastShownChapter = null
                        return Action.SkipTo(pendingChapter, pending.target)
                    }
                    // Still inside the pending chapter but playback hasn't advanced enough since
                    // the last attempt: report no action and keep the skip pending.
                    return Action.None
                } else {
                    // The mode or the chapter typing changed while pending: let the normal handling
                    // below decide what to do.
                    pendingAutoSkip = null
                }
            }
        }

        val current = chapterAt(position, duration, chapters)
        val chapter = current?.first
        val end = current?.second
        if (chapter == null) return none()
        val mode = modeFor(chapter, settings)
        if (mode == null || mode == ChapterSkipMode.Off) {
            pendingAutoSkip = null
            return none()
        }
        if (mode != ChapterSkipMode.AutoSkip) {
            pendingAutoSkip = null
        }

        if (seekedBackwards) {
            pendingAutoSkip = null
            handledChapterStarts += chapter.start
        }
        // Seeking ahead during a countdown (e.g. to look for a scene after the credits) cancels it
        // instead of running it out at once
        if (seekedForwards && countdown?.chapterStart == chapter.start) handledChapterStarts += chapter.start
        if (chapter.start in handledChapterStarts) {
            pendingAutoSkip = null
            countdown = null
            // A chapter already closed by an end-of-episode skip must not show its button again
            // while slow/stale positions arrive before the end seek completes. A manual user seek
            // clears this set so going back into the ending can still offer the button.
            if (chapter.start in closedAtEndStarts) {
                return none()
            }
            // An ending that was already skipped reaches the end of the video; do not show its
            // skip button again over the final frame just because no end shim closes the chapter.
            if (
                chapter.type == ChapterType.Ending &&
                duration > 0f &&
                position >= duration - END_TOLERANCE &&
                (end == null || end >= duration - END_TOLERANCE)
            ) {
                return none()
            }
            lastShownChapter = chapter
            return Action.ShowSkipButton(chapter)
        }

        return when (mode) {
            ChapterSkipMode.Off, ChapterSkipMode.Button -> {
                countdown = null
                lastShownChapter = chapter
                Action.ShowSkipButton(chapter)
            }

            ChapterSkipMode.AutoSkip -> {
                countdown = null
                lastShownChapter = null
                val action = skip(chapter, end, duration)
                when (action) {
                    // If the end is unknown yet (e.g. mpv hasn't reported the duration) only the
                    // button is shown; don't mark the chapter handled so auto-skip can retry as
                    // soon as the duration is available.
                    is Action.ShowSkipButton -> Unit
                    // Keep the chapter pending until playback actually leaves it, so an ignored
                    // or inaccurate seek is retried on a later position update.
                    is Action.SkipTo -> pendingAutoSkip = PendingAutoSkip(chapter.start, action.position, position)
                    is Action.EndOfEpisode -> handledChapterStarts += chapter.start
                    else -> Unit
                }
                action
            }

            ChapterSkipMode.Countdown, ChapterSkipMode.PlayNext -> {
                val current = countdown?.takeIf { it.chapterStart == chapter.start }
                val active = current ?: Countdown(chapter.start, position).also { countdown = it }
                val elapsed = floor(position - active.startPosition).toInt().coerceAtLeast(0)
                val secondsLeft = settings.countdownSeconds - elapsed
                val playNext = mode == ChapterSkipMode.PlayNext
                if (secondsLeft <= 0) {
                    val action = if (playNext) Action.PlayNext(chapter) else skip(chapter, end, duration)
                    if (action !is Action.ShowSkipButton) {
                        countdown = null
                        lastShownChapter = null
                        handledChapterStarts += chapter.start
                    }
                    action
                } else {
                    lastShownChapter = chapter
                    Action.CountingDown(chapter, secondsLeft, started = current == null, playNext = playNext)
                }
            }
        }
    }

    /** Cancels a running countdown, or skips the current chapter. */
    @Synchronized
    fun onButtonPressed(position: Float, duration: Float, chapters: List<Chapter>): Action {
        val current = chapterAt(position, duration, chapters)
        val stored = lastShownChapter
        val storedEnd = stored?.let { endOf(it, duration, chapters) }
        val chosen = when {
            current != null && current.first.type != ChapterType.Other -> current
            stored != null && stored.start <= position && (storedEnd == null || position < storedEnd) ->
                stored to storedEnd
            current != null -> current
            else -> return none()
        }
        val (chapter, end) = chosen
        if (chapter.type == ChapterType.Other) return none()
        pendingAutoSkip = null
        lastShownChapter = chapter
        handledChapterStarts += chapter.start
        if (countdown?.chapterStart == chapter.start) {
            countdown = null
            return Action.ShowSkipButton(chapter)
        }
        return skip(chapter, end, duration)
    }

    private fun none(): Action {
        countdown = null
        lastShownChapter = null
        return Action.None
    }

    private fun modeFor(chapter: Chapter, settings: Settings): ChapterSkipMode? = when (chapter.type) {
        ChapterType.Opening, ChapterType.MixedOp, ChapterType.Recap ->
            settings.openingMode.takeUnless { it == ChapterSkipMode.PlayNext } ?: ChapterSkipMode.Button

        ChapterType.Ending ->
            if (settings.endingMode == ChapterSkipMode.PlayNext && !settings.hasNextEpisode) {
                ChapterSkipMode.Button
            } else {
                settings.endingMode
            }

        ChapterType.Other -> null
    }

    private fun skip(chapter: Chapter, end: Float?, duration: Float): Action = when {
        end == null -> Action.ShowSkipButton(chapter)
        duration > 0f && end >= duration - END_TOLERANCE -> {
            closedAtEndStarts += chapter.start
            Action.EndOfEpisode(chapter)
        }
        else -> Action.SkipTo(chapter, end)
    }

    /** The chapter playing at [position] and where it ends, or null for unknown. */
    private fun chapterAt(position: Float, duration: Float, chapters: List<Chapter>): Pair<Chapter, Float?>? {
        // A typed opening can share its start with an untyped chapter/shim; prefer the typed one.
        val chapter = chapters.asSequence()
            .filter { it.start <= position }
            .maxWithOrNull(compareBy<Chapter> { it.start }.thenBy { it.type != ChapterType.Other })
            ?: return null
        return chapter to endOf(chapter, duration, chapters)
    }

    private fun endOf(chapter: Chapter, duration: Float, chapters: List<Chapter>): Float? =
        chapters.asSequence()
            .filter { it.start > chapter.start }
            .minOfOrNull { it.start }
            ?: duration.takeIf { it > chapter.start }

    companion object {
        /** Position updates arrive about once a second; a bigger jump backwards is a seek. */
        const val BACKWARD_SEEK_TOLERANCE = 1.5f

        /**
         * A bigger jump forwards is a seek. Looser than [BACKWARD_SEEK_TOLERANCE] since an update
         * can be missed while playing.
         */
        const val FORWARD_SEEK_TOLERANCE = 3f

        /** A chapter ending this close to the end of the video runs to the end. */
        const val END_TOLERANCE = 2f

        /** Playback advance needed before retrying an automatic skip that stayed in the chapter. */
        const val AUTO_SKIP_RETRY_ADVANCE = 2f

        /** Maximum automatic SkipTo attempts, including the first, before falling back to the button. */
        const val AUTO_SKIP_MAX_ATTEMPTS = 6

        /** If PLAYBACK_RESTART never arrives, consider the seek lost and retry after this time. */
        const val SEEK_IN_FLIGHT_TIMEOUT_MS = 12_000L
        private const val SEEK_IN_FLIGHT_TIMEOUT_NANOS = SEEK_IN_FLIGHT_TIMEOUT_MS * 1_000_000L

        /** Old positions must keep advancing this long before they count as a lost seek. */
        private const val SEEK_IN_FLIGHT_MIN_ADVANCE_NANOS = 6_000_000_000L
    }
}
