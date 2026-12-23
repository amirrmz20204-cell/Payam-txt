package com.example.core.transport.nostr

import android.util.Base64
import com.example.core.crypto.CryptoUtils
import com.example.core.crypto.CryptoUtils.hexToBytes
import com.example.core.crypto.CryptoUtils.toHex
import com.example.core.identity.IdentityManager
import org.bouncycastle.crypto.engines.ChaCha7539Engine
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV
import org.bouncycastle.jce.ECNamedCurveTable
import org.bouncycastle.math.ec.ECPoint
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.nio.ByteBuffer
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.pow

/**
 * Signed Nostr NIP-01 Event.
 */
data class NostrEvent(
    val id: String,
    val pubkey: String, // 64-char hex x-only secp256k1 pubkey
    val createdAt: Long, // Unix epoch seconds
    val kind: Int,
    val tags: List<List<String>>,
    val content: String,
    val sig: String // 128-char hex BIP-340 Schnorr signature
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("pubkey", pubkey)
        put("created_at", createdAt)
        put("kind", kind)
        put("tags", JSONArray().apply {
            tags.forEach { tag ->
                put(JSONArray().apply { tag.forEach { put(it) } })
            }
        })
        put("content", content)
        put("sig", sig)
    }

    fun toEventMessageJson(): String = JSONArray().apply {
        put("EVENT")
        put(toJson())
    }.toString()

    companion object {
        fun fromJson(obj: JSONObject): NostrEvent? = runCatching {
            val tagsArr = obj.getJSONArray("tags")
            val tags = List(tagsArr.length()) { i ->
                val inner = tagsArr.getJSONArray(i)
                List(inner.length()) { j -> inner.getString(j) }
            }
            NostrEvent(
                id = obj.getString("id"),
                pubkey = obj.getString("pubkey"),
                createdAt = obj.getLong("created_at"),
                kind = obj.getInt("kind"),
                tags = tags,
                content = obj.getString("content"),
                sig = obj.getString("sig")
            )
        }.getOrNull()
    }
}

/**
 * Complete Nostr NIP-01 + BIP-340 Schnorr + NIP-44 v2 + NIP-17 Gift Wrap envelope cryptography.
 *
 * SECURITY RATIONALE:
 * - **Zero relay trust**: Every event carries a BIP-340 Schnorr signature over its canonical
 *   SHA-256 event ID. Any relay modifying `tags`, `content`, `created_at`, or routing lists
 *   invalidates the signature and the envelope is dropped immediately.
 * - **NIP-44 v2** provides versioned AEAD-like encryption (`ChaCha20` + `HMAC-SHA256` with
 *   power-of-two length padding) hiding message sizes from relays.
 * - **NIP-17 Gift Wrap** wraps private DMs in 3 nested layers:
 *   1. `kind: 14` rumor (unsigned plaintext DM payload)
 *   2. `kind: 13` seal (signed by real sender, encrypted to recipient, randomized timestamp)
 *   3. `kind: 1059` gift wrap (signed by ephemeral throwaway key, encrypted to recipient)
 *   Relays never see who sent the message or when it was truly authored!
 */
object NostrCrypto {
    private val spec = ECNamedCurveTable.getParameterSpec("secp256k1")
    private val curve = spec.curve
    private val G: ECPoint = spec.g
    private val N: BigInteger = spec.n
    private val P: BigInteger = BigInteger(
        "FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2F", 16
    )
    private val SQRT_EXP: BigInteger = P.add(BigInteger.ONE).shiftRight(2)

    // --- NIP-01 Canonical ID ---
    fun computeEventId(
        pubkeyHex: String,
        createdAt: Long,
        kind: Int,
        tags: List<List<String>>,
        content: String
    ): ByteArray {
        val canonical = JSONArray().apply {
            put(0)
            put(pubkeyHex.lowercase())
            put(createdAt)
            put(kind)
            put(JSONArray().apply {
                tags.forEach { tag ->
                    put(JSONArray().apply { tag.forEach { put(it) } })
                }
            })
            put(content)
        }.toString()
        return CryptoUtils.sha256(canonical.toByteArray(Charsets.UTF_8))
    }

    // --- BIP-340 Schnorr Signatures ---
    private fun taggedHash(tag: String, msg: ByteArray): ByteArray {
        val tagHash = CryptoUtils.sha256(tag.toByteArray(Charsets.UTF_8))
        return CryptoUtils.sha256(tagHash, tagHash, msg)
    }

