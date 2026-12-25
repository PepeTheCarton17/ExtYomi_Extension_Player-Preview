package eu.kanade.tachiyomi.crash

import android.content.Context
import android.content.Intent
import android.os.Process
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.time.OffsetDateTime
import java.time.ZoneId

class GlobalExceptionHandler private constructor(
    private val applicationContext: Context,
    private val defaultHandler: Thread.UncaughtExceptionHandler,
    private val activityToBeLaunched: Class<*>,
) : Thread.UncaughtExceptionHandler {

    override fun uncaughtException(thread: Thread, exception: Throwable) {
        logcat(priority = LogPriority.ERROR, throwable = exception)
        val details = buildCrashDetails(thread, exception)
        runCatching { writeCrashDetails(applicationContext, details) }
        launchActivity(applicationContext, activityToBeLaunched, details)
        defaultHandler.uncaughtException(thread, exception)
    }

    private fun buildCrashDetails(thread: Thread, exception: Throwable): String = buildString {
        appendLine("Crash time: ${OffsetDateTime.now(ZoneId.systemDefault())}")
        appendLine("Process: ${applicationContext.packageName} (pid ${Process.myPid()})")
        appendLine("Thread: ${thread.name}")
        append(CrashContext.describe())
        appendLine()
        append(exception.stackTraceToString())
    }

    private fun launchActivity(
        applicationContext: Context,
        activity: Class<*>,
        details: String,
    ) {
        val intent = Intent(applicationContext, activity).apply {
            // Keep the full report in the app files directory: large stack traces can exceed
            // Android's binder transaction limit if passed only through the Intent extra.
            putExtra(INTENT_EXTRA, details.take(MAX_INTENT_DETAILS))
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        applicationContext.startActivity(intent)
    }

    companion object {
        private const val INTENT_EXTRA = "Throwable"
        private const val CRASH_FILE_NAME = "last_crash.txt"
        private const val MAX_INTENT_DETAILS = 32_000

        fun initialize(
            applicationContext: Context,
            activityToBeLaunched: Class<*>,
        ) {
            val handler = GlobalExceptionHandler(
                applicationContext,
                Thread.getDefaultUncaughtExceptionHandler() as Thread.UncaughtExceptionHandler,
                activityToBeLaunched,
            )
            Thread.setDefaultUncaughtExceptionHandler(handler)
        }

        fun getCrashDetailsFromIntent(context: Context, intent: Intent): String? {
            val file = crashFile(context)
            val fromFile = runCatching {
                if (file.isFile) file.readText() else null
            }.getOrNull()
            if (!fromFile.isNullOrBlank()) return fromFile
            return intent.getStringExtra(INTENT_EXTRA)
        }

        private fun crashFile(context: Context): File =
            File(context.filesDir, CRASH_FILE_NAME)

        private fun writeCrashDetails(context: Context, details: String): File {
            val file = crashFile(context)
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(details)
            if (!temp.renameTo(file)) {
                temp.copyTo(file, overwrite = true)
                temp.delete()
            }
            return file
        }
    }
}
