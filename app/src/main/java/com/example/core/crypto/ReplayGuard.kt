package com.example.core.crypto

import java.util.LinkedHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.abs

/**
 * Dual-layer Replay & Deduplication Guard shared across BLE Mesh and Nostr transports.
 *
 * SECURITY RATIONALE:
 * 1. Prevents malicious relays or nearby BLE nodes from replaying stale envelopes
 *    to trigger duplicate UI notifications, burn battery, or probe ratchets.
 * 2. Enforces BOTH a bounded timestamp skew window AND a bounded LRU message-ID cache
 *    plus optional monotonic per-peer sequence counters so old packets cannot be re-injected.
 * 3. Memory is strictly bounded (LRU eviction) to neutralize OOM/DoS flooding attacks.
 */
class ReplayGuard(
    private val maxCacheEntries: Int = 4096,
    private val maxClockSkewMs: Long = 10 * 60 * 1000L // ±10 minutes default window
) {
    private val lock = ReentrantLock()
    private val seenIds = object : LinkedHashMap<String, Long>(maxCacheEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean {
            return size > maxCacheEntries
        }
    }
    private val peerSequenceCounters = HashMap<String, Long>()

    @Volatile
    var duplicatesDropped: Long = 0
        private set

    @Volatile
    var staleDropped: Long = 0
        private set

    /**
     * Checks whether a packet ID is fresh and within the acceptable timestamp window.
     * If accepted, atomically marks the ID as seen.
     *
     * @param messageId globally unique packet or Nostr event ID (hex).
     * @param packetTimestampMs packet creation timestamp in epoch milliseconds.
     * @param nowMs current local clock in epoch milliseconds.
     * @param ignoreTimestampWindow true only for intentionally randomized NIP-17 Gift Wrap timestamps.
     */
    fun acceptPacket(
        messageId: String,
        packetTimestampMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        ignoreTimestampWindow: Boolean = false
    ): Boolean = lock.withLock {
        if (!ignoreTimestampWindow && abs(nowMs - packetTimestampMs) > maxClockSkewMs) {
            staleDropped++
            return false
        }
        if (seenIds.containsKey(messageId)) {
            duplicatesDropped++
            return false
        }
        seenIds[messageId] = nowMs
        return true
    }

    /**
     * Validates a strictly increasing monotonic sequence counter for a specific peer session.
     * Used inside decrypted Signal/Noise envelopes where ordering matters.
     */
    fun acceptSequence(peerId: String, sequence: Long): Boolean = lock.withLock {
        if (sequence < 0) return false
        val last = peerSequenceCounters[peerId]
        if (last != null && sequence <= last) {
            duplicatesDropped++
            return false
        }
        peerSequenceCounters[peerId] = sequence
        return true
    }

    fun hasSeen(messageId: String): Boolean = lock.withLock {
        seenIds.containsKey(messageId)
    }

    /** Wipes all replay tracking state during emergency panic wipe. */
    fun clear() = lock.withLock {
        seenIds.clear()
        peerSequenceCounters.clear()
        duplicatesDropped = 0
        staleDropped = 0
    }
}
