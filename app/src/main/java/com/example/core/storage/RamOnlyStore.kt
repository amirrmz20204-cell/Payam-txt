package com.example.core.storage

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Strictly volatile in-memory message & conversation store used when RAM-only mode is active.
 *
 * SECURITY RATIONALE:
 * - Zero disk I/O: messages, attachments, and conversation metadata NEVER touch flash storage
 *   or SQLite/SQLCipher WAL files.
 * - Instant erasure when the app closes or emergency triple-tap wipe triggers.
 */
class RamOnlyStore {
    private val conversations = MutableStateFlow<Map<String, ConversationEntity>>(emptyMap())
    private val messages = MutableStateFlow<Map<String, List<MessageEntity>>>(emptyMap())

    fun observeConversations(): Flow<List<ConversationEntity>> =
        conversations.map { map ->
            map.values.sortedWith(
                compareByDescending<ConversationEntity> { it.isPinned }
                    .thenByDescending { it.lastMessageTimestamp }
            )
        }

    fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
        messages.map { it[conversationId].orEmpty().sortedBy { msg -> msg.timestamp } }

    fun getConversation(id: String): ConversationEntity? = conversations.value[id]

    fun upsertConversation(entity: ConversationEntity) {
        conversations.update { it + (entity.id to entity) }
    }

    fun upsertMessage(entity: MessageEntity) {
        messages.update { current ->
            val list = current[entity.conversationId].orEmpty().filterNot { it.id == entity.id } + entity
            current + (entity.conversationId to list)
        }
    }

    fun deleteMessage(conversationId: String, messageId: String) {
        messages.update { current ->
            val list = current[conversationId].orEmpty().filterNot { it.id == messageId }
            current + (conversationId to list)
        }
    }

    fun purgeExpired(nowMs: Long) {
        messages.update { current ->
            current.mapValues { (_, list) ->
                list.filter { it.expiresAtMs == null || it.expiresAtMs > nowMs }
            }
        }
    }

    fun wipe() {
        conversations.value = emptyMap()
        messages.value = emptyMap()
    }
}
