package eu.kanade.tachiyomi.data.sync.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.google.api.client.auth.oauth2.TokenResponseException
import com.google.api.client.googleapis.auth.oauth2.GoogleAuthorizationCodeFlow
import com.google.api.client.googleapis.auth.oauth2.GoogleAuthorizationCodeTokenRequest
import com.google.api.client.googleapis.auth.oauth2.GoogleClientSecrets
import com.google.api.client.googleapis.auth.oauth2.GoogleCredential
import com.google.api.client.http.javanet.NetHttpTransport
import com.google.api.client.json.JsonFactory
import com.google.api.client.json.jackson2.JacksonFactory
import com.google.api.services.drive.Drive
import com.google.api.services.drive.DriveScopes
import eu.kanade.domain.sync.SyncPreferences
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.FileNotFoundException
import java.io.IOException
import java.io.StringReader

/**
 * OAuth and Drive client bootstrap for the cloud sync.
 *
 * The OAuth client configuration is intentionally not shipped in the APK: the user pastes the
 * "installed app" client JSON in the settings screen (stored in
 * [SyncPreferences.googleDriveClientSecretsJson]). For development builds an optional
 * `assets/client_secrets.json` is used as a fallback. When neither exists the UI reports that
 * Google Drive is not configured instead of crashing.
 */
class GoogleDriveService(
    private val context: Context,
    private val syncPreferences: SyncPreferences = Injekt.get<SyncPreferences>(),
) {
    // JacksonFactory is deprecated upstream, but replacing it requires google-http-client-gson,
    // which is not on the app's classpath (and no new dependencies are allowed here).
    @Suppress("DEPRECATION")
    private val jsonFactory: JsonFactory = JacksonFactory.getDefaultInstance()
    private val transport = NetHttpTransport()

    private var cachedRawJson: String? = null
    private var cachedSecrets: GoogleClientSecrets? = null

    var driveService: Drive? = null
        private set

    fun isConfigured(): Boolean = loadClientSecrets() != null

    fun hasSession(): Boolean = syncPreferences.googleDriveRefreshToken().get().isNotBlank()

    fun getSignInIntent(): Intent? {
        val authorizationUrl = generateAuthorizationUrl() ?: return null
        return Intent(Intent.ACTION_VIEW).apply {
            data = Uri.parse(authorizationUrl)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun signOut() {
        syncPreferences.googleDriveAccessToken().set("")
        syncPreferences.googleDriveRefreshToken().set("")
        driveService = null
    }

    suspend fun refreshToken() {
        val secrets = loadClientSecrets()
            ?: throw IllegalStateException(context.stringResource(MR.strings.sync_google_not_configured))

        val refreshToken = syncPreferences.googleDriveRefreshToken().get()
        if (refreshToken.isBlank()) {
            throw IllegalStateException(context.stringResource(MR.strings.sync_google_not_signed_in))
        }

        val credential = GoogleCredential.Builder()
            .setTransport(transport)
            .setJsonFactory(jsonFactory)
            .setClientSecrets(secrets)
            .build()
        credential.refreshToken = refreshToken

        try {
            credential.refreshToken()
        } catch (e: TokenResponseException) {
            throw IllegalStateException(
                e.details?.error?.let { error -> context.stringResource(MR.strings.sync_google_token_error, error) }
                    ?: context.stringResource(MR.strings.sync_google_not_signed_in),
                e,
            )
        } catch (e: IOException) {
            throw IllegalStateException(
                context.stringResource(MR.strings.sync_google_token_error, e.message.orEmpty()),
                e,
            )
        }

        val accessToken = credential.accessToken
            ?: throw IllegalStateException(context.stringResource(MR.strings.sync_google_not_signed_in))
        syncPreferences.googleDriveAccessToken().set(accessToken)
        driveService = buildDrive(credential)
    }

    suspend fun handleAuthorizationCode(code: String) {
        val secrets = loadClientSecrets()
            ?: throw IllegalStateException(context.stringResource(MR.strings.sync_google_not_configured))
        val details = secrets.installed ?: secrets.web
            ?: throw IllegalStateException(context.stringResource(MR.strings.sync_google_client_json_invalid))

        val tokenResponse = GoogleAuthorizationCodeTokenRequest(
            transport,
            jsonFactory,
            details.clientId,
            details.clientSecret,
            code,
            REDIRECT_URI,
        )
            .setGrantType("authorization_code")
            .execute()

        val accessToken = tokenResponse.accessToken
            ?: throw IllegalStateException(context.stringResource(MR.strings.sync_google_not_signed_in))
        val refreshToken = tokenResponse.refreshToken
            ?: syncPreferences.googleDriveRefreshToken().get()

        syncPreferences.googleDriveAccessToken().set(accessToken)
        syncPreferences.googleDriveRefreshToken().set(refreshToken)

        val credential = GoogleCredential.Builder()
            .setTransport(transport)
            .setJsonFactory(jsonFactory)
            .setClientSecrets(secrets)
            .build()
        credential.accessToken = accessToken
        credential.refreshToken = refreshToken
        driveService = buildDrive(credential)
    }

    private fun generateAuthorizationUrl(): String? {
        val secrets = loadClientSecrets() ?: return null
        val flow = GoogleAuthorizationCodeFlow.Builder(
            transport,
            jsonFactory,
            secrets,
            SCOPES,
        )
            .setAccessType("offline")
            .build()

        val url = flow.newAuthorizationUrl()
            .setRedirectUri(REDIRECT_URI)
        url.put("prompt", "consent")
        return url.build()
    }

    private fun buildDrive(credential: GoogleCredential): Drive {
        return Drive.Builder(transport, jsonFactory, credential)
            .setApplicationName(context.stringResource(MR.strings.app_name))
            .build()
    }

    @Synchronized
    private fun loadClientSecrets(): GoogleClientSecrets? {
        val raw = resolveRawJson() ?: return null
        if (raw == cachedRawJson) {
            return cachedSecrets
        }

        val secrets = try {
            GoogleClientSecrets.load(jsonFactory, StringReader(raw))
        } catch (_: Exception) {
            // Malformed user-provided JSON must not crash the settings screen.
            null
        }

        cachedRawJson = raw
        cachedSecrets = secrets
        return secrets
    }

    private fun resolveRawJson(): String? {
        val fromPreference = syncPreferences.googleDriveClientSecretsJson().get()
        if (fromPreference.isNotBlank()) {
            return fromPreference
        }

        return try {
            context.assets.open(CLIENT_SECRETS_ASSET).bufferedReader().use { it.readText() }
        } catch (_: FileNotFoundException) {
            null
        } catch (_: IOException) {
            null
        }
    }

    companion object {
        /**
         * Must match the redirect URI registered for the OAuth client and the intent filter in
         * AndroidManifest.xml.
         */
        const val REDIRECT_URI = "com.pepethecarton17.extyomi.oauth:/oauth2redirect"

        private const val CLIENT_SECRETS_ASSET = "client_secrets.json"

        private val SCOPES = listOf(
            DriveScopes.DRIVE_FILE,
            DriveScopes.DRIVE_APPDATA,
        )
    }
}
