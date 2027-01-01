package eu.kanade.tachiyomi.ui.player.settings

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Av1TranscodeModeTest {

    @Test
    fun `automatic converts only when the device cannot decode AV1`() {
        assertTrue(Av1TranscodeMode.AUTO.enabled(deviceDecodesAv1 = false))
        assertFalse(Av1TranscodeMode.AUTO.enabled(deviceDecodesAv1 = true))
    }

    @Test
    fun `explicit choices win over the device capability`() {
        assertTrue(Av1TranscodeMode.ON.enabled(deviceDecodesAv1 = true))
        assertFalse(Av1TranscodeMode.OFF.enabled(deviceDecodesAv1 = false))
    }
}
