package com.example.core.crypto

import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.generators.X25519KeyPairGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV
import org.bouncycastle.crypto.params.X25519KeyGenerationParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Noise Protocol Framework implementation: `Noise_XX_25519_ChaChaPoly_SHA256`
 * built exclusively on audited BouncyCastle primitives (RFC 7748 X25519 + RFC 8439 ChaCha20-Poly1305 + SHA-256).
 *
 * SECURITY RATIONALE:
 * - Used for private 1:1 sessions over BLE Mesh where no central PreKey server exists.
 * - Pattern XX provides mutual authentication of both peers' static X25519 keys with
 *   forward secrecy (ephemeral `e` keys generated freshly per session) and identity hiding
 *   (static keys are transmitted only after `ee` encryption is established).
 * - Every transport frame is authenticated with ChaCha20-Poly1305 and strictly incrementing
 *   64-bit nonces to prevent forgery and replay.
 * - Zero homegrown cipher primitives: all curve math and AEAD come from BouncyCastle.
 */
class NoiseSessionManager(
    private val localStaticPrivate: ByteArray,
    private val localStaticPublic: ByteArray
) {
    companion object {
        const val PROTOCOL_NAME = "Noise_XX_25519_ChaChaPoly_SHA256"
        const val KEY_LEN = 32
        const val TAG_LEN = 16

        fun generateX25519KeyPair(): Pair<ByteArray, ByteArray> {
            val gen = X25519KeyPairGenerator().apply {
                init(X25519KeyGenerationParameters(CryptoUtils.secureRandom))
            }
            val kp = gen.generateKeyPair()
            val priv = (kp.private as X25519PrivateKeyParameters).encoded
            val pub = (kp.public as X25519PublicKeyParameters).encoded
            return priv to pub
        }

        private fun dh(privateKeyBytes: ByteArray, publicKeyBytes: ByteArray): ByteArray {
            val priv = X25519PrivateKeyParameters(privateKeyBytes, 0)
            val pub = X25519PublicKeyParameters(publicKeyBytes, 0)
            val agreement = X25519Agreement().apply { init(priv) }
            val secret = ByteArray(agreement.agreementSize)
            agreement.calculateAgreement(pub, secret, 0)
            return secret
        }

        private fun nonceToIv(nonce: Long): ByteArray {
            // Noise spec: 32-bit zero padding followed by 64-bit little-endian counter
            val buf = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
            buf.putInt(0)
            buf.putLong(nonce)
            return buf.array()
        }

        private fun chachaEncrypt(key: ByteArray, nonce: Long, ad: ByteArray, plaintext: ByteArray): ByteArray {
            val cipher = ChaCha20Poly1305()
            val iv = nonceToIv(nonce)
            cipher.init(true, ParametersWithIV(KeyParameter(key), iv))
            if (ad.isNotEmpty()) cipher.processAADBytes(ad, 0, ad.size)
            val out = ByteArray(cipher.getOutputSize(plaintext.size))
            val len = cipher.processBytes(plaintext, 0, plaintext.size, out, 0)
            cipher.doFinal(out, len)
            return out
        }

        private fun chachaDecrypt(key: ByteArray, nonce: Long, ad: ByteArray, ciphertext: ByteArray): ByteArray {
            val cipher = ChaCha20Poly1305()
            val iv = nonceToIv(nonce)
            cipher.init(false, ParametersWithIV(KeyParameter(key), iv))
            if (ad.isNotEmpty()) cipher.processAADBytes(ad, 0, ad.size)
            val out = ByteArray(cipher.getOutputSize(ciphertext.size))
            val len = cipher.processBytes(ciphertext, 0, ciphertext.size, out, 0)
            cipher.doFinal(out, len)
            return out
        }
    }

    /**
     * Symmetric CipherState for one direction of a post-handshake Noise transport channel.
     */
    class CipherState(private var key: ByteArray?) {
        private var nonce: Long = 0

        fun hasKey(): Boolean = key != null

        fun setKey(newKey: ByteArray) {
            key?.let { CryptoUtils.wipe(it) }
            key = newKey.copyOf()
            nonce = 0
        }

        @Synchronized
        fun encryptWithAd(ad: ByteArray, plaintext: ByteArray): ByteArray {
            val k = key ?: return plaintext.copyOf()
            check(nonce < Long.MAX_VALUE) { "Noise nonce exhausted; re-handshake required" }
            val ct = chachaEncrypt(k, nonce, ad, plaintext)
            nonce++
            return ct
        }

        @Synchronized
        fun decryptWithAd(ad: ByteArray, ciphertext: ByteArray): ByteArray {
            val k = key ?: return ciphertext.copyOf()
            check(nonce < Long.MAX_VALUE) { "Noise nonce exhausted; re-handshake required" }
            val pt = chachaDecrypt(k, nonce, ad, ciphertext)
            nonce++
            return pt
        }

        fun wipe() {
            key?.let { CryptoUtils.wipe(it) }
            key = null
            nonce = 0
        }
    }

    /**
     * Established bidirectional transport session after Noise XX completes.
     * `remoteStaticPublic` is cryptographically authenticated via `es` / `se` DH mixes.
     */
    class TransportSession(
        val sendCipher: CipherState,
        val receiveCipher: CipherState,
        val remoteStaticPublic: ByteArray,
        val handshakeHash: ByteArray
    ) {
        fun encrypt(plaintext: ByteArray, ad: ByteArray = ByteArray(0)): ByteArray =
            sendCipher.encryptWithAd(ad, plaintext)

        fun decrypt(ciphertext: ByteArray, ad: ByteArray = ByteArray(0)): ByteArray =
            receiveCipher.decryptWithAd(ad, ciphertext)

        fun wipe() {
            sendCipher.wipe()
            receiveCipher.wipe()
            CryptoUtils.wipe(handshakeHash)
        }
    }

    /**
     * SymmetricState tracking handshake transcript hash `h`, chaining key `ck`, and AEAD state.
     */
    private class SymmetricState(protocolName: String) {
        var h: ByteArray
        var ck: ByteArray
        val cipherState = CipherState(null)

        init {
            val nameBytes = protocolName.toByteArray(Charsets.US_ASCII)
            h = if (nameBytes.size <= 32) {
                ByteArray(32).also { System.arraycopy(nameBytes, 0, it, 0, nameBytes.size) }
            } else {
                CryptoUtils.sha256(nameBytes)
            }
            ck = h.copyOf()
        }

        fun mixHash(data: ByteArray) {
            h = CryptoUtils.sha256(h, data)
        }

        fun mixKey(ikm: ByteArray) {
            val okm = CryptoUtils.hkdfSha256(salt = ck, ikm = ikm, info = ByteArray(0), length = 64)
            CryptoUtils.wipe(ck)
            ck = okm.copyOfRange(0, 32)
            val tempK = okm.copyOfRange(32, 64)
            cipherState.setKey(tempK)
            CryptoUtils.wipe(tempK)
            CryptoUtils.wipe(okm)
        }

        fun encryptAndHash(plaintext: ByteArray): ByteArray {
            val ct = cipherState.encryptWithAd(h, plaintext)
            mixHash(ct)
            return ct
        }

        fun decryptAndHash(ciphertext: ByteArray): ByteArray {
            val pt = cipherState.decryptWithAd(h, ciphertext)
            mixHash(ciphertext)
            return pt
        }

        fun split(): Pair<CipherState, CipherState> {
            val okm = CryptoUtils.hkdfSha256(salt = ck, ikm = ByteArray(0), info = ByteArray(0), length = 64)
            val c1 = CipherState(okm.copyOfRange(0, 32))
            val c2 = CipherState(okm.copyOfRange(32, 64))
            CryptoUtils.wipe(okm)
            CryptoUtils.wipe(ck)
            cipherState.wipe()
            return c1 to c2
        }
    }

    /**
     * Stateful Noise XX Handshake instance.
     * Pattern XX:
     *   -> e               (message 1, initiator)
     *   <- e, ee, s, es    (message 2, responder)
     *   -> s, se           (message 3, initiator)
     */
    inner class HandshakeState(private val isInitiator: Boolean, prologue: ByteArray = ByteArray(0)) {
        private val symmetric = SymmetricState(PROTOCOL_NAME)
        private var ePriv: ByteArray? = null
        private var ePub: ByteArray? = null
        private var rePub: ByteArray? = null
        var rsPub: ByteArray? = null
            private set
        private var step = 0

        init {
            symmetric.mixHash(prologue)
        }

        fun writeMessage(payload: ByteArray = ByteArray(0)): ByteArray {
            return when {
                isInitiator && step == 0 -> {
                    // -> e
                    val (ep, epub) = generateX25519KeyPair()
                    ePriv = ep; ePub = epub
                    symmetric.mixHash(epub)
                    val encPayload = symmetric.encryptAndHash(payload)
                    step = 1
                    epub + encPayload
                }
                !isInitiator && step == 1 -> {
                    // <- e, ee, s, es
                    val (ep, epub) = generateX25519KeyPair()
                    ePriv = ep; ePub = epub
                    symmetric.mixHash(epub)
                    val ee = dh(ep, rePub!!)
                    symmetric.mixKey(ee)
                    CryptoUtils.wipe(ee)

                    val encS = symmetric.encryptAndHash(localStaticPublic)
                    val es = dh(localStaticPrivate, rePub!!)
                    symmetric.mixKey(es)
                    CryptoUtils.wipe(es)

                    val encPayload = symmetric.encryptAndHash(payload)
                    step = 2
                    epub + encS + encPayload
                }
                isInitiator && step == 2 -> {
                    // -> s, se
                    val encS = symmetric.encryptAndHash(localStaticPublic)
                    val se = dh(localStaticPrivate, rePub!!)
                    symmetric.mixKey(se)
                    CryptoUtils.wipe(se)
                    val encPayload = symmetric.encryptAndHash(payload)
                    step = 3
                    encS + encPayload
                }
                else -> error("Invalid Noise XX write step=$step initiator=$isInitiator")
            }
        }

        fun readMessage(message: ByteArray): ByteArray {
            return when {
                !isInitiator && step == 0 -> {
                    // -> e
                    require(message.size >= KEY_LEN) { "Noise msg1 too short" }
                    val re = message.copyOfRange(0, KEY_LEN)
                    rePub = re
                    symmetric.mixHash(re)
                    val rest = message.copyOfRange(KEY_LEN, message.size)
                    val payload = symmetric.decryptAndHash(rest)
                    step = 1
                    payload
                }
                isInitiator && step == 1 -> {
                    // <- e, ee, s, es
                    val minLen = KEY_LEN + KEY_LEN + TAG_LEN
                    require(message.size >= minLen) { "Noise msg2 too short" }
                    var offset = 0
                    val re = message.copyOfRange(offset, offset + KEY_LEN)
                    offset += KEY_LEN
                    rePub = re
                    symmetric.mixHash(re)

                    val ee = dh(ePriv!!, re)
                    symmetric.mixKey(ee)
                    CryptoUtils.wipe(ee)

                    val encSLen = KEY_LEN + TAG_LEN
                    val encS = message.copyOfRange(offset, offset + encSLen)
                    offset += encSLen
                    rsPub = symmetric.decryptAndHash(encS)

                    val es = dh(ePriv!!, rsPub!!)
                    symmetric.mixKey(es)
                    CryptoUtils.wipe(es)

                    val rest = message.copyOfRange(offset, message.size)
                    val payload = symmetric.decryptAndHash(rest)
                    step = 2
                    payload
                }
                !isInitiator && step == 2 -> {
                    // -> s, se
                    val encSLen = KEY_LEN + TAG_LEN
                    require(message.size >= encSLen) { "Noise msg3 too short" }
                    val encS = message.copyOfRange(0, encSLen)
                    rsPub = symmetric.decryptAndHash(encS)

                    val se = dh(ePriv!!, rsPub!!)
                    symmetric.mixKey(se)
                    CryptoUtils.wipe(se)

                    val rest = message.copyOfRange(encSLen, message.size)
                    val payload = symmetric.decryptAndHash(rest)
                    step = 3
                    payload
                }
                else -> error("Invalid Noise XX read step=$step initiator=$isInitiator")
            }
        }

        fun isComplete(): Boolean = step == 3

        fun finalizeSession(): TransportSession {
            check(isComplete()) { "Noise XX handshake not complete" }
            val (c1, c2) = symmetric.split()
            ePriv?.let { CryptoUtils.wipe(it) }
            ePriv = null
            val send = if (isInitiator) c1 else c2
            val recv = if (isInitiator) c2 else c1
            return TransportSession(
                sendCipher = send,
                receiveCipher = recv,
                remoteStaticPublic = rsPub!!.copyOf(),
                handshakeHash = symmetric.h.copyOf()
            )
        }
    }

    fun startInitiator(prologue: ByteArray = ByteArray(0)): HandshakeState =
        HandshakeState(isInitiator = true, prologue = prologue)

    fun startResponder(prologue: ByteArray = ByteArray(0)): HandshakeState =
        HandshakeState(isInitiator = false, prologue = prologue)
}
