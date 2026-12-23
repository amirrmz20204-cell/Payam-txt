package com.example.core.crypto

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays

/**
 * Cryptographic hygiene helpers for wiping sensitive key material from JVM heap
 * as aggressively as possible after use or during emergency panic wipe.
 *
 * SECURITY RATIONALE:
 * While the JVM GC may relocate copies before collection, explicit zeroing
 * dramatically reduces the exposure window against cold-boot or memory-dump attacks.
 */
object CryptoUtils {
    val secureRandom: SecureRandom = SecureRandom()

    fun wipe(bytes: ByteArray?) {
        if (bytes != null) {
            Arrays.fill(bytes, 0.toByte())
        }
    }

    fun wipe(chars: CharArray?) {
        if (chars != null) {
            Arrays.fill(chars, '\u0000')
        }
    }

    fun sha256(vararg parts: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        for (part in parts) {
            digest.update(part)
        }
        return digest.digest()
    }

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    /**
     * RFC 5869 HKDF-Extract + HKDF-Expand using HMAC-SHA256.
     */
    fun hkdfSha256(salt: ByteArray, ikm: ByteArray, info: ByteArray, length: Int): ByteArray {
        val actualSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(actualSalt, ikm)
        val result = ByteArray(length)
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val input = ByteArray(previous.size + info.size + 1)
            System.arraycopy(previous, 0, input, 0, previous.size)
            System.arraycopy(info, 0, input, previous.size, info.size)
            input[input.size - 1] = counter.toByte()
            previous = hmacSha256(prk, input)
            val copyLen = minOf(previous.size, length - offset)
            System.arraycopy(previous, 0, result, offset, copyLen)
            offset += copyLen
            counter++
        }
        wipe(prk)
        wipe(previous)
        return result
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean =
        MessageDigest.isEqual(a, b)

    fun randomBytes(size: Int): ByteArray = ByteArray(size).also { secureRandom.nextBytes(it) }

    fun ByteArray.toHex(): String {
        val hexChars = "0123456789abcdef"
        val out = CharArray(size * 2)
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            out[i * 2] = hexChars[v ushr 4]
            out[i * 2 + 1] = hexChars[v and 0x0F]
        }
        return String(out)
    }

    fun String.hexToBytes(): ByteArray {
        val clean = trim().lowercase()
        require(clean.length % 2 == 0) { "Invalid hex length" }
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(clean[i * 2], 16)
            val lo = Character.digit(clean[i * 2 + 1], 16)
            require(hi >= 0 && lo >= 0) { "Invalid hex character" }
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}
