package com.example.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.identity.HumanFingerprintFormatter
import com.example.core.repository.AttachmentPayload
import com.example.core.repository.MeshRepository
import com.example.core.repository.SelfTestReport
import com.example.core.storage.ConversationEntity
import com.example.core.storage.ConversationType
import com.example.core.storage.MessageEntity
import com.example.core.storage.RelayEntity
import com.example.core.storage.TransportMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class ChatFilterTab(val labelFa: String) {
    ALL("همه"),
    DIRECT("شخصی"),
    GROUPS("گروه‌ها"),
    CHANNELS("کانال‌ها")
}

sealed interface GerehScreen {
    data object Chats : GerehScreen
    data class ChatDetail(val conversationId: String) : GerehScreen
    data class PeerVerify(val conversationId: String) : GerehScreen
    data object Relays : GerehScreen
    data object Security : GerehScreen
}

class GerehViewModel(val repository: MeshRepository) : ViewModel() {

    val activeIdentity = repository.activeIdentity
    val settings = repository.settings
    val lastNotice = repository.lastNotice
    val bleStatus = repository.bleMeshService.status
    val bleNearbyPeers = repository.bleMeshService.nearbyPeers
    val bleStats = repository.bleMeshService.routingEngine.stats
    val nostrStatuses = repository.nostrRelayService.statuses
    val nostrInvalidDropped = repository.nostrRelayService.totalInvalidDropped

    val conversations: StateFlow<List<ConversationEntity>> = repository.conversations
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val relays: StateFlow<List<RelayEntity>> = repository.relays
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val crashLogs = repository.crashLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _currentScreen = MutableStateFlow<GerehScreen>(GerehScreen.Chats)
    val currentScreen: StateFlow<GerehScreen> = _currentScreen.asStateFlow()

    private val _selectedFilter = MutableStateFlow(ChatFilterTab.ALL)
    val selectedFilter: StateFlow<ChatFilterTab> = _selectedFilter.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _panicTapCount = MutableStateFlow(0)
    val panicTapCount: StateFlow<Int> = _panicTapCount.asStateFlow()
    private var lastPanicTapMs: Long = 0L

    private val _pendingAttachment = MutableStateFlow<AttachmentPayload?>(null)
    val pendingAttachment: StateFlow<AttachmentPayload?> = _pendingAttachment.asStateFlow()

    private val _selfTestReport = MutableStateFlow<SelfTestReport?>(null)
    val selfTestReport: StateFlow<SelfTestReport?> = _selfTestReport.asStateFlow()

    private val _isRunningSelfTest = MutableStateFlow(false)
    val isRunningSelfTest: StateFlow<Boolean> = _isRunningSelfTest.asStateFlow()

    init {
        viewModelScope.launch {
            repository.initializeDefaultsIfNeeded()
        }
    }

    fun navigateTo(screen: GerehScreen) {
        _currentScreen.value = screen
    }

    fun navigateBack() {
        _currentScreen.value = when (val s = _currentScreen.value) {
            is GerehScreen.PeerVerify -> GerehScreen.ChatDetail(s.conversationId)
            is GerehScreen.ChatDetail -> GerehScreen.Chats
            GerehScreen.Relays, GerehScreen.Security -> GerehScreen.Chats
            GerehScreen.Chats -> GerehScreen.Chats
        }
    }

    fun setFilter(tab: ChatFilterTab) {
        _selectedFilter.value = tab
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun filteredConversations(all: List<ConversationEntity>, tab: ChatFilterTab, query: String): List<ConversationEntity> {
        val byTab = when (tab) {
            ChatFilterTab.ALL -> all
            ChatFilterTab.DIRECT -> all.filter {
                it.type == ConversationType.DIRECT.name || it.type == ConversationType.SAVED_NOTES.name
            }
            ChatFilterTab.GROUPS -> all.filter { it.type == ConversationType.GROUP.name }
            ChatFilterTab.CHANNELS -> all.filter { it.type == ConversationType.CHANNEL.name }
        }
        val q = query.trim().lowercase()
        if (q.isEmpty()) return byTab
        return byTab.filter {
            it.title.lowercase().contains(q) ||
                it.peerHumanTag.lowercase().contains(q) ||
                it.lastMessagePreview.lowercase().contains(q)
        }
    }

    fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
        repository.observeMessages(conversationId)

    fun completeOnboarding(alias: String) {
        viewModelScope.launch {
            repository.completeOnboarding(alias)
        }
    }

    fun createDirectChat(alias: String, pubkeyOrCode: String) {
        viewModelScope.launch {
            val id = repository.createDirectChat(alias, pubkeyOrCode)
            _currentScreen.value = GerehScreen.ChatDetail(id)
        }
    }

    fun createGroupChat(title: String, membersCsv: String) {
        viewModelScope.launch {
            val id = repository.createGroupChat(title, membersCsv)
            _currentScreen.value = GerehScreen.ChatDetail(id)
        }
    }

    fun createPasscodeChannel(title: String, passcode: String) {
        viewModelScope.launch {
            val id = repository.createPasscodeChannel(title, passcode)
            _currentScreen.value = GerehScreen.ChatDetail(id)
        }
    }

    fun unlockChannel(conversationId: String, passcode: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = repository.verifyAndUnlockChannel(conversationId, passcode)
            onResult(ok)
        }
    }