    private fun liftX(xBytes: ByteArray): ECPoint? {
        if (xBytes.size != 32) return null
        val x = BigInteger(1, xBytes)
        if (x >= P) return null
        // y^2 = x^3 + 7 (mod p)
        val ySq = x.modPow(BigInteger.valueOf(3), P).add(BigInteger.valueOf(7)).mod(P)
        val y = ySq.modPow(SQRT_EXP, P)
        if (y.modPow(BigInteger.valueOf(2), P) != ySq) return null
        val evenY = if (y.testBit(0)) P.subtract(y) else y
        return curve.createPoint(x, evenY)
    }

    fun signBip340(privateKey: ByteArray, message32: ByteArray, auxRand: ByteArray = CryptoUtils.randomBytes(32)): ByteArray {
        require(privateKey.size == 32 && message32.size == 32) { "BIP-340 requires 32-byte key and message" }
        val d0 = BigInteger(1, privateKey)
        require(d0 > BigInteger.ZERO && d0 < N) { "Invalid secp256k1 private key" }
        val pPoint = G.multiply(d0).normalize()
        val d = if (pPoint.affineYCoord.toBigInteger().testBit(0)) N.subtract(d0) else d0
        val pXBytes = IdentityManager.bigIntTo32Bytes(pPoint.affineXCoord.toBigInteger())

        val tHash = taggedHash("BIP0340/aux", auxRand)
        val dBytes = IdentityManager.bigIntTo32Bytes(d)
        val t = ByteArray(32) { i -> (dBytes[i].toInt() xor tHash[i].toInt()).toByte() }
        val rand = taggedHash("BIP0340/nonce", t + pXBytes + message32)
        val k0 = BigInteger(1, rand).mod(N)
        require(k0 != BigInteger.ZERO) { "Zero nonce generated" }
        val rPoint = G.multiply(k0).normalize()
        val k = if (rPoint.affineYCoord.toBigInteger().testBit(0)) N.subtract(k0) else k0
        val rXBytes = IdentityManager.bigIntTo32Bytes(rPoint.affineXCoord.toBigInteger())

        val e = BigInteger(1, taggedHash("BIP0340/challenge", rXBytes + pXBytes + message32)).mod(N)
        val s = k.add(e.multiply(d)).mod(N)
        return rXBytes + IdentityManager.bigIntTo32Bytes(s)
    }

    fun verifyBip340(pubkeyXOnly: ByteArray, message32: ByteArray, sig64: ByteArray): Boolean {
        if (pubkeyXOnly.size != 32 || message32.size != 32 || sig64.size != 64) return false
        val pPoint = liftX(pubkeyXOnly) ?: return false
        val rBytes = sig64.copyOfRange(0, 32)
        val sBytes = sig64.copyOfRange(32, 64)
        val r = BigInteger(1, rBytes)
        val s = BigInteger(1, sBytes)
        if (r >= P || s >= N) return false

        val e = BigInteger(1, taggedHash("BIP0340/challenge", rBytes + pubkeyXOnly + message32)).mod(N)
        val rPrime = G.multiply(s).add(pPoint.multiply(N.subtract(e))).normalize()
        if (rPrime.isInfinity) return false
        if (rPrime.affineYCoord.toBigInteger().testBit(0)) return false
        return rPrime.affineXCoord.toBigInteger() == r
    }

    fun createSignedEvent(
        privateKey: ByteArray,
        kind: Int,
        tags: List<List<String>>,
        content: String,
        createdAt: Long = System.currentTimeMillis() / 1000L
    ): NostrEvent {
        val pubX = IdentityManager.deriveSecp256k1PublicXOnly(privateKey)
        val pubHex = pubX.toHex()
        val idBytes = computeEventId(pubHex, createdAt, kind, tags, content)
        val sig = signBip340(privateKey, idBytes)
        return NostrEvent(
            id = idBytes.toHex(),
            pubkey = pubHex,
            createdAt = createdAt,
            kind = kind,
            tags = tags,
            content = content,
            sig = sig.toHex()
        )
    }

    /**
     * Strict zero-trust verification: recomputes canonical SHA-256 event ID AND verifies
     * BIP-340 Schnorr signature. Any tampered field or routing tag drops the event.
     */
    fun verifyEvent(event: NostrEvent): Boolean = runCatching {
        val expectedId = computeEventId(event.pubkey, event.createdAt, event.kind, event.tags, event.content)
        val actualId = event.id.hexToBytes()
        if (!CryptoUtils.constantTimeEquals(expectedId, actualId)) return false
        verifyBip340(event.pubkey.hexToBytes(), expectedId, event.sig.hexToBytes())
    }.getOrDefault(false)

