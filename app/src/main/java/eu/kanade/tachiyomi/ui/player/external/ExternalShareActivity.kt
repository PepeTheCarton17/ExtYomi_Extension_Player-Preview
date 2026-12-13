package eu.kanade.tachiyomi.ui.player.external

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.util.system.toast
import tachiyomi.i18n.aniyomi.AYMR

/**
 * Share-sheet entry for links and video files. It has no UI: it forwards the share to the normal
 * player, which turns it into a hidden History entry before playing.
 */
class ExternalShareActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (ExternalPlayback.fromIntent(intent) == null) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().lowercase()
            when {
                sharedText.contains("http") &&
                    (sharedText.contains(".epub") || IMAGE_EXTENSIONS.any { sharedText.contains(".$it") }) ->
                    toast(AYMR.strings.external_player_media_not_supported)
                sharedText.contains("http") ->
                    toast(AYMR.strings.external_player_unsupported_link)
            }
            finish()
            return
        }

        startActivity(
            Intent(intent)
                .setClass(applicationContext, PlayerActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        finish()
    }

    private companion object {
        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "avif", "bmp", "heic")
    }
}
