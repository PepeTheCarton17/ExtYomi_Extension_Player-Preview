package eu.kanade.tachiyomi.ui.player.transcode

import eu.kanade.tachiyomi.data.download.anime.DeviceVideoDecoders
import eu.kanade.tachiyomi.data.download.anime.ProbedStream

/** What this device can decode in hardware, as far as the live AV1 conversion needs to know. */
internal object DeviceAv1Support {

    /**
     * Whether a hardware decoder exists for 10-bit AV1 (Main10). The player defaults to converting
     * AV1 on devices without it, since such devices either can't decode AV1 at all or only 8-bit
     * streams; users can still force conversion on or off in the player settings.
     */
    val hasHardwareAv1Decoder: Boolean by lazy {
        runCatching {
            DeviceVideoDecoders.decodes(
                ProbedStream(
                    index = 0,
                    codecType = "video",
                    codecName = "av1",
                    pixelFormat = "yuv420p10le",
                ),
            )
        }.getOrDefault(false)
    }
}
