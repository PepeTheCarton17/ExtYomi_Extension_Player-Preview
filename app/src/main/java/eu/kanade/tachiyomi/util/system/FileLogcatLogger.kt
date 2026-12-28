package eu.kanade.tachiyomi.util.system

import android.content.Context
import android.os.Process
import android.util.Log
import logcat.LogPriority
import logcat.LogcatLogger
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * [LogcatLogger] that appends the app's own log messages to a size-capped file in app storage.
 *
 * The system logcat ring buffer is shared with every other process and is easily flushed by
 * system spam, so app logs written there are often gone by the time a user exports them. This file
 * survives that and process death, and is included in "Share crash logs" (see CrashLogUtil).
 *
 * Writes happen on a dedicated thread. When [QUEUE_CAPACITY] messages are pending, new messages
 * are dropped (and the drop is recorded in the file) instead of blocking the caller.
 *
 * Ported from Animetail (Apache-2.0).
 */
class FileLogcatLogger(
    private val file: File,
    private val minPriority: LogPriority,
    private val maxFileBytes: Long = MAX_FILE_BYTES,
) : LogcatLogger {

    private class Entry(
        val timeMillis: Long,
        val priority: LogPriority,
        val threadName: String,
        val tag: String,
        val message: String,
    )

    private val queue = LinkedBlockingQueue<Entry>(QUEUE_CAPACITY)
    private val dropped = AtomicInteger()
    private val pid = Process.myPid()

    init {
        thread(name = "FileLogcatLogger", isDaemon = true) { writeLoop() }
    }

    override fun isLoggable(priority: LogPriority): Boolean =
        priority.priorityInt >= minPriority.priorityInt

    override fun log(priority: LogPriority, tag: String, message: String) {
        // mpv messages end with a line break of their own
        val text = message.trimEnd('\r', '\n')
        val entry = Entry(System.currentTimeMillis(), priority, Thread.currentThread().name, tag, text)
        if (!queue.offer(entry)) dropped.incrementAndGet()
    }

    private fun writeLoop() {
        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US)
        val logFile = RotatingLogFile(file, maxFileBytes)
        while (true) {
            val entry = queue.take()
            try {
                val droppedCount = dropped.getAndSet(0)
                if (droppedCount > 0) logFile.append("--- $droppedCount log messages dropped (queue full)\n")
                logFile.append(
                    "${dateFormat.format(Date(entry.timeMillis))} $pid ${entry.threadName} " +
                        "${entry.priority.name.first()}/${entry.tag}: ${entry.message}\n",
                )
                if (queue.isEmpty()) logFile.flush()
            } catch (e: IOException) {
                runCatching { logFile.close() }
                Log.w(TAG, "Failed to write app log file ${file.absolutePath}", e)
            }
        }
    }

    companion object {
        private const val TAG = "FileLogcatLogger"
        private const val QUEUE_CAPACITY = 10_000

        /** Each log file is capped at this size. */
        private const val MAX_FILE_BYTES = 2L * 1024 * 1024

        /**
         * How many full files are kept besides the current one. With verbose logging, player
         * output can fill a file in minutes, and a failure is often only looked at later.
         */
        internal const val ROTATED_FILES = 4

        /**
         * How much of the log goes into a shared crash log: enough for the recent history while
         * keeping the file under common upload limits.
         */
        private const val SHARED_BYTES = 2L * 1024 * 1024

        /** Crash reports only include the most recent day of logs, not days of old sessions. */
        internal const val SHARED_MAX_AGE_MILLIS = 24L * 60 * 60 * 1000

        fun currentFile(context: Context): File = File(context.filesDir, "logs/app.log")

        /** The [n]th most recent full file: app.log.1 is the newest. */
        private fun rotatedFile(current: File, n: Int): File = File("${current.path}.$n")

        /** Log files from oldest to newest. */
        fun logFiles(context: Context): List<File> = logFiles(currentFile(context))

        internal fun logFiles(current: File): List<File> {
            val rotated = (ROTATED_FILES downTo 1).map { rotatedFile(current, it) }
            return (rotated + current).filter(File::exists)
        }

        /** Makes [current] the newest rotated file, dropping the oldest one. */
        internal fun rotate(current: File) {
            rotatedFile(current, ROTATED_FILES).delete()
            for (n in ROTATED_FILES - 1 downTo 1) {
                val older = rotatedFile(current, n)
                if (older.exists() && !older.renameTo(rotatedFile(current, n + 1))) older.delete()
            }
            if (!current.renameTo(rotatedFile(current, 1))) current.delete()
        }

        /**
         * Empties the log. The current file is truncated rather than deleted: the writer keeps it
         * open in append mode, so its next write lands at the new end.
         */
        fun clear(context: Context) {
            val current = currentFile(context)
            (1..ROTATED_FILES).forEach { rotatedFile(current, it).delete() }
            if (current.exists()) RandomAccessFile(current, "rw").use { it.setLength(0) }
        }

        /**
         * Writes the recent part of the log to [out]: entries newer than [SHARED_MAX_AGE_MILLIS]
         * and at most [SHARED_BYTES], keeping whole log entries (never cutting a header from its
         * stack trace). The writer thread may rotate the files meanwhile: missing files are
         * skipped.
         */
        fun copyForSharing(context: Context, out: OutputStream) {
            copyRecent(
                files = logFiles(context),
                maxBytes = SHARED_BYTES,
                maxAgeMillis = SHARED_MAX_AGE_MILLIS,
                nowMillis = System.currentTimeMillis(),
                out = out,
            )
        }

        /**
         * Writes [files] (oldest first) to [out], keeping only entries whose header timestamp is
         * within [maxAgeMillis] of [nowMillis] and trimming the oldest whole entries to fit
         * [maxBytes]. Lines without a header (stack traces, dropped-message notices) stay attached
         * to the entry before them.
         */
        internal fun copyRecent(
            files: List<File>,
            maxBytes: Long,
            maxAgeMillis: Long,
            nowMillis: Long,
            out: OutputStream,
        ) {
            val cutoff = nowMillis - maxAgeMillis
            val entries = ArrayDeque<ByteArray>()
            var keptBytes = 0L
            var current = StringBuilder()
            var currentTimestamp: Long? = null
            val timestampFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).apply {
                isLenient = false
            }

            fun flushEntry() {
                if (current.isEmpty()) return
                val bytes = current.toString().toByteArray(Charsets.UTF_8)
                current = StringBuilder()
                val timestamp = currentTimestamp
                if (timestamp != null && timestamp < cutoff) return
                entries.addLast(bytes)
                keptBytes += bytes.size
                while (keptBytes > maxBytes && entries.size > 1) {
                    keptBytes -= entries.removeFirst().size
                }
            }

            for (file in files) {
                val input = try {
                    FileInputStream(file)
                } catch (_: FileNotFoundException) {
                    continue
                }
                input.bufferedReader(Charsets.UTF_8).use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        val timestamp = parseEntryTimestamp(line, timestampFormat)
                        if (timestamp != null) {
                            flushEntry()
                            currentTimestamp = timestamp
                        }
                        current.append(line).append('\n')
                    }
                }
                flushEntry()
                currentTimestamp = null
            }
            entries.forEach { out.write(it) }
        }

        private fun parseEntryTimestamp(line: String, format: SimpleDateFormat): Long? {
            // "2026-12-24 01:07:31.944 -0600 12345 thread E/Tag: message"
            if (line.length < 30 || line[29] != ' ') return null
            if (line[4] != '-' ||
                line[7] != '-' ||
                line[10] != ' ' ||
                line[13] != ':' ||
                line[16] != ':' ||
                line[19] != '.' ||
                line[23] != ' '
            ) {
                return null
            }
            if (line[24] != '+' && line[24] != '-') return null
            return try {
                format.parse(line.substring(0, 29))?.time
            } catch (_: ParseException) {
                null
            }
        }
    }
}

/**
 * The current log file, rotated as soon as it holds more than [maxBytes] rather than when the
 * writer is idle, so a burst of messages can't grow it past the cap. Used by the writer thread only.
 */
internal class RotatingLogFile(
    private val file: File,
    private val maxBytes: Long,
) : Closeable {

    private var out: OutputStream? = null

    /** Bytes in [file], counted as they are written. */
    private var length = 0L

    fun append(text: String) {
        val stream = out ?: open()
        val bytes = text.encodeToByteArray()
        stream.write(bytes)
        length += bytes.size
        if (length > maxBytes) {
            stream.flush()
            // The file may have been emptied by someone else meanwhile, so go by its real size
            length = file.length()
            if (length > maxBytes) {
                close()
                FileLogcatLogger.rotate(file)
            }
        }
    }

    fun flush() {
        out?.flush()
    }

    override fun close() {
        val stream = out ?: return
        out = null
        stream.close()
    }

    private fun open(): OutputStream {
        file.parentFile?.mkdirs()
        length = file.length()
        return FileOutputStream(file, true).buffered().also { out = it }
    }
}
