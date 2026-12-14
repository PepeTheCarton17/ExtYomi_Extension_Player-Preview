package eu.kanade.tachiyomi.ui.player.external

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import eu.kanade.tachiyomi.ui.player.PlayerActivity
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.launch
import tachiyomi.i18n.aniyomi.AYMR

/**
 * Share-sheet entry for links, images and video files. It has no UI: it forwards the share to the
 * normal player/reader, which turns it into a hidden History entry.
 */
class ExternalShareActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val type = intent.type.orEmpty()
        val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        if (type.startsWith("image/") && stream != null) {
            openSharedImage(stream, intent.getStringExtra(Intent.EXTRA_TITLE))
            return
        }

        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        val imageUrl = ExternalUrlRouter.normalize(sharedText)
            ?.takeIf { ExternalUrlRouter.kind(it) == ExternalUrlKind.IMAGE }
        if (imageUrl != null) {
            lifecycleScope.launch {
                val prepared = ExternalImagePlayback.prepare(imageUrl)
                if (prepared != null) {
                    startActivity(
                        ReaderActivity.newIntent(
                            this@ExternalShareActivity,
                            prepared.mangaId,
                            prepared.chapterId,
                        ),
                    )
                } else {
                    toast(AYMR.strings.external_player_media_not_supported)
                }
                finish()
            }
            return
        }

        if (ExternalPlayback.fromIntent(intent) == null) {
            if (sharedText.contains("http")) {
                if (sharedText.contains(".epub")) {
                    toast(AYMR.strings.external_player_media_not_supported)
                } else {
                    toast(AYMR.strings.external_player_unsupported_link)
                }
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

    private fun openSharedImage(uri: Uri, title: String?) {
        lifecycleScope.launch {
            val prepared = ExternalImagePlayback.prepareShared(this@ExternalShareActivity, uri, title)
            if (prepared != null) {
                startActivity(
                    ReaderActivity.newIntent(
                        this@ExternalShareActivity,
                        prepared.mangaId,
                        prepared.chapterId,
                    ),
                )
            } else {
                toast(AYMR.strings.external_player_media_not_supported)
            }
            finish()
        }
    }
}
