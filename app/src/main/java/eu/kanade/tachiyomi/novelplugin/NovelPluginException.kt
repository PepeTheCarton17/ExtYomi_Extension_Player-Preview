package eu.kanade.tachiyomi.novelplugin

/**
 * Raised for any recoverable problem with a JavaScript novel plugin: invalid metadata,
 * checksum mismatch, download failure or a plugin that does not answer in time.
 */
class NovelPluginException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

internal fun pluginRequire(condition: Boolean, message: () -> String) {
    if (!condition) throw NovelPluginException(message())
}

internal fun pluginFailure(message: String): Nothing = throw NovelPluginException(message)
