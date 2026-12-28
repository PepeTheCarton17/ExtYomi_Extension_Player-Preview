package eu.kanade.tachiyomi.network

import eu.kanade.tachiyomi.util.system.WebViewUtil
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

class NetworkPreferences(
    private val preferenceStore: PreferenceStore,
    private val verboseLogging: Boolean = false,
) {

    fun verboseLogging(): Preference<Boolean> {
        return preferenceStore.getBoolean("verbose_logging", verboseLogging)
    }

    fun redactSensitiveHeaders(): Preference<Boolean> {
        return preferenceStore.getBoolean("redact_sensitive_headers", true)
    }

    fun dohProvider(): Preference<Int> {
        return preferenceStore.getInt("doh_provider", -1)
    }

    fun dohCustomUrl(): Preference<String> {
        return preferenceStore.getString("doh_custom_url", "")
    }

    fun dohCustomBootstrap(): Preference<String> {
        return preferenceStore.getString("doh_custom_bootstrap", "")
    }

    fun defaultUserAgent(): Preference<String> {
        return preferenceStore.getString(
            "default_user_agent",
            WebViewUtil.getDefaultUserAgent(),
        )
    }
}
