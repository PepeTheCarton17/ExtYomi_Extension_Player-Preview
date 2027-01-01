package eu.kanade.tachiyomi.ui.deeplink.watchparty

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import eu.kanade.tachiyomi.ui.main.MainActivity

/**
 * Bridges a watch party invitation link (`extyomi://watch-party/v2/join/...`, see
 * `InvitationLink.SCHEME` / `InvitationLink.HOST`) to [MainActivity].
 *
 * With the player open, a link straight to [MainActivity] would only bring the app to the front, so
 * this forwards the original VIEW intent (data + action) with clear-top/single-top. [MainActivity]
 * must handle it in its `Intent.ACTION_VIEW` branch: check `intent.scheme == InvitationLink.SCHEME &&
 * intent.data?.host == InvitationLink.HOST`, read `intent.dataString` with `InvitationLink.find(...)`,
 * call `watchPartyManager.openInvitation(...)` and push `WatchPartyRouteScreen()`.
 */
class DeepLinkWatchPartyActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val forwarded = Intent(intent).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            setClass(applicationContext, MainActivity::class.java)
        }
        startActivity(forwarded)
        finish()
    }
}
