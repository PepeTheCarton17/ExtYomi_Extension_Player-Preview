package eu.kanade.presentation.util

import android.content.Context
import aniyomi.core.common.torrent.DisabledTorrServerException
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.util.system.isOnline
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.items.chapter.model.NoChaptersException
import tachiyomi.domain.items.episode.model.NoEpisodesException
import tachiyomi.domain.source.anime.model.AnimeSourceNotInstalledException
import tachiyomi.domain.source.manga.model.SourceNotInstalledException
import tachiyomi.i18n.MR
import tachiyomi.i18n.aniyomi.AYMR
import java.net.UnknownHostException

context(Context)
val Throwable.formattedMessage: String
    get() {
        if (isCloudflareChallenge()) {
            return stringResource(AYMR.strings.novel_plugin_cloudflare)
        }
        when (this) {
            is DisabledTorrServerException -> return stringResource(AYMR.strings.torrserver_disabled)
            is HttpException -> return stringResource(MR.strings.exception_http, code)
            is UnknownHostException -> {
                return if (!isOnline()) {
                    stringResource(MR.strings.exception_offline)
                } else {
                    stringResource(MR.strings.exception_unknown_host, message ?: "")
                }
            }
            is NoChaptersException, is NoEpisodesException -> return stringResource(
                MR.strings.no_results_found,
            )
            is SourceNotInstalledException, is AnimeSourceNotInstalledException -> return stringResource(
                MR.strings.loader_not_implemented_error,
            )
        }
        val raw = message.orEmpty().removePrefix("LuaError: ").trim()
        return when (val className = this::class.simpleName) {
            "Exception", "IOException", "LuaError", "NovelPluginException" ->
                raw.ifBlank { className.orEmpty() }
            else -> if (raw.isBlank()) className.orEmpty() else "$className: $raw"
        }
    }

/** Cloudflare challenges surface as LuaError/IOException around the interceptor's message. */
context(Context)
private fun Throwable.isCloudflareChallenge(): Boolean {
    val interceptorMessage = stringResource(MR.strings.information_cloudflare_bypass_failure)
    var current: Throwable? = this
    var depth = 0
    while (current != null && depth < 8) {
        val text = current.message.orEmpty()
        if (text.contains("cloudflare", ignoreCase = true) ||
            text.contains("just a moment", ignoreCase = true) ||
            text.contains("cf_chl", ignoreCase = true) ||
            text.contains("challenge-platform", ignoreCase = true) ||
            text.contains(interceptorMessage, ignoreCase = true)
        ) {
            return true
        }
        current = current.cause
        depth++
    }
    return false
}
