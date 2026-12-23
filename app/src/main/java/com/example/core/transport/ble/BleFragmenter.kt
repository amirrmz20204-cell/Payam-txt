package com.example.core.transport.ble

import com.example.core.crypto.CryptoUtils
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Splits large encrypted payloads (files, images, long messages, PreKeyBundles) into
 * MTU-safe [BleMeshPacket] frames and safely reassembles incoming fragments.
 *
 * SECURITY RATIONALE:
 * - Caps total reassembled payload size ([MAX_REASSEMBLED_BYTES]) and concurrent buffers
 *   to prevent memory exhaustion attacks from malicious BLE broadcasters sending fake
 *   fragment counts.
 * - Drops incomplete fragment buffers after [ASSEMBLY_TIMEOUT_MS].
 */
class BleFragmenter(
    private val chunkSizeBytes: Int = BleMeshPacket.DEFAULT_MTU_PAYLOAD_BYTES,
    private val maxReassembledBytes: Int = MAX_REASSEMBLED_BYTES
) {
    init {
        require(chunkSizeBytes in 20..BleMeshPacket.MAX_FRAME_PAYLOAD_BYTES) {
            "Chunk size out of BLE MTU bounds"
        }
    }

    private data class AssemblyBuffer(
        val totalFragments: Int,
        val createdAtMs: Long,
        val parts: MutableMap<Int, ByteArray> = HashMap(),
        var accumulatedBytes: Int = 0
    )

    private val pending = ConcurrentHashMap<String, AssemblyBuffer>()

    fun fragment(
        type: BlePacketType,
        fullEncryptedPayload: ByteArray,
        ephemeralRouteTag: ByteArray,
        ttl: Int = BleMeshPacket.MAX_HOPS,
        messageId: ByteArray = CryptoUtils.randomBytes(16),
        timestampMs: Long = System.currentTimeMillis()
    ): List<BleMeshPacket> {
        require(fullEncryptedPayload.size <= maxReassembledBytes) {
            "Payload exceeds maximum BLE mesh transfer size ($maxReassembledBytes bytes)"
        }
        if (fullEncryptedPayload.isEmpty()) {
            return listOf(
                BleMeshPacket(
                    type = type,
                    ttl = ttl,
                    hopCount = 0,
                    fragmentIndex = 0,
                    fragmentTotal = 1,
                    messageId = messageId,
                    ephemeralRouteTag = ephemeralRouteTag,
                    timestampMs = timestampMs,
                    payload = ByteArray(0)
                )
            )
        }
        val total = (fullEncryptedPayload.size + chunkSizeBytes - 1) / chunkSizeBytes
        return List(total) { index ->
            val start = index * chunkSizeBytes
            val end = minOf(start + chunkSizeBytes, fullEncryptedPayload.size)
            BleMeshPacket(
                type = type,
                ttl = ttl,
                hopCount = 0,
                fragmentIndex = index,
                fragmentTotal = total,
                messageId = messageId,
                ephemeralRouteTag = ephemeralRouteTag,
                timestampMs = timestampMs,
                payload = fullEncryptedPayload.copyOfRange(start, end)
            )
        }
    }

    /**
     * Feeds a single decoded BLE frame. Returns the complete reassembled payload bytes
     * once ALL fragments have arrived; otherwise returns null.
     */
    fun acceptFragment(packet: BleMeshPacket, nowMs: Long = System.currentTimeMillis()): ByteArray? {
        evictExpired(nowMs)
        if (packet.fragmentTotal == 1) {
            return packet.payload
        }

        val key = packet.messageIdHex
        val buffer = pending.computeIfAbsent(key) {
            if (pending.size >= MAX_CONCURRENT_ASSEMBLIES) {
                evictOldest()
            }
            AssemblyBuffer(totalFragments = packet.fragmentTotal, createdAtMs = nowMs)
        }

        if (buffer.totalFragments != packet.fragmentTotal) {
            // Conflicting fragmentTotal indicates tampering or collision -> drop
            pending.remove(key)
            return null
        }

        synchronized(buffer) {
            if (!buffer.parts.containsKey(packet.fragmentIndex)) {
                if (buffer.accumulatedBytes + packet.payload.size > maxReassembledBytes) {
                    pending.remove(key)
                    return null
                }
                buffer.parts[packet.fragmentIndex] = packet.payload
                buffer.accumulatedBytes += packet.payload.size
            }

            if (buffer.parts.size == buffer.totalFragments) {
                pending.remove(key)
                val out = ByteArrayOutputStream(buffer.accumulatedBytes)
                for (i in 0 until buffer.totalFragments) {
                    val part = buffer.parts[i] ?: return null
                    out.write(part)
                }
                return out.toByteArray()
            }
        }
        return null
    }

    private fun evictExpired(nowMs: Long) {
        val it = pending.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (nowMs - entry.value.createdAtMs > ASSEMBLY_TIMEOUT_MS) {
                it.remove()
            }
        }
    }

    private fun evictOldest() {
        val oldest = pending.entries.minByOrNull { it.value.createdAtMs }
        if (oldest != null) {
            pending.remove(oldest.key)
        }
    }

    fun clear() {
        pending.clear()
    }

    companion object {
        const val MAX_REASSEMBLED_BYTES = 2 * 1024 * 1024 // 2 MiB safety cap for BLE transfers
        const val MAX_CONCURRENT_ASSEMBLIES = 64
        const val ASSEMBLY_TIMEOUT_MS = 2 * 60 * 1000L // 2 minutes
    }
}