    fun rotateGroupKey(conversationId: String, updatedMembersCsv: String) {
        viewModelScope.launch {
            repository.rotateGroupKey(conversationId, updatedMembersCsv)
        }
    }

    fun pickAttachment(uri: Uri) {
        viewModelScope.launch {
            _pendingAttachment.value = repository.readAttachmentFromUri(uri)
        }
    }

    fun clearPendingAttachment() {
        _pendingAttachment.value = null
    }

    fun sendMessage(conversationId: String, text: String, replyTo: MessageEntity?) {
        val attachment = _pendingAttachment.value
        _pendingAttachment.value = null
        viewModelScope.launch {
            repository.sendMessage(conversationId, text, replyTo, attachment)
        }
    }

    fun toggleReaction(conversationId: String, messageId: String, emoji: String) {
        viewModelScope.launch { repository.toggleReaction(conversationId, messageId, emoji) }
    }

    fun pinMessage(conversationId: String, message: MessageEntity) {
        viewModelScope.launch { repository.pinMessage(conversationId, message) }
    }

    fun deleteMessage(conversationId: String, messageId: String) {
        viewModelScope.launch { repository.deleteMessage(conversationId, messageId) }
    }

    fun setDisappearingTimer(conversationId: String, seconds: Int) {
        viewModelScope.launch { repository.setDisappearingTimer(conversationId, seconds) }
    }

    fun setPeerVerified(conversationId: String, verified: Boolean) {
        viewModelScope.launch { repository.setPeerVerified(conversationId, verified) }
    }

    fun toggleConversationPinned(conversationId: String) {
        viewModelScope.launch { repository.toggleConversationPinned(conversationId) }
    }

    fun computeSafetyNumber(remoteKeyHex: String): String {
        val local = activeIdentity.value ?: return "00000 00000 00000 00000"
        val remoteBytes = runCatching {
            remoteKeyHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        }.getOrDefault(local.noiseStaticPublic)
        return HumanFingerprintFormatter.computeSafetyNumber(local.noiseStaticPublic, remoteBytes)
    }

    fun setTransportMode(mode: TransportMode) = repository.setTransportMode(mode)
    fun setTorArtiEnabled(enabled: Boolean) = repository.setTorArtiEnabled(enabled)
    fun setRamOnlyMode(enabled: Boolean) = repository.setRamOnlyMode(enabled)
    fun setLocalCrashOptIn(enabled: Boolean) = repository.setLocalCrashOptIn(enabled)
    fun setMaxMeshHops(hops: Int) = repository.setMaxMeshHops(hops)
    fun setEphemeralGeohash(enabled: Boolean, zone: String) = repository.setEphemeralGeohash(enabled, zone)
    fun setDarkTheme(dark: Boolean) = repository.setDarkTheme(dark)

    fun addRelay(url: String, label: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch { onResult(repository.addRelay(url, label)) }
    }

    fun toggleRelay(relay: RelayEntity, enabled: Boolean) {
        viewModelScope.launch { repository.toggleRelay(relay, enabled) }
    }

    fun deleteRelay(url: String) {
        viewModelScope.launch { repository.deleteRelay(url) }
    }

    fun clearCrashLogs() {
        viewModelScope.launch { repository.clearCrashLogs() }
    }

    fun runSelfTest() {
        if (_isRunningSelfTest.value) return
        viewModelScope.launch {
            _isRunningSelfTest.value = true
            _selfTestReport.value = repository.runCryptographicSelfTest()
            _isRunningSelfTest.value = false
        }
    }

    /**
     * Triple-tap emergency panic wipe detector (within 2.2 seconds window).
     */
    fun registerPanicTap(onWiped: () -> Unit = {}) {
        val now = System.currentTimeMillis()
        val count = if (now - lastPanicTapMs <= 2200L) _panicTapCount.value + 1 else 1
        lastPanicTapMs = now
        if (count >= 3) {
            _panicTapCount.value = 0
            viewModelScope.launch {
                repository.executeEmergencyWipe()
                _currentScreen.value = GerehScreen.Chats
                onWiped()
            }
        } else {
            _panicTapCount.value = count
        }
    }

    fun clearNotice() = repository.clearNotice()

    class Factory(private val repository: MeshRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            GerehViewModel(repository) as T
    }
}
