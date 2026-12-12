package eu.kanade.tachiyomi.util.system

import logcat.LogPriority
import logcat.LogcatLogger

/**
 * Hides credentials before a log line reaches a file or the system log. Extensions, trackers and
 * the sync layer all put URLs, headers and tokens in their messages, and those logs are meant to
 * be shared when reporting a problem.
 */
object LogRedactor {

    private const val MASK = "***"

    private val HEADER = Regex(
        """(?i)(?<![?&"])\b(authorization|proxy-authorization|cookie|set-cookie|token|access[-_]token|x[-_]token|x[-_]auth[-_]token|x[-_]api[-_]token|api[-_]?key|session|password|secret|signature|x[-_]csrf[-_]token|x[-_]xsrf[-_]token)\s*[:=]\s*([^\r\n]+)""",
    )
    private val BEARER = Regex("""(?i)\b(bearer|basic)\s+[A-Za-z0-9._~+/=-]+""")
    private val QUERY = Regex(
        """(?i)([?&](?:token|access_token|refresh_token|id_token|api_key|apikey|key|secret|password|pass|signature|sig|auth|code)=)([^&\s"']+)""",
    )
    private val JSON_FIELD = Regex(
        """(?i)"(token|access_token|refresh_token|id_token|api_key|apikey|password|secret|client_secret|session|signature)"\s*:\s*"[^"]*"""",
    )
    private val USER_INFO = Regex("""(?i)(https?://)[^/@\s]+@""")

    fun redact(message: String): String {
        if (message.isEmpty()) return message
        var redacted = message
        redacted = HEADER.replace(redacted) { match -> "${match.groupValues[1]}: $MASK" }
        redacted = BEARER.replace(redacted) { match -> "${match.groupValues[1]} $MASK" }
        redacted = QUERY.replace(redacted) { match -> match.groupValues[1] + MASK }
        redacted = JSON_FIELD.replace(redacted) { match -> "\"${match.groupValues[1]}\":\"$MASK\"" }
        redacted = USER_INFO.replace(redacted) { match -> "${match.groupValues[1]}$MASK@" }
        return redacted
    }
}

/** Wraps a [LogcatLogger] and redacts each message when [enabled] returns true. */
class RedactingLogcatLogger(
    private val delegate: LogcatLogger,
    private val enabled: () -> Boolean,
) : LogcatLogger {

    override fun isLoggable(priority: LogPriority): Boolean = delegate.isLoggable(priority)

    override fun log(priority: LogPriority, tag: String, message: String) {
        delegate.log(priority, tag, if (enabled()) LogRedactor.redact(message) else message)
    }
}

/** Sends each message to every logger that accepts its priority (logcat 0.1 has no logger list). */
class CompositeLogcatLogger(private val loggers: List<LogcatLogger>) : LogcatLogger {

    override fun isLoggable(priority: LogPriority): Boolean = loggers.any { it.isLoggable(priority) }

    override fun log(priority: LogPriority, tag: String, message: String) {
        loggers.forEach { logger ->
            if (logger.isLoggable(priority)) logger.log(priority, tag, message)
        }
    }
}

/** Drops messages while [enabled] is false, e.g. the persistent log during incognito mode. */
class ConditionalLogcatLogger(
    private val delegate: LogcatLogger,
    private val enabled: () -> Boolean,
) : LogcatLogger {

    override fun isLoggable(priority: LogPriority): Boolean = enabled() && delegate.isLoggable(priority)

    override fun log(priority: LogPriority, tag: String, message: String) {
        if (enabled()) delegate.log(priority, tag, message)
    }
}
