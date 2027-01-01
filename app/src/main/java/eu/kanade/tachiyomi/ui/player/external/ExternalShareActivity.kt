package eu.kanade.tachiyomi.ui.player.external

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.core.content.IntentCompat
import eu.kanade.tachiyomi.ui.main.MainActivity

/**
 * Share-sheet entry. It does not resolve or render media itself: it grabs temporary access to a
 * shared content:// stream while the grant is valid, hands everything to MainActivity and
 * finishes immediately, so the app interface is visible while a URL is resolved.
 */
class ExternalShareActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val shared = Intent(intent)
        val streamUri = IntentCompat.getParcelableExtra(shared, Intent.EXTRA_STREAM, Uri::class.java)
            ?: shared.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        val isContent = streamUri?.scheme.equals("content", ignoreCase = true)
        val streamFileDescriptor = if (isContent && streamUri != null) {
            runCatching { contentResolver.openFileDescriptor(streamUri, "r") }.getOrNull()
        } else {
            null
        }
        val displayName = if (isContent && streamUri != null) {
            runCatching {
                contentResolver.query(
                    streamUri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
                }
            }.getOrNull()?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        val mimeType = shared.type?.takeIf { it.isNotBlank() }
            ?: if (isContent && streamUri != null) {
                runCatching { contentResolver.getType(streamUri) }.getOrNull()?.takeIf { it.isNotBlank() }
            } else {
                null
            }
        ExternalShareRelay.set(
            intent = shared,
            streamFileDescriptor = streamFileDescriptor,
            streamUri = streamUri,
            displayName = displayName,
            mimeType = mimeType,
        )
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                action = MainActivity.ACTION_EXTERNAL_SHARE
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
            },
        )
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
