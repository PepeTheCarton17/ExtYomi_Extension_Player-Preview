package eu.kanade.tachiyomi.data.watchparty.room

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.util.Base64

/**
 * The small picture that represents a participant in a watch party.
 *
 * It travels base64-encoded in its own message, never inside the room snapshot: the room is
 * re-sent on every status change and an avatar per participant would blow past the encrypted
 * frame limit. Images are always recompressed as square JPEGs and capped in size, and anything
 * received from another device is validated before being stored or drawn.
 */
object PartyAvatar {
    const val MAX_ENCODED_LENGTH = 22_000
    const val MAX_RAW_BYTES = 16 * 1024
    private const val TARGET_SIZE = 192
    private const val MIN_SIZE = 96
    private const val MAX_SOURCE_PIXELS = 250_000_000L
    private val JPEG_MAGIC = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())

    /** Returns the canonical base64 encoding, or null when [raw] isn't one of our small JPEGs. */
    fun clean(raw: String?): String? {
        if (raw.isNullOrEmpty() || raw.length > MAX_ENCODED_LENGTH) return null
        val bytes = try {
            Base64.getDecoder().decode(raw)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (bytes.size !in JPEG_MAGIC.size..MAX_RAW_BYTES) return null
        if (!bytes.startsWith(JPEG_MAGIC)) return null
        return Base64.getEncoder().encodeToString(bytes)
    }

    /** Decodes, center-crops and recompresses a picture chosen by the user. Null when it can't be used. */
    fun encodeFromUri(context: Context, uri: Uri): String? = runCatching { encode(context, uri) }.getOrNull()

    private fun encode(context: Context, uri: Uri): String? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = resolver.openInputStream(uri) ?: return null
        // With inJustDecodeBounds, decodeStream only fills [bounds] and always returns null,
        // so its result must not be checked here.
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0 || width.toLong() * height > MAX_SOURCE_PIXELS) return null

        var sample = 1
        while (width / sample > SOURCE_LIMIT || height / sample > SOURCE_LIMIT) sample *= 2
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val source = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: return null
        val cropped = try {
            centerSquare(source, TARGET_SIZE)
        } finally {
            source.recycle()
        }
        var current = cropped
        var size = TARGET_SIZE
        try {
            while (true) {
                compress(current)?.let { return it }
                if (size <= MIN_SIZE) return null
                size = size * 3 / 4
                val smaller = Bitmap.createScaledBitmap(current, size, size, true)
                if (smaller !== current) current.recycle()
                current = smaller
            }
        } finally {
            if (!current.isRecycled) current.recycle()
        }
    }

    private fun centerSquare(source: Bitmap, size: Int): Bitmap {
        val side = minOf(source.width, source.height)
        val left = (source.width - side) / 2
        val top = (source.height - side) / 2
        val target = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(target)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        canvas.drawBitmap(
            source,
            Rect(left, top, left + side, top + side),
            Rect(0, 0, size, size),
            paint,
        )
        return target
    }

    private fun compress(bitmap: Bitmap): String? {
        for (quality in QUALITIES) {
            val output = ByteArrayOutputStream()
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)) continue
            val bytes = output.toByteArray()
            if (bytes.size <= MAX_RAW_BYTES) return Base64.getEncoder().encodeToString(bytes)
        }
        return null
    }

    private fun ByteArray.startsWith(prefix: ByteArray): Boolean =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    private const val SOURCE_LIMIT = 1024
    private val QUALITIES = intArrayOf(82, 70, 58)
}
