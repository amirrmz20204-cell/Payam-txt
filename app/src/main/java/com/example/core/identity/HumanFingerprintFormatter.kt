package com.example.core.identity

import com.example.core.crypto.CryptoUtils
import com.example.core.crypto.CryptoUtils.toHex
import java.nio.ByteBuffer

/**
 * Generates human-readable peer fingerprints like "علی·4821" and 60-digit Signal-style
 * safety numbers derived deterministically from cryptographic identity public keys.
 *
 * SECURITY RATIONALE:
 * - No phone numbers, no emails, no usernames registered on a central server.
 * - The 4-digit suffix gives users instant visual recognition without exposing full keys.
 * - The 60-digit safety number allows out-of-band (in-person / QR) verification to detect
 *   active man-in-the-middle (MitM) attacks and warns loudly if a peer's identity key changes.
 */
object HumanFingerprintFormatter {

    /**
     * Produces "name·4821" from a local alias and the peer's public key bytes.
     */
    fun formatHumanTag(alias: String, publicKeyBytes: ByteArray): String {
        val cleanAlias = alias.trim().ifBlank { "گره" }.take(20)
        val digest = CryptoUtils.sha256(publicKeyBytes)
        val code = (ByteBuffer.wrap(digest, 0, 4).int and 0x7FFFFFFF) % 10000
        return "$cleanAlias·${code.toString().padStart(4, '0')}"
    }

    /**
     * Produces a compact hex short-ID (8 bytes / 16 hex chars) for routing tables & UI badges.
     */
    fun formatShortId(publicKeyBytes: ByteArray): String =
        CryptoUtils.sha256(publicKeyBytes).copyOfRange(0, 8).toHex()

    /**
     * Computes a symmetric 60-digit safety number (12 groups of 5 digits) independent of
     * which peer is local vs. remote (sorted lexicographically before hashing).
     */
    fun computeSafetyNumber(localIdentityKey: ByteArray, remoteIdentityKey: ByteArray): String {
        val localDigest = iterativeHash(localIdentityKey)
        val remoteDigest = iterativeHash(remoteIdentityKey)
        val ordered = if (localDigest.toHex() <= remoteDigest.toHex()) {
            listOf(localDigest, remoteDigest)
        } else {
            listOf(remoteDigest, localDigest)
        }
        val combined = CryptoUtils.sha256(ordered[0], ordered[1])
        val partA = digestTo30Digits(combined.copyOfRange(0, 16), ordered[0])
        val partB = digestTo30Digits(combined.copyOfRange(16, 32), ordered[1])
        val all60 = partA + partB
        return all60.chunked(5).joinToString(" ")
    }

    /**
     * Key-stretching fingerprint iteration to raise cost of safety-number collision attacks.
     */
    private fun iterativeHash(key: ByteArray): ByteArray {
        var acc = CryptoUtils.sha256(byteArrayOf(0x00, 0x01), key)
        repeat(1024) {
            acc = CryptoUtils.sha256(acc, key)
        }
        return acc
    }

    private fun digestTo30Digits(seed: ByteArray, keyDigest: ByteArray): String {
        val sb = StringBuilder(30)
        var block = CryptoUtils.sha256(seed, keyDigest)
        var i = 0
        repeat(6) {
            if (i + 4 > block.size) {
                block = CryptoUtils.sha256(block)
                i = 0
            }
            val num = (ByteBuffer.wrap(block, i, 4).int.toLong() and 0xFFFFFFFFL) % 100000L
            sb.append(num.toString().padStart(5, '0'))
            i += 4
        }
        return sb.toString()
    }

    /**
     * Computes a deterministic ephemeral routing ID for a given time epoch and geohash zone.
     *
     * SECURITY RATIONALE:
     * Prevents passive observers from correlating long-term static identity keys across
     * BLE broadcasts or relay metadata over time.
     */
    fun deriveEphemeralRoutingId(
        staticPublicKey: ByteArray,
        geohashZone: String,
        epochWindowSeconds: Long = System.currentTimeMillis() / (15 * 60 * 1000L) // rotates every 15 min
    ): ByteArray {
        val epochBytes = ByteBuffer.allocate(8).putLong(epochWindowSeconds).array()
        return CryptoUtils.hkdfSha256(
            salt = geohashZone.toByteArray(Charsets.UTF_8),
            ikm = staticPublicKey,
            info = "gereh-ephemeral-route-v1".toByteArray(Charsets.UTF_8) + epochBytes,
            length = 8
        )
    }
}

/**
 * Tracks a peer's pinned identity key and flags any unexpected rotation.
 */
data class SafetyVerificationState(
    val peerId: String,
    val expectedIdentityKeyHex: String,
    val currentIdentityKeyHex: String,
    val isManuallyVerified: Boolean,
    val safetyNumber: String
) {
    val hasKeyChanged: Boolean
        get() = expectedIdentityKeyHex.isNotEmpty() &&
            !expectedIdentityKeyHex.equals(currentIdentityKeyHex, ignoreCase = true)
}
