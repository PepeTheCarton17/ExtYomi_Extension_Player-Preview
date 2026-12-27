package eu.kanade.tachiyomi.ui.player.utils

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AniSkipApiTest {

    private fun stamp(
        type: SkipType,
        start: Double,
        end: Double,
        length: Double? = null,
    ) = Stamp(
        interval = AniSkipInterval(startTime = start, endTime = end),
        skipType = type,
        episodeLength = length,
    )

    @Test
    fun `opening and ending pick their closest upload independently`() {
        val mixedOpening = stamp(SkipType.MIXED_OP, 75.0, 135.0, 1420.0)
        val openingOtherCut = stamp(SkipType.OP, 47.365, 137.365, 1540.061)
        val endingClosest = stamp(SkipType.ED, 1342.795, 1430.616, 1446.9973)
        val endingOtherCut = stamp(SkipType.MIXED_ED, 24.41, 114.41, 1464.4)

        val picked = pickClosestLengthGroup(
            listOf(openingOtherCut, mixedOpening, endingOtherCut, endingClosest),
            1420L,
        )

        assertEquals(listOf(mixedOpening, endingClosest), picked)
    }

    @Test
    fun `unknown video length picks the largest group of each family`() {
        val opA = stamp(SkipType.OP, 0.0, 90.0, 1440.0)
        val opB = stamp(SkipType.MIXED_OP, 75.0, 135.0, 1440.0)
        val opRare = stamp(SkipType.OP, 0.0, 80.0, 1200.0)
        val edA = stamp(SkipType.ED, 1290.0, 1380.0, 1200.0)
        val edB = stamp(SkipType.MIXED_ED, 1300.0, 1390.0, 1200.0)
        val edRare = stamp(SkipType.ED, 1280.0, 1370.0, 1440.0)

        val picked = pickClosestLengthGroup(
            listOf(opA, opB, opRare, edA, edB, edRare),
            0L,
        )

        assertEquals(listOf(opA, opB, edA, edB), picked)
    }

    @Test
    fun `closest length wins over a larger upload group when the video length is known`() {
        val matching = stamp(SkipType.OP, 0.0, 90.0, 1440.0)
        val otherA = stamp(SkipType.OP, 0.0, 80.0, 1200.0)
        val otherB = stamp(SkipType.MIXED_OP, 70.0, 130.0, 1200.0)

        val picked = pickClosestLengthGroup(listOf(otherA, otherB, matching), 1439L)

        assertEquals(listOf(matching), picked)
    }

    @Test
    fun `missing or zero lengths do not leak into a chosen upload`() {
        val matching = stamp(SkipType.OP, 0.0, 90.0, 1440.0)
        val withoutLength = stamp(SkipType.OP, 0.0, 85.0, null)
        val zeroLength = stamp(SkipType.OP, 0.0, 88.0, 0.0)
        val otherUpload = stamp(SkipType.OP, 0.0, 80.0, 1200.0)

        val picked = pickClosestLengthGroup(
            listOf(withoutLength, zeroLength, otherUpload, matching),
            1440L,
        )

        assertEquals(listOf(matching), picked)
    }

    @Test
    fun `entries without a length stay when their family has no lengths at all`() {
        val withoutLength = stamp(SkipType.ED, 1290.0, 1380.0, null)
        val zeroLength = stamp(SkipType.ED, 1300.0, 1390.0, 0.0)

        val picked = pickClosestLengthGroup(listOf(withoutLength, zeroLength), 1440L)

        assertEquals(listOf(withoutLength, zeroLength), picked)
    }

    @Test
    fun `close upload durations are not merged into one mixed cut`() {
        val mixedOp = stamp(SkipType.MIXED_OP, 0.0, 134.0, 1436.0613)
        val op = stamp(SkipType.OP, 310.571, 400.571, 1443.984)
        val recap = stamp(SkipType.RECAP, 132.773, 201.296, 1444.0)
        val ed = stamp(SkipType.ED, 1387.996, 1500.0, 1500.146)
        val mixedEd = stamp(SkipType.MIXED_ED, 1401.0, 1435.0, 1435.06)
        val all = listOf(mixedOp, op, recap, ed, mixedEd)

        val picked1436 = pickClosestLengthGroup(all, 1436L)
        val openings1436 = picked1436.filter {
            it.skipType != SkipType.ED && it.skipType != SkipType.MIXED_ED
        }
        assertEquals(listOf(mixedOp), openings1436)

        val openings1444 = pickClosestLengthGroup(all, 1444L).filter {
            it.skipType != SkipType.ED && it.skipType != SkipType.MIXED_ED
        }
        assertEquals(setOf(op, recap), openings1444.toSet())
    }

    @Test
    fun `unknown length tie prefers the longer upload`() {
        val shortEnding = stamp(SkipType.MIXED_ED, 1401.0, 1435.0, 1435.06)
        val longEnding = stamp(SkipType.ED, 1387.996, 1500.0, 1500.146)

        val picked = pickClosestLengthGroup(listOf(shortEnding, longEnding), 0L)

        assertEquals(listOf(longEnding), picked)
    }

    @Test
    fun `ending that finishes at its upload length extends to the real video end`() {
        val ending = stamp(SkipType.ED, 1357.923, 1480.0, 1480.155)
        val api = AniSkipApi()

        val extended = api.normalizeStamps(listOf(ending), targetLength = 1_491L)
        assertEquals(1_491.0, extended.single().end, 0.001)

        val exact = api.normalizeStamps(listOf(ending), targetLength = 1_480L)
        assertEquals(1_480.0, exact.single().end, 0.001)

        val farCut = api.normalizeStamps(listOf(ending), targetLength = 1_540L)
        assertEquals(1_480.0, farCut.single().end, 0.001)
    }

    @Test
    fun `upload length uses the ending family and rounds up`() {
        val ending = stamp(SkipType.ED, 1357.9, 1430.0, 1420.2)
        val opening = stamp(SkipType.OP, 0.0, 90.0, 1481.01)
        val noLength = stamp(SkipType.OP, 0.0, 90.0)

        assertEquals(1_421, uploadLengthSeconds(listOf(ending, opening, noLength)))
        assertEquals(1_482, uploadLengthSeconds(listOf(opening, noLength)))
        assertNull(uploadLengthSeconds(listOf(noLength)))
    }

    @Test
    fun `ending at the video duration is skipped as end of episode`() {
        val ending = ChapterSkipPlanner.Chapter(
            1_357.9f,
            eu.kanade.tachiyomi.animesource.model.ChapterType.Ending,
            "Ending",
        )
        val planner = ChapterSkipPlanner()
        val action = planner.onPosition(
            1L,
            1_400f,
            1_491f,
            listOf(ending),
            ChapterSkipPlanner.Settings(
                openingMode = ChapterSkipMode.Off,
                endingMode = ChapterSkipMode.AutoSkip,
                countdownSeconds = 5,
                hasNextEpisode = true,
            ),
        )
        org.junit.jupiter.api.Assertions.assertTrue(action is ChapterSkipPlanner.Action.EndOfEpisode)
    }
}