    // --- NIP-44 v2 Encryption ---
    fun getNip44ConversationKey(localPrivateKey: ByteArray, remotePubXOnly: ByteArray): ByteArray {
        val remotePoint = liftX(remotePubXOnly) ?: error("Invalid recipient secp256k1 pubkey")
        val d = BigInteger(1, localPrivateKey)
        val sharedPoint = remotePoint.multiply(d).normalize()
        val sharedX = IdentityManager.bigIntTo32Bytes(sharedPoint.affineXCoord.toBigInteger())
        // NIP-44 v2 HKDF-Extract with salt "nip44-v2"
        return CryptoUtils.hmacSha256("nip44-v2".toByteArray(Charsets.UTF_8), sharedX)
    }

    private fun deriveNip44MessageKeys(conversationKey: ByteArray, nonce32: ByteArray): Triple<ByteArray, ByteArray, ByteArray> {
        val keys = CryptoUtils.hkdfSha256(salt = ByteArray(0), ikm = conversationKey, info = nonce32, length = 76)
        return Triple(
            keys.copyOfRange(0, 32),   // chacha key
            keys.copyOfRange(32, 44),  // chacha nonce (12 bytes)
            keys.copyOfRange(44, 76)   // hmac key
        )
    }

    private fun calcPaddedLen(unpaddedLen: Int): Int {
        if (unpaddedLen <= 32) return 32
        val nextPower = 1 shl (floor(log2((unpaddedLen - 1).toDouble())).toInt() + 1)
        val chunk = if (nextPower <= 256) 32 else nextPower / 8
        return chunk * ((unpaddedLen - 1) / chunk + 1)
    }

    private fun padNip44(plaintext: String): ByteArray {
        val utf8 = plaintext.toByteArray(Charsets.UTF_8)
        require(utf8.size in 1..65535) { "NIP-44 plaintext length out of range" }
        val paddedLen = calcPaddedLen(utf8.size)
        val out = ByteArray(2 + paddedLen)
        ByteBuffer.wrap(out).putShort(utf8.size.toShort())
        System.arraycopy(utf8, 0, out, 2, utf8.size)
        return out
    }

    private fun unpadNip44(padded: ByteArray): String {
        require(padded.size >= 34) { "Invalid NIP-44 padded length" }
        val len = ByteBuffer.wrap(padded, 0, 2).short.toInt() and 0xFFFF
        require(len in 1..(padded.size - 2)) { "Invalid NIP-44 unpadded length prefix" }
        return String(padded, 2, len, Charsets.UTF_8)
    }

    private fun chacha20Xor(key: ByteArray, nonce12: ByteArray, input: ByteArray): ByteArray {
        val engine = ChaCha7539Engine()
        engine.init(true, ParametersWithIV(KeyParameter(key), nonce12))
        val out = ByteArray(input.size)
        engine.processBytes(input, 0, input.size, out, 0)
        return out
    }

