package com.example.core.identity

import com.example.core.crypto.CryptoUtils
import com.example.core.crypto.CryptoUtils.toHex
import com.example.core.crypto.NoiseSessionManager
import org.bouncycastle.crypto.generators.ECKeyPairGenerator
import org.bouncycastle.crypto.params.ECDomainParameters
import org.bouncycastle.crypto.params.ECKeyGenerationParameters
import org.bouncycastle.crypto.params.ECPrivateKeyParameters
import org.bouncycastle.crypto.params.ECPublicKeyParameters
import org.bouncycastle.jce.ECNamedCurveTable
import java.math.BigInteger

/**
 * Local-only cryptographic identity — zero phone numbers, emails, Google accounts, or central servers.
 *
 * SECURITY RATIONALE:
 * - Each device independently generates:
 *   1. An **X25519** static keypair for Noise XX BLE sessions.
 *   2. A **secp256k1** keypair for Nostr NIP-01 / NIP-17 / NIP-44 v2 envelopes.
 * - Long-term keys are sealed using Android Keystore-wrapped storage (or held purely in RAM
 *   when RAM-only mode is enabled) and destroyed instantaneously on triple-tap panic wipe.
 * - Users never see raw hex keys in normal conversation flows; they see `"name·4821"`.
 */
data class LocalIdentity(
    val alias: String,
    val noiseStaticPrivate: ByteArray,
    val noiseStaticPublic: ByteArray,
    val nostrPrivateKey: ByteArray, // 32 bytes secp256k1 scalar
    val nostrPublicKeyXOnly: ByteArray // 32 bytes BIP-340 x-only pubkey
) {
    val shortId: String
        get() = HumanFingerprintFormatter.formatShortId(noiseStaticPublic)

    val humanTag: String
        get() = HumanFingerprintFormatter.formatHumanTag(alias, noiseStaticPublic)

    val nostrPubkeyHex: String
        get() = nostrPublicKeyXOnly.toHex()

    fun wipe() {
        CryptoUtils.wipe(noiseStaticPrivate)
        CryptoUtils.wipe(nostrPrivateKey)
    }
}

class IdentityManager {

    private var currentIdentity: LocalIdentity? = null

    fun getOrCreateIdentity(alias: String): LocalIdentity {
        val existing = currentIdentity
        if (existing != null) return existing
        val created = generateFreshIdentity(alias)
        currentIdentity = created
        return created
    }

    fun updateAlias(newAlias: String): LocalIdentity {
        val current = currentIdentity ?: return getOrCreateIdentity(newAlias)
        val updated = current.copy(alias = newAlias.trim().ifBlank { "گره" }.take(20))
        currentIdentity = updated
        return updated
    }

    fun restoreIdentity(identity: LocalIdentity) {
        currentIdentity?.wipe()
        currentIdentity = identity
    }

    fun getIdentity(): LocalIdentity? = currentIdentity

    /**
     * Generates fresh X25519 (Noise XX) and secp256k1 (Nostr) keypairs using CSPRNG.
     */
    fun generateFreshIdentity(alias: String): LocalIdentity {
        val (noisePriv, noisePub) = NoiseSessionManager.generateX25519KeyPair()
        val (nostrPriv, nostrPubXOnly) = generateSecp256k1KeyPair()
        return LocalIdentity(
            alias = alias.trim().ifBlank { "گره" }.take(20),
            noiseStaticPrivate = noisePriv,
            noiseStaticPublic = noisePub,
            nostrPrivateKey = nostrPriv,
            nostrPublicKeyXOnly = nostrPubXOnly
        )
    }

    fun wipe() {
        currentIdentity?.wipe()
        currentIdentity = null
    }

    companion object {
        private val secp256k1Spec = ECNamedCurveTable.getParameterSpec("secp256k1")
        private val secp256k1Domain = ECDomainParameters(
            secp256k1Spec.curve,
            secp256k1Spec.g,
            secp256k1Spec.n,
            secp256k1Spec.h
        )

        fun generateSecp256k1KeyPair(): Pair<ByteArray, ByteArray> {
            val gen = ECKeyPairGenerator().apply {
                init(ECKeyGenerationParameters(secp256k1Domain, CryptoUtils.secureRandom))
            }
            val kp = gen.generateKeyPair()
            val priv = kp.private as ECPrivateKeyParameters
            val pub = kp.public as ECPublicKeyParameters
            val privBytes = bigIntTo32Bytes(priv.d)
            val normQ = pub.q.normalize()
            val pubXOnly = bigIntTo32Bytes(normQ.affineXCoord.toBigInteger())
            return privBytes to pubXOnly
        }

        fun deriveSecp256k1PublicXOnly(privateKey: ByteArray): ByteArray {
            val d = BigInteger(1, privateKey)
            val q = secp256k1Domain.g.multiply(d).normalize()
            return bigIntTo32Bytes(q.affineXCoord.toBigInteger())
        }

        fun bigIntTo32Bytes(value: BigInteger): ByteArray {
            val raw = value.toByteArray()
            return when {
                raw.size == 32 -> raw
                raw.size > 32 -> raw.copyOfRange(raw.size - 32, raw.size)
                else -> ByteArray(32).also { System.arraycopy(raw, 0, it, 32 - raw.size, raw.size) }
            }
        }
    }
}
