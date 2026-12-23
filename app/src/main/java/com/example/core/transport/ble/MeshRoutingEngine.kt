package com.example.core.transport.ble

import com.example.core.crypto.ReplayGuard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class MeshRoutingStats(
    val packetsSent: Long = 0,
    val packetsReceived: Long = 0,
    val packetsRelayed: Long = 0,
    val duplicatesDropped: Long = 0,
    val staleOrCorruptDropped: Long = 0,
    val maxHopSeen: Int = 0
)

/**
 * Pure multi-hop TTL routing, deduplication, and loop-prevention engine for BLE Mesh.
 *
 * SECURITY RATIONALE:
 * - Decoupled from Android Bluetooth hardware APIs so routing invariants (7-hop cap,
 *   TTL decrement, replay suppression, fragmentation round-trip) are 100% JVM-testable.
 * - NEVER logs plaintext payloads, keys, or peer identifiers.
 */
class MeshRoutingEngine(
    val replayGuard: ReplayGuard = ReplayGuard(),
    val fragmenter: BleFragmenter = BleFragmenter()
) {
    private val _stats = MutableStateFlow(MeshRoutingStats())
    val stats: StateFlow<MeshRoutingStats> = _stats.asStateFlow()

    sealed interface RouteOutcome {
        data class Dropped(val reason: String) : RouteOutcome
        data class Accepted(
            val packet: BleMeshPacket,
            val reassembledPayload: ByteArray?,
            val relayForwardPacket: BleMeshPacket?
        ) : RouteOutcome
    }

    /**
     * Marks an outbound packet as seen so our own broadcast never loops back into us.
     */
    fun recordOutbound(packet: BleMeshPacket) {
        replayGuard.acceptPacket(packet.dedupKey, packet.timestampMs)
        _stats.update { it.copy(packetsSent = it.packetsSent + 1) }
    }

    /**
     * Evaluates a raw incoming BLE GATT/advertising frame.
     * Performs CRC validation, timestamp skew check, deduplication, reassembly, and TTL relay prep.
     */
    fun processIncomingRaw(
        rawBytes: ByteArray,
        nowMs: Long = System.currentTimeMillis()
    ): RouteOutcome {
        val packet = BleMeshPacket.decode(rawBytes) ?: run {
            _stats.update { it.copy(staleOrCorruptDropped = it.staleOrCorruptDropped + 1) }
            return RouteOutcome.Dropped("invalid_frame_or_crc")
        }
        return processIncomingPacket(packet, nowMs)
    }

    fun processIncomingPacket(
        packet: BleMeshPacket,
        nowMs: Long = System.currentTimeMillis()
    ): RouteOutcome {
        if (!replayGuard.acceptPacket(packet.dedupKey, packet.timestampMs, nowMs)) {
            _stats.update {
                it.copy(
                    duplicatesDropped = replayGuard.duplicatesDropped,
                    staleOrCorruptDropped = replayGuard.staleDropped
                )
            }
            return RouteOutcome.Dropped("duplicate_or_stale")
        }

        val reassembled = fragmenter.acceptFragment(packet, nowMs)
        val forward = packet.nextHopCopy()

        _stats.update { current ->
            current.copy(
                packetsReceived = current.packetsReceived + 1,
                packetsRelayed = if (forward != null) current.packetsRelayed + 1 else current.packetsRelayed,
                maxHopSeen = maxOf(current.maxHopSeen, packet.hopCount)
            )
        }

        return RouteOutcome.Accepted(
            packet = packet,
            reassembledPayload = reassembled,
            relayForwardPacket = forward
        )
    }

    fun clear() {
        replayGuard.clear()
        fragmenter.clear()
        _stats.value = MeshRoutingStats()
    }
}
