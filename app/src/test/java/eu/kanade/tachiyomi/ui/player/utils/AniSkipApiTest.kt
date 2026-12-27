package eu.kanade.tachiyomi.ui.player.utils

import org.junit.jupiter.api.Assertions.assertEquals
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
}
