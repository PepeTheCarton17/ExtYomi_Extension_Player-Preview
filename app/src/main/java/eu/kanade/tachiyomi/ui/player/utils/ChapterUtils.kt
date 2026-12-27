package eu.kanade.tachiyomi.ui.player.utils

import androidx.compose.ui.graphics.Color
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.animesource.model.ChapterType
import eu.kanade.tachiyomi.animesource.model.TimeStamp
import eu.kanade.tachiyomi.ui.player.controls.components.IndexedSegment
import tachiyomi.i18n.aniyomi.AYMR
import kotlin.math.abs

class ChapterUtils {
    companion object {
        fun ChapterType.getStringRes(): StringResource? = when (this) {
            ChapterType.Opening -> AYMR.strings.player_chapter_type_opening
            ChapterType.Ending -> AYMR.strings.player_chapter_type_ending
            ChapterType.Recap -> AYMR.strings.player_chapter_type_recap
            ChapterType.MixedOp -> AYMR.strings.player_chapter_type_mixedop
            ChapterType.Other -> null
        }

        private data class TypedInterval(
            val start: Float,
            val end: Float,
            val name: String,
            val type: ChapterType,
            val fromNewLayer: Boolean,
            val color: Color = TYPED_COLOR,
        ) {
            val family: ChapterType
                get() = if (type == ChapterType.Ending) ChapterType.Ending else ChapterType.Opening
        }

        private val TYPED_COLOR = Color(0xFFD8BBDF)
        private const val BOUNDARY_TOLERANCE = 0.05f
        private const val LAST_CHAPTER_TOLERANCE = 1.0f

        private fun inferType(stamp: TimeStamp): ChapterType {
            if (stamp.type != ChapterType.Other) return stamp.type
            val name = stamp.name.trim().lowercase()
            return when {
                name.isEmpty() -> ChapterType.Other
                "recap" in name || "resumen" in name || "recapitul" in name -> ChapterType.Recap
                "ending" in name ||
                    "outro" in name ||
                    "credits" in name ||
                    "cierre" in name ||
                    name == "final" ||
                    name.startsWith("final ") -> ChapterType.Ending
                "opening" in name || "intro" in name || "apertura" in name -> ChapterType.Opening
                else -> ChapterType.Other
            }
        }

        fun mergeChapters(
            currentChapters: List<IndexedSegment>,
            stamps: List<TimeStamp>,
            duration: Int? = null,
        ): List<IndexedSegment> {
            val normalizedStamps = stamps.map { it.copy(type = inferType(it)) }
            val sortedCurrent = currentChapters.sortedBy { it.start }
            val typed = mutableListOf<TypedInterval>()

            // Typed chapters already in the list become intervals ending at the next boundary (or
            // the video duration when they are the last chapter).
            sortedCurrent.forEachIndexed { index, segment ->
                if (segment.chapterType == ChapterType.Other) return@forEachIndexed
                val nextStart = sortedCurrent.getOrNull(index + 1)?.start
                val end = nextStart?.takeIf { it > segment.start + BOUNDARY_TOLERANCE }
                    ?: duration?.toFloat()?.takeIf { it > segment.start + BOUNDARY_TOLERANCE }
                    ?: (segment.start + 1f)
                typed += TypedInterval(
                    start = segment.start,
                    end = end,
                    name = segment.name,
                    type = segment.chapterType,
                    fromNewLayer = false,
                    color = segment.color,
                )
            }

            val sortedStamps = normalizedStamps.sortedBy { it.start }
            sortedStamps.forEachIndexed { index, stamp ->
                if (stamp.type == ChapterType.Other) return@forEachIndexed
                val start = if (index == 0 && stamp.start < 1.0) 0f else stamp.start.toFloat()
                val end = stamp.end.toFloat()
                if (end > start + BOUNDARY_TOLERANCE) {
                    typed += TypedInterval(
                        start = start,
                        end = end,
                        name = stamp.name,
                        type = stamp.type,
                        fromNewLayer = true,
                    )
                }
            }

            // Merge overlapping typed intervals of the same family independently, so an interval
            // of the other family in between cannot split an opening/ending in two. This keeps the
            // longest tail: a shorter AniSkip ending can no longer cut a longer source ending and
            // leave its closing seconds as an untyped shim.
            val mergedTyped = typed
                .groupBy { it.family }
                .values
                .flatMap { familyIntervals ->
                    val merged = mutableListOf<TypedInterval>()
                    val sorted = familyIntervals.sortedWith(
                        compareBy<TypedInterval> { it.start }.thenBy { it.fromNewLayer },
                    )
                    for (interval in sorted) {
                        val last = merged.lastOrNull()
                        if (last != null && interval.start <= last.end + BOUNDARY_TOLERANCE) {
                            val useNew = interval.fromNewLayer &&
                                (!last.fromNewLayer || interval.start <= last.start + BOUNDARY_TOLERANCE)
                            merged[merged.lastIndex] = TypedInterval(
                                start = minOf(last.start, interval.start),
                                end = maxOf(last.end, interval.end),
                                name = if (useNew) interval.name else last.name,
                                type = if (useNew) interval.type else last.type,
                                fromNewLayer = last.fromNewLayer || interval.fromNewLayer,
                                color = if (useNew) interval.color else last.color,
                            )
                        } else {
                            merged += interval
                        }
                    }
                    merged
                }
                .sortedWith(compareBy<TypedInterval> { it.start }.thenByDescending { it.end })

            // Openings and endings can overlap when layers come from different cuts. Resolve them
            // into one non-overlapping sequence: the interval that starts first keeps its range,
            // and a later interval is clipped to start where it ends (or dropped when fully
            // covered). Otherwise the later start would shadow the first interval's tail.
            val resolvedTyped = mutableListOf<TypedInterval>()
            for (interval in mergedTyped) {
                val previousEnd = resolvedTyped.lastOrNull()?.end
                val start = if (previousEnd != null && interval.start < previousEnd) {
                    previousEnd
                } else {
                    interval.start
                }
                if (interval.end <= start + BOUNDARY_TOLERANCE) continue
                resolvedTyped += interval.copy(start = start)
            }

            fun insideTyped(start: Float): Boolean = resolvedTyped.any { interval ->
                start >= interval.start - BOUNDARY_TOLERANCE &&
                    start <= interval.end + BOUNDARY_TOLERANCE
            }

            val chapters = mutableListOf<IndexedSegment>()
            resolvedTyped.forEachIndexed { index, interval ->
                chapters += IndexedSegment(
                    index = -2,
                    name = interval.name,
                    start = interval.start,
                    color = interval.color,
                    chapterType = interval.type,
                )
                val nextStart = resolvedTyped.getOrNull(index + 1)?.start
                val isLastChapter = duration != null &&
                    duration > 0 &&
                    abs(interval.end - duration.toFloat()) <= LAST_CHAPTER_TOLERANCE
                val isAdjacentToNext = nextStart != null && nextStart <= interval.end + BOUNDARY_TOLERANCE
                if (!isLastChapter && !isAdjacentToNext) {
                    chapters += IndexedSegment(
                        index = -1,
                        name = "",
                        start = interval.end,
                    )
                }
            }

            // Untyped chapters outside typed ranges are kept; untyped stamps inside a typed range
            // from the same layer are ignored so they cannot shadow the opening/ending.
            sortedCurrent.forEach { segment ->
                if (segment.chapterType == ChapterType.Other && !insideTyped(segment.start)) {
                    chapters += IndexedSegment(
                        name = segment.name,
                        start = segment.start,
                        color = segment.color,
                        chapterType = segment.chapterType,
                    )
                }
            }
            sortedStamps.forEachIndexed { index, stamp ->
                if (stamp.type != ChapterType.Other) return@forEachIndexed
                val start = if (index == 0 && stamp.start < 1.0) 0f else stamp.start.toFloat()
                if (!insideTyped(start)) {
                    chapters += IndexedSegment(
                        index = -2,
                        name = stamp.name,
                        start = start,
                        color = Color.Unspecified,
                        chapterType = ChapterType.Other,
                    )
                }
            }

            val sortedChapters = chapters.sortedBy { it.start }
            val startChapter = if (sortedChapters.isNotEmpty() && sortedChapters.none { it.start == 0f }) {
                listOf(IndexedSegment(index = -1, name = "", start = 0f))
            } else {
                emptyList()
            }
            val combined = (startChapter + sortedChapters).sortedBy { it.start }

            // Remove adjacent empty shims left behind by overlapping boundaries.
            return combined.filterIndexed { index, segment ->
                if (index == 0) {
                    true
                } else {
                    val previous = combined[index - 1]
                    !(segment.name.isEmpty() && previous.name.isEmpty())
                }
            }
        }
    }
}
