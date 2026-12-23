package com.example.core.crypto

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encryption primitives for passcode-protected channels and group sender-key distribution.
 *
 * SECURITY RATIONALE:
 * - Password-protected channels derive a 256-bit key using Argon2id (memory-hard,
 *   side-channel-resistant KDF) so offline brute-force attacks against leaked relay blobs
 *   are computationally expensive even on GPU clusters.
 * - Memory parameter is tuned to 32 MiB (safe against Android LMK on mid-range phones
 *   while remaining strong against cracking).
 * - Content is encrypted with AES-256-GCM using a fresh 96-bit CSPRNG nonce per message
 *   and authenticated with Associated Data (AAD) binding the channel ID and key version.
 */
object ChannelCrypto {

    private const val ARGON2_MEMORY_KB = 32 * 1024 // 32 MiB
    private const val ARGON2_ITERATIONS = 3
    private const val ARGON2_PARALLELISM = 1
    private const val KEY_LENGTH_BYTES = 32
    private const val GCM_NONCE_BYTES = 12
    private const val GCM_TAG_BITS = 128

    /**
     * Generates a fresh 256-bit group sender key. Distributed to members solely over
     * pairwise Signal sessions and rotated whenever group membership changes.
     */
    fun generateGroupKey(): ByteArray = CryptoUtils.randomBytes(KEY_LENGTH_BYTES)

    fun generateSalt(): ByteArray = CryptoUtils.randomBytes(16)

    /**
     * Derives a 256-bit AES key from a channel passcode using Argon2id.
     */
    fun derivePasscodeKey(
        passcode: CharArray,
        salt: ByteArray,
        memoryKb: Int = ARGON2_MEMORY_KB,
        iterations: Int = ARGON2_ITERATIONS,
        parallelism: Int = ARGON2_PARALLELISM
    ): ByteArray {
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withSalt(salt)
            .withMemoryAsKB(memoryKb)
            .withIterations(iterations)
            .withParallelism(parallelism)
            .build()

        val generator = Argon2BytesGenerator()
        generator.init(params)
        val out = ByteArray(KEY_LENGTH_BYTES)
        generator.generateBytes(passcode, out)
        return out
    }

    /**
     * Encrypts channel payload using AES-256-GCM. Output format: [12-byte nonce][ciphertext+tag].
     */
    fun encryptAesGcm(
        key: ByteArray,
        plaintext: ByteArray,
        associatedData: ByteArray = ByteArray(0)
    ): ByteArray {
        require(key.size == KEY_LENGTH_BYTES) { "AES-256-GCM requires a 32-byte key" }
        val nonce = CryptoUtils.randomBytes(GCM_NONCE_BYTES)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
        if (associatedData.isNotEmpty()) {
            cipher.updateAAD(associatedData)
        }
        val ciphertext = cipher.doFinal(plaintext)
        return ByteArray(nonce.size + ciphertext.size).also {
            System.arraycopy(nonce, 0, it, 0, nonce.size)
            System.arraycopy(ciphertext, 0, it, nonce.size, ciphertext.size)
        }
    }

    /**
     * Decrypts [12-byte nonce][ciphertext+tag] using AES-256-GCM, authenticating AAD.
     * Throws AEADBadTagException if passcode is wrong or ciphertext/AAD was tampered.
     */
    fun decryptAesGcm(
        key: ByteArray,
        sealedPayload: ByteArray,
        associatedData: ByteArray = ByteArray(0)
    ): ByteArray {
        require(key.size == KEY_LENGTH_BYTES) { "AES-256-GCM requires a 32-byte key" }
        require(sealedPayload.size > GCM_NONCE_BYTES + (GCM_TAG_BITS / 8)) {
            "Sealed payload too short"
        }
        val nonce = sealedPayload.copyOfRange(0, GCM_NONCE_BYTES)
        val ciphertext = sealedPayload.copyOfRange(GCM_NONCE_BYTES, sealedPayload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
        if (associatedData.isNotEmpty()) {
            cipher.updateAAD(associatedData)
        }
        return cipher.doFinal(ciphertext)
    }

    /**
     * Creates a non-reversible verifier tag proving a user entered the right channel passcode
     * without storing the passcode or raw derived key on disk.
     */
    fun createPasscodeVerifier(key: ByteArray, channelId: String): ByteArray =
        CryptoUtils.hkdfSha256(
            salt = channelId.toByteArray(Charsets.UTF_8),
            ikm = key,
            info = "gereh-channel-verifier-v1".toByteArray(Charsets.UTF_8),
            length = 32
        )
}
