package com.example.core.transport.router

import com.example.core.storage.TransportKind
import com.example.core.storage.TransportMode
import com.example.core.transport.ble.BlePacketType
import com.example.core.transport.ble.BluetoothMeshService
import com.example.core.transport.nostr.NostrCrypto
import com.example.core.transport.nostr.NostrRelayService

/**
 * Outcome returned after routing an encrypted message/attachment envelope.
 */
data class DispatchResult(
    val transportUsed: TransportKind,
    val fallbackToBle: Boolean,
    val framesOrRelaysCount: Int,
    val encryptionSuite: String
)

/**
 * Unified Dual-Transport Serverless Router orchestrating:
 * - **Transport A**: Offline / National Intranet BLE Mesh ([BluetoothMeshService])
 * - **Transport B**: IP / Internet Nostr Protocol over Tor/Arti ([NostrRelayService])
 *
 * SECURITY RATIONALE:
 * - Automatically falls back silently from Nostr to BLE Mesh whenever zero relays are reachable
 *   (e.g., during international internet shutdowns or blocked Arti circuits).
 * - Never downgrades Tor silently: when Tor is ON, Nostr relays are contacted solely via
 *   Arti SOCKS5 or not at all (falling back to BLE Mesh).
 * - Receives ONLY already-encrypted ciphertext bytes; router never touches plaintext messages.
 */
class TransportRouter(
    private val bleMeshService: BluetoothMeshService,
    private val nostrRelayService: NostrRelayService
) {
    /**
     * Selects the active transport strictly based on user mode + live relay reachability.
     */
    fun resolveActiveTransport(mode: TransportMode, torEnabled: Boolean): Pair<TransportKind, Boolean> {
        return when (mode) {
            TransportMode.BLE_ONLY -> TransportKind.BLE_MESH to false
            TransportMode.NOSTR_ONLY -> {
                if (nostrRelayService.hasReachableRelay()) {
                    val kind = if (torEnabled) TransportKind.NOSTR_TOR else TransportKind.NOSTR_DIRECT
                    kind to false
                } else {
                    // Silent resilient fallback when no relay can be reached
                    TransportKind.BLE_MESH to true
                }
            }
            TransportMode.AUTO -> {
                if (nostrRelayService.hasReachableRelay()) {
                    val kind = if (torEnabled) TransportKind.NOSTR_TOR else TransportKind.NOSTR_DIRECT
                    kind to false
                } else {
                    TransportKind.BLE_MESH to true
                }
            }
        }
    }

    /**
     * Dispatches an already-encrypted Signal/Noise ciphertext payload over the chosen transport.
     */
    fun dispatchSealedPayload(
        mode: TransportMode,
        torEnabled: Boolean,
        maxMeshHops: Int,
        packetType: BlePacketType,
        sealedPayload: ByteArray,
        ephemeralRouteTag: ByteArray,
        senderNostrPrivateKey: ByteArray? = null,
        recipientNostrPubkeyHex: String = ""
    ): DispatchResult {
        val (kind, fellBack) = resolveActiveTransport(mode, torEnabled)
        return when (kind) {
            TransportKind.NOSTR_TOR, TransportKind.NOSTR_DIRECT -> {
                if (senderNostrPrivateKey != null && recipientNostrPubkeyHex.length == 64) {
                    val encodedCipher = android.util.Base64.encodeToString(
                        sealedPayload,
                        android.util.Base64.NO_WRAP
                    )
                    val giftWrap = NostrCrypto.createNip17GiftWrap(
                        senderPrivateKey = senderNostrPrivateKey,
                        recipientPubkeyHex = recipientNostrPubkeyHex,
                        sealedInnerContent = encodedCipher
                    )
                    val sentRelays = nostrRelayService.publishEvent(giftWrap)
                    if (sentRelays > 0) {
                        DispatchResult(
                            transportUsed = kind,
                            fallbackToBle = false,
                            framesOrRelaysCount = sentRelays,
                            encryptionSuite = if (torEnabled) "Signal + NIP-17 (Tor)" else "Signal + NIP-17"
                        )
                    } else {
                        // Immediate silent fallback if relay send fails mid-flight
                        val frames = bleMeshService.broadcastEncryptedPayload(
                            type = packetType,
                            sealedCiphertext = sealedPayload,
                            ephemeralRouteTag = ephemeralRouteTag,
                            maxHops = maxMeshHops
                        )
                        DispatchResult(
                            transportUsed = TransportKind.BLE_MESH,
                            fallbackToBle = true,
                            framesOrRelaysCount = frames,
                            encryptionSuite = "Noise XX + BLE Mesh"
                        )
                    }
                } else {
                    val frames = bleMeshService.broadcastEncryptedPayload(
                        type = packetType,
                        sealedCiphertext = sealedPayload,
                        ephemeralRouteTag = ephemeralRouteTag,
                        maxHops = maxMeshHops
                    )
                    DispatchResult(
                        transportUsed = TransportKind.BLE_MESH,
                        fallbackToBle = true,
                        framesOrRelaysCount = frames,
                        encryptionSuite = "Noise XX + BLE Mesh"
                    )
                }
            }
            else -> {
                val frames = bleMeshService.broadcastEncryptedPayload(
                    type = packetType,
                    sealedCiphertext = sealedPayload,
                    ephemeralRouteTag = ephemeralRouteTag,
                    maxHops = maxMeshHops
                )
                DispatchResult(
                    transportUsed = TransportKind.BLE_MESH,
                    fallbackToBle = fellBack,
                    framesOrRelaysCount = frames,
                    encryptionSuite = "Noise XX + BLE Mesh"
                )
            }
        }
    }

    fun emergencyWipe() {
        bleMeshService.clearAll()
        nostrRelayService.clearAll()
    }
}
