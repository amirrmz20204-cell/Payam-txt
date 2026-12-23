package com.example.core.storage

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class ConversationType {
    DIRECT,
    GROUP,
    CHANNEL,
    SAVED_NOTES
}

enum class TransportKind {
    BLE_MESH,
    NOSTR_TOR,
    NOSTR_DIRECT,
    LOCAL_SELF
}

enum class DeliveryState {
    PENDING,
    SENT_LOCAL,
    RELAYED_MESH,
    DELIVERED,
    READ,
    FAILED
}

/**
 * Room entities persisted exclusively inside the SQLCipher-encrypted database.
 * Zero plaintext messages ever touch unencrypted disk storage.
 */
@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val peerHumanTag: String, // e.g., "سارا·4821"
    val peerIdentityKeyHex: String,
    val peerNostrPubkeyHex: String = "",
    val type: String, // ConversationType.name
    val lastMessagePreview: String = "",
    val lastMessageTimestamp: Long = System.currentTimeMillis(),
    val unreadCount: Int = 0,
    val isPinned: Boolean = false,
    val isVerified: Boolean = false,
    val keyChangedWarning: Boolean = false,
    val lastHopCount: Int = 0,
    val lastTransport: String = TransportKind.BLE_MESH.name,
    val disappearingSeconds: Int = 0, // 0 = off
    val pinnedMessageId: String? = null,
    val isPasscodeLocked: Boolean = false,
    val passcodeSaltHex: String = "",
    val passcodeVerifierHex: String = "",
    val groupKeyVersion: Int = 1,
    val memberTagsCsv: String = ""
)

@Entity(tableName = "messages")
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    val senderTag: String,
    val isOutgoing: Boolean,
    val body: String,
    val timestamp: Long = System.currentTimeMillis(),
    val deliveryState: String = DeliveryState.SENT_LOCAL.name,
    val transport: String = TransportKind.BLE_MESH.name,
    val hopCount: Int = 0,
    val encryptionSuite: String = "Signal X3DH",
    val replyToMessageId: String? = null,
    val replyToPreview: String? = null,
    val reactionCsv: String = "", // e.g., "🔒,👍"
    val attachmentName: String? = null,
    val attachmentMime: String? = null,
    val attachmentSizeBytes: Long = 0L,
    val attachmentChunkCount: Int = 0,
    val attachmentSha256Short: String? = null,
    val expiresAtMs: Long? = null,
    val isPinned: Boolean = false
)

@Entity(tableName = "relays")
data class RelayEntity(
    @PrimaryKey val url: String,
    val label: String,
    val enabled: Boolean = true,
    val isConnected: Boolean = false,
    val lastLatencyMs: Long = -1L,
    val invalidSignaturesDropped: Int = 0,
    val lastError: String = ""
)

@Entity(tableName = "crash_logs")
data class LocalCrashLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val component: String,
    val summary: String,
    val stackTrace: String
)
