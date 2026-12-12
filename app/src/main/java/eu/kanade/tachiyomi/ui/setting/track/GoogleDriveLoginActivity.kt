package eu.kanade.tachiyomi.ui.setting.track

import android.net.Uri
import androidx.lifecycle.lifecycleScope
import eu.kanade.tachiyomi.data.sync.service.GoogleDriveService
import eu.kanade.tachiyomi.util.system.toast
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.i18n.MR

/**
 * Receives the OAuth redirect for Google Drive and exchanges the authorization code for tokens.
 */
class GoogleDriveLoginActivity : BaseOAuthLoginActivity() {

    private val googleDriveService by lazy { GoogleDriveService(this) }

    override fun handleResult(data: Uri?) {
        val code = data?.getQueryParameter("code")
        val error = data?.getQueryParameter("error")

        when {
            code != null -> {
                lifecycleScope.launchIO {
                    try {
                        googleDriveService.handleAuthorizationCode(code)
                        withUIContext {
                            toast(stringResource(MR.strings.sync_google_sign_in_success))
                            returnToSettings()
                        }
                    } catch (e: Exception) {
                        withUIContext {
                            toast(
                                stringResource(
                                    MR.strings.sync_google_sign_in_failed,
                                    e.message.orEmpty(),
                                ),
                            )
                            returnToSettings()
                        }
                    }
                }
            }
            error != null -> {
                toast(stringResource(MR.strings.sync_google_sign_in_failed, error))
                returnToSettings()
            }
            else -> returnToSettings()
        }
    }
}
