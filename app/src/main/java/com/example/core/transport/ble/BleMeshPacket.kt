package com.example.core.transport.ble

import com.example.core.crypto.CryptoUtils
import com.example.core.crypto.CryptoUtils.toHex
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

enum class BlePacketType(val code: Byte) {
    PRESENCE_BEACON(0x01),
    NOISE_HANDSHAKE(0x02),
    ENCRYPTED_DM(0x03),
    GROUP_FRAME(0x04),
    PREKEY_BUNDLE(0x05),
    ACK_RECEIPT(0x06),
    FILE_CHUNK(0x07);

    companion object {
        fun fromCode(code: Byte): BlePacketType? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Binary wire format for Gereh BLE Mesh multi-hop packets.
 *
 * SECURITY RATIONALE:
 * - Relays NEVER see plaintext messages, filenames, phone numbers, or static long-term IDs.
 * - `ephemeralRouteTag` rotates every 15 minutes per geohash zone to thwart tracking/correlation.
 * - `ttl` is strictly capped at [MAX_HOPS] (7 hops) to bound flood amplification & battery drain.
 * - `messageId` (16 bytes) enables cross-hop deduplication without inspecting encrypted `payload`.
 * - CRC32 guards against BLE radio bit-flips before feeding bytes into AEAD / Noise decoders.
 *
 * Header layout (45 bytes fixed, big-endian):
 *   [0..1]   Magic: 0x47, 0x52 ("GR")
 *   [2]      Version: 0x01
 *   [3]      PacketType (1 byte)
 *   [4]      TTL (1 byte, 0..7)
 *   [5]      HopCount (1 byte, 0..7)
 *   [6..7]   FragmentIndex (uint16)
 *   [8..9]   FragmentTotal (uint16)
 *   [10..25] MessageId (16 bytes)
 *   [26..33] EphemeralRouteTag (8 bytes)
 *   [34..41] TimestampMs (int64)
 *   [42..43] PayloadLength (uint16)
 *   [44..]   SealedPayload (N bytes)
 *   [end-4..end] CRC32 of header + payload (4 bytes)
 */
data class BleMeshPacket(
    val type: BlePacketType,
    val ttl: Int = MAX_HOPS,
    val hopCount: Int = 0,
    val fragmentIndex: Int = 0,
    val fragmentTotal: Int = 1,
    val messageId: ByteArray = CryptoUtils.randomBytes(16),
    val ephemeralRouteTag: ByteArray = CryptoUtils.randomBytes(8),
    val timestampMs: Long = System.currentTimeMillis(),
    val payload: ByteArray
) {
    init {
        require(ttl in 0..MAX_HOPS) { "TTL must be in 0..$MAX_HOPS" }
        require(hopCount in 0..MAX_HOPS) { "HopCount must be in 0..$MAX_HOPS" }
        require(messageId.size == 16) { "MessageId must be 16 bytes" }
        require(ephemeralRouteTag.size == 8) { "EphemeralRouteTag must be 8 bytes" }
        require(fragmentTotal >= 1) { "FragmentTotal must be >= 1" }
        require(fragmentIndex in 0 until fragmentTotal) { "Invalid fragment index" }
        require(payload.size <= MAX_FRAME_PAYLOAD_BYTES) {
            "Single BLE frame payload exceeds $MAX_FRAME_PAYLOAD_BYTES bytes; fragment first"
        }
    }

    val messageIdHex: String
        get() = messageId.toHex()

    val dedupKey: String
        get() = "${messageIdHex}:$fragmentIndex/$fragmentTotal"

    fun encode(): ByteArray {
        val totalSize = HEADER_SIZE + payload.size + CRC_SIZE
        val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.BIG_ENDIAN)
        buf.put(MAGIC_0)
        buf.put(MAGIC_1)
        buf.put(VERSION)
        buf.put(type.code)
        buf.put(ttl.toByte())
        buf.put(hopCount.toByte())
        buf.putShort(fragmentIndex.toShort())
        buf.putShort(fragmentTotal.toShort())
        buf.put(messageId)
        buf.put(ephemeralRouteTag)
        buf.putLong(timestampMs)
        buf.putShort(payload.size.toShort())
        buf.put(payload)

        val bodyBytes = buf.array().copyOfRange(0, HEADER_SIZE + payload.size)
        val crc = CRC32().apply { update(bodyBytes) }.value.toInt()
        buf.putInt(crc)
        return buf.array()
    }

    fun nextHopCopy(): BleMeshPacket? {
        if (ttl <= 0 || hopCount >= MAX_HOPS) return null
        return copy(ttl = ttl - 1, hopCount = hopCount + 1)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BleMeshPacket) return false
        return type == other.type &&
            ttl == other.ttl &&
            hopCount == other.hopCount &&
            fragmentIndex == other.fragmentIndex &&
            fragmentTotal == other.fragmentTotal &&
            timestampMs == other.timestampMs &&
            messageId.contentEquals(other.messageId) &&
            ephemeralRouteTag.contentEquals(other.ephemeralRouteTag) &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = type.hashCode()
        result = 31 * result + messageId.contentHashCode()
        result = 31 * result + fragmentIndex
        result = 31 * result + payload.contentHashCode()
        return result
    }

    companion object {
        const val MAGIC_0: Byte = 0x47 // 'G'
        const val MAGIC_1: Byte = 0x52 // 'R'
        const val VERSION: Byte = 0x01
        const val HEADER_SIZE = 44
        const val CRC_SIZE = 4
        const val MAX_HOPS = 7
        const val DEFAULT_MTU_PAYLOAD_BYTES = 180
        const val MAX_FRAME_PAYLOAD_BYTES = 460

        fun decode(raw: ByteArray): BleMeshPacket? {
            if (raw.size < HEADER_SIZE + CRC_SIZE) return null
            val bodyLen = raw.size - CRC_SIZE
            val buf = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN)

            val m0 = buf.get()
            val m1 = buf.get()
            val ver = buf.get()
            if (m0 != MAGIC_0 || m1 != MAGIC_1 || ver != VERSION) return null

            val expectedCrc = CRC32().apply { update(raw, 0, bodyLen) }.value.toInt()
            val actualCrc = ByteBuffer.wrap(raw, bodyLen, CRC_SIZE).order(ByteOrder.BIG_ENDIAN).int
            if (expectedCrc != actualCrc) return null

            val type = BlePacketType.fromCode(buf.get()) ?: return null
            val ttl = buf.get().toInt() and 0xFF
            val hopCount = buf.get().toInt() and 0xFF
            if (ttl > MAX_HOPS || hopCount > MAX_HOPS) return null

            val fragIdx = buf.short.toInt() and 0xFFFF
            val fragTotal = buf.short.toInt() and 0xFFFF
            if (fragTotal < 1 || fragIdx >= fragTotal) return null

            val msgId = ByteArray(16).also { buf.get(it) }
            val routeTag = ByteArray(8).also { buf.get(it) }
            val ts = buf.long
            val payloadLen = buf.short.toInt() and 0xFFFF
            if (HEADER_SIZE + payloadLen != bodyLen || payloadLen > MAX_FRAME_PAYLOAD_BYTES) return null

            val payload = ByteArray(payloadLen).also { buf.get(it) }
            return BleMeshPacket(
                type = type,
                ttl = ttl,
                hopCount = hopCount,
                fragmentIndex = fragIdx,
                fragmentTotal = fragTotal,
                messageId = msgId,
                ephemeralRouteTag = routeTag,
                timestampMs = ts,
                payload = payload
            )
        }
    }
}