    fun encryptNip44v2(
        plaintext: String,
        conversationKey: ByteArray,
        nonce32: ByteArray = CryptoUtils.randomBytes(32)
    ): String {
        val (chachaKey, chachaNonce, hmacKey) = deriveNip44MessageKeys(conversationKey, nonce32)
        val padded = padNip44(plaintext)
        val ciphertext = chacha20Xor(chachaKey, chachaNonce, padded)
        val mac = CryptoUtils.hmacSha256(hmacKey, nonce32 + ciphertext)
        val payload = byteArrayOf(0x02) + nonce32 + ciphertext + mac
        CryptoUtils.wipe(chachaKey)
        CryptoUtils.wipe(chachaNonce)
        CryptoUtils.wipe(hmacKey)
        return Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    fun decryptNip44v2(encodedPayload: String, conversationKey: ByteArray): String {
        val payload = Base64.decode(encodedPayload, Base64.NO_WRAP)
        require(payload.size >= 99 && payload[0] == 0x02.toByte()) { "Unsupported NIP-44 version or length" }
        val nonce32 = payload.copyOfRange(1, 33)
        val ciphertext = payload.copyOfRange(33, payload.size - 32)
        val mac = payload.copyOfRange(payload.size - 32, payload.size)
        val (chachaKey, chachaNonce, hmacKey) = deriveNip44MessageKeys(conversationKey, nonce32)
        val expectedMac = CryptoUtils.hmacSha256(hmacKey, nonce32 + ciphertext)
        require(CryptoUtils.constantTimeEquals(expectedMac, mac)) { "NIP-44 HMAC verification failed" }
        val padded = chacha20Xor(chachaKey, chachaNonce, ciphertext)
        CryptoUtils.wipe(chachaKey)
        CryptoUtils.wipe(chachaNonce)
        CryptoUtils.wipe(hmacKey)
        return unpadNip44(padded)
    }

    // --- NIP-17 Gift Wrap (kind:14 rumor -> kind:13 seal -> kind:1059 gift wrap) ---
    data class UnwrappedDirectMessage(
        val senderPubkeyHex: String,
        val content: String,
        val rumorCreatedAt: Long,
        val tags: List<List<String>>
    )

    private fun randomizedPastTimestamp(nowSeconds: Long = System.currentTimeMillis() / 1000L): Long {
        val twoDaysSeconds = 2 * 24 * 60 * 60
        val offset = CryptoUtils.secureRandom.nextInt(twoDaysSeconds)
        return nowSeconds - offset
    }

    fun createNip17GiftWrap(
        senderPrivateKey: ByteArray,
        recipientPubkeyHex: String,
        sealedInnerContent: String
    ): NostrEvent {
        val senderPubHex = IdentityManager.deriveSecp256k1PublicXOnly(senderPrivateKey).toHex()
        val nowSec = System.currentTimeMillis() / 1000L

        // 1. Inner unsigned rumor (kind: 14)
        val rumor = JSONObject().apply {
            put("pubkey", senderPubHex)
            put("created_at", nowSec)
            put("kind", 14)
            put("tags", JSONArray().apply { put(JSONArray().apply { put("p"); put(recipientPubkeyHex) }) })
            put("content", sealedInnerContent)
        }

        // 2. Seal (kind: 13) signed by real sender, encrypted to recipient via NIP-44 v2
        val recipientPubBytes = recipientPubkeyHex.hexToBytes()
        val sealConvKey = getNip44ConversationKey(senderPrivateKey, recipientPubBytes)
        val sealEncrypted = encryptNip44v2(rumor.toString(), sealConvKey)
        val sealEvent = createSignedEvent(
            privateKey = senderPrivateKey,
            kind = 13,
            tags = emptyList(),
            content = sealEncrypted,
            createdAt = randomizedPastTimestamp(nowSec)
        )
        CryptoUtils.wipe(sealConvKey)

        // 3. Gift Wrap (kind: 1059) signed by ephemeral throwaway key to hide sender from relays
        val (ephemeralPriv, _) = IdentityManager.generateSecp256k1KeyPair()
        val wrapConvKey = getNip44ConversationKey(ephemeralPriv, recipientPubBytes)
        val wrapEncrypted = encryptNip44v2(sealEvent.toJson().toString(), wrapConvKey)
        val giftWrap = createSignedEvent(
            privateKey = ephemeralPriv,
            kind = 1059,
            tags = listOf(listOf("p", recipientPubkeyHex)),
            content = wrapEncrypted,
            createdAt = randomizedPastTimestamp(nowSec)
        )
        CryptoUtils.wipe(ephemeralPriv)
        CryptoUtils.wipe(wrapConvKey)
        return giftWrap
    }

    fun unwrapNip17GiftWrap(
        recipientPrivateKey: ByteArray,
        giftWrap: NostrEvent
    ): UnwrappedDirectMessage? = runCatching {
        if (giftWrap.kind != 1059) return null
        if (!verifyEvent(giftWrap)) return null // Reject tampered outer wrap immediately

        val wrapConvKey = getNip44ConversationKey(recipientPrivateKey, giftWrap.pubkey.hexToBytes())
        val sealJsonStr = decryptNip44v2(giftWrap.content, wrapConvKey)
        CryptoUtils.wipe(wrapConvKey)

        val sealEvent = NostrEvent.fromJson(JSONObject(sealJsonStr)) ?: return null
        if (sealEvent.kind != 13 || !verifyEvent(sealEvent)) return null // Verify inner sender sig

        val sealConvKey = getNip44ConversationKey(recipientPrivateKey, sealEvent.pubkey.hexToBytes())
        val rumorJsonStr = decryptNip44v2(sealEvent.content, sealConvKey)
        CryptoUtils.wipe(sealConvKey)

        val rumor = JSONObject(rumorJsonStr)
        val rumorPub = rumor.getString("pubkey")
        // Critical anti-spoofing check: rumor pubkey MUST match cryptographically signed seal pubkey
        if (!rumorPub.equals(sealEvent.pubkey, ignoreCase = true)) return null

        val tagsArr = rumor.optJSONArray("tags") ?: JSONArray()
        val tags = List(tagsArr.length()) { i ->
            val inner = tagsArr.getJSONArray(i)
            List(inner.length()) { j -> inner.getString(j) }
        }
        UnwrappedDirectMessage(
            senderPubkeyHex = sealEvent.pubkey,
            content = rumor.getString("content"),
            rumorCreatedAt = rumor.getLong("created_at"),
            tags = tags
        )
    }.getOrNull()
}
