package eu.kanade.tachiyomi.util.devicesync

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Minimal Base64 so the codec also works in plain JVM unit tests. */
object DeviceBase64 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val DECODE = ALPHABET.mapIndexed { index, c -> c to index }.toMap()

    fun encode(bytes: ByteArray): String {
        val out = StringBuilder((bytes.size + 2) / 3 * 4)
        var i = 0
        while (i + 2 < bytes.size) {
            val value = (bytes[i].toInt() and 0xff) shl 16 or
                ((bytes[i + 1].toInt() and 0xff) shl 8) or
                (bytes[i + 2].toInt() and 0xff)
            out.append(ALPHABET[value shr 18 and 0x3f])
            out.append(ALPHABET[value shr 12 and 0x3f])
            out.append(ALPHABET[value shr 6 and 0x3f])
            out.append(ALPHABET[value and 0x3f])
            i += 3
        }
        when (bytes.size - i) {
            1 -> {
                val value = (bytes[i].toInt() and 0xff) shl 16
                out.append(ALPHABET[value shr 18 and 0x3f])
                out.append(ALPHABET[value shr 12 and 0x3f])
                out.append("==")
            }
            2 -> {
                val value = (bytes[i].toInt() and 0xff) shl 16 or
                    ((bytes[i + 1].toInt() and 0xff) shl 8)
                out.append(ALPHABET[value shr 18 and 0x3f])
                out.append(ALPHABET[value shr 12 and 0x3f])
                out.append(ALPHABET[value shr 6 and 0x3f])
                out.append('=')
            }
        }
        return out.toString()
    }

    fun decode(text: String): ByteArray {
        val clean = text.trim().filter { it == '=' || it in DECODE }
        require(clean.length % 4 == 0) { "Invalid Base64 length" }
        val out = ByteArray(clean.length / 4 * 3)
        var outIndex = 0
        var i = 0
        while (i < clean.length) {
            val a = DECODE.getValue(clean[i])
            val b = DECODE.getValue(clean[i + 1])
            val c = if (clean[i + 2] == '=') 0 else DECODE.getValue(clean[i + 2])
            val d = if (clean[i + 3] == '=') 0 else DECODE.getValue(clean[i + 3])
            val value = a shl 18 or (b shl 12) or (c shl 6) or d
            if (outIndex < out.size) out[outIndex++] = (value shr 16 and 0xff).toByte()
            if (outIndex < out.size && clean[i + 2] != '=') {
                out[outIndex++] = (value shr 8 and 0xff).toByte()
            }
            if (outIndex < out.size && clean[i + 3] != '=') {
                out[outIndex++] = (value and 0xff).toByte()
            }
            i += 4
        }
        return out.copyOf(outIndex)
    }
}

/**
 * End-to-end encryption for library data. The key comes from the 8-digit session code and the
 * 10-character password shown by the first device; the password is never sent over the network.
 */
object DeviceSyncCrypto {
    private const val ITERATIONS = 120_000
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private val random = SecureRandom()

    fun deriveKey(code: String, password: String): SecretKeySpec {
        require(code.isNotBlank() && password.isNotBlank()) { "Missing pairing secret" }
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(
            password.toCharArray(),
            code.toByteArray(Charsets.UTF_8),
            ITERATIONS,
            256,
        )
        return SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
    }

    fun encrypt(plain: String, key: SecretKeySpec): Pair<String, String> {
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        return DeviceBase64.encode(iv) to DeviceBase64.encode(cipher.doFinal(plain.toByteArray()))
    }

    fun decrypt(iv: String, ciphertext: String, key: SecretKeySpec): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            key,
            GCMParameterSpec(TAG_BITS, DeviceBase64.decode(iv)),
        )
        return String(cipher.doFinal(DeviceBase64.decode(ciphertext)), Charsets.UTF_8)
    }

    /**
     * Pairing transcript MAC. AES-GCM already authenticates a message with the shared key, but it
     * does not bind that message to the identities and the nonces of this specific handshake. The
     * MAC does: a captured VERIFY cannot be presented as the answer to a different exchange, even
     * when both devices use the same code and password. Only bytes derived from the local secret
     * are used here; the password itself is never part of a message or a QR.
     */
    fun transcriptMac(key: SecretKeySpec, vararg parts: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.encoded, "HmacSHA256"))
        val transcript = parts.joinToString("\u0001")
        return DeviceBase64.encode(mac.doFinal(transcript.toByteArray(Charsets.UTF_8)))
    }

    /** Constant-time comparison; a blank MAC means "legacy peer", handled by the caller. */
    fun verifyTranscriptMac(key: SecretKeySpec, expected: String, vararg parts: String): Boolean {
        if (expected.isBlank()) return false
        val actual = transcriptMac(key, *parts)
        return MessageDigest.isEqual(
            actual.toByteArray(Charsets.UTF_8),
            expected.toByteArray(Charsets.UTF_8),
        )
    }

    /**
     * A retried handshake can produce several valid answers. Any recent nonce may be the one the
     * joiner just confirmed, so verify against all of them without leaking which one matched.
     */
    fun verifyTranscriptMacAny(
        key: SecretKeySpec,
        expected: String,
        candidates: Collection<String>,
        vararg parts: String,
    ): Boolean = candidates.any { candidate ->
        verifyTranscriptMac(key, expected, *(parts.toList() + candidate).toTypedArray())
    }
}
