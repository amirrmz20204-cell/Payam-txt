package com.example

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.transport.ble.MeshForegroundService
import com.example.ui.GerehScreen
import com.example.ui.GerehViewModel
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.ChatsListScreen
import com.example.ui.screens.OnboardingScreen
import com.example.ui.screens.PeerVerificationScreen
import com.example.ui.screens.RelaySettingsScreen
import com.example.ui.screens.SecurityCenterScreen
import com.example.ui.theme.GerehTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as GerehApplication

        setContent {
            val vm: GerehViewModel = viewModel(factory = GerehViewModel.Factory(app.repository))
            val settings by vm.settings.collectAsStateWithLifecycle()

            GerehTheme(darkTheme = settings.darkTheme) {
                GerehAppRoot(viewModel = vm)
            }
        }
    }
}

@Composable
fun GerehAppRoot(viewModel: GerehViewModel) {
    val context = LocalContext.current
    val identity by viewModel.activeIdentity.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val screen by viewModel.currentScreen.collectAsStateWithLifecycle()
    val conversations by viewModel.conversations.collectAsStateWithLifecycle()
    val relays by viewModel.relays.collectAsStateWithLifecycle()
    val relayStatuses by viewModel.nostrStatuses.collectAsStateWithLifecycle()
    val totalInvalidDropped by viewModel.nostrInvalidDropped.collectAsStateWithLifecycle()
    val bleStatus by viewModel.bleStatus.collectAsStateWithLifecycle()
    val blePeers by viewModel.bleNearbyPeers.collectAsStateWithLifecycle()
    val bleStats by viewModel.bleStats.collectAsStateWithLifecycle()
    val selectedFilter by viewModel.selectedFilter.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val panicTapCount by viewModel.panicTapCount.collectAsStateWithLifecycle()
    val pendingAttachment by viewModel.pendingAttachment.collectAsStateWithLifecycle()
    val selfTestReport by viewModel.selfTestReport.collectAsStateWithLifecycle()
    val isRunningSelfTest by viewModel.isRunningSelfTest.collectAsStateWithLifecycle()
    val crashLogs by viewModel.crashLogs.collectAsStateWithLifecycle()
    val notice by viewModel.lastNotice.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(notice) {
        val msg = notice
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearNotice()
        }
    }

    // Runtime BLE & notification permission launcher (API 31+ least privilege)
    val blePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.any { it }) {
            MeshForegroundService.start(context)
        }
    }

    val requestStartBleMesh: () -> Unit = {
        val required = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
                add(Manifest.permission.BLUETOOTH_CONNECT)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
        blePermissionLauncher.launch(required)
    }

    if (identity == null || !settings.onboardingCompleted) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            contentWindowInsets = WindowInsets.safeDrawing
        ) { innerPadding ->
            OnboardingScreen(
                onCreateIdentity = { alias -> viewModel.completeOnboarding(alias) },
                modifier = Modifier.padding(innerPadding)
            )
        }
        return
    }

    val showBottomBar = screen is GerehScreen.Chats || screen is GerehScreen.Relays || screen is GerehScreen.Security
    val relaysConnectedCount = relayStatuses.values.count { it.connected }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    NavigationBarItem(
                        selected = screen is GerehScreen.Chats,
                        onClick = { viewModel.navigateTo(GerehScreen.Chats) },
                        icon = {
                            Icon(
                                if (screen is GerehScreen.Chats) Icons.Filled.ChatBubble else Icons.Outlined.ChatBubbleOutline,
                                contentDescription = stringResource(R.string.nav_chats)
                            )
                        },
                        label = { Text(stringResource(R.string.nav_chats)) },
                        modifier = Modifier.testTag("nav_chats_tab")
                    )
                    NavigationBarItem(
                        selected = screen is GerehScreen.Relays,
                        onClick = { viewModel.navigateTo(GerehScreen.Relays) },
                        icon = {
                            Icon(
                                if (screen is GerehScreen.Relays) Icons.Filled.Hub else Icons.Outlined.Hub,
                                contentDescription = stringResource(R.string.nav_relays)
                            )
                        },
                        label = { Text(stringResource(R.string.nav_relays)) },
                        modifier = Modifier.testTag("nav_relays_tab")
                    )
                    NavigationBarItem(
                        selected = screen is GerehScreen.Security,
                        onClick = { viewModel.navigateTo(GerehScreen.Security) },
                        icon = {
                            Icon(
                                if (screen is GerehScreen.Security) Icons.Filled.Shield else Icons.Outlined.Shield,
                                contentDescription = stringResource(R.string.nav_security)
                            )
                        },
                        label = { Text(stringResource(R.string.nav_security)) },
                        modifier = Modifier.testTag("nav_security_tab")
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (val active = screen) {
                is GerehScreen.Chats -> {
                    val filtered = remember(conversations, selectedFilter, searchQuery) {
                        viewModel.filteredConversations(conversations, selectedFilter, searchQuery)
                    }
                    ChatsListScreen(
                        identity = identity,
                        settings = settings,
                        conversations = filtered,
                        nearbyPeers = blePeers,
                        relaysConnectedCount = relaysConnectedCount,
                        selectedFilter = selectedFilter,
                        searchQuery = searchQuery,
                        panicTapCount = panicTapCount,
                        onSelectFilter = viewModel::setFilter,
                        onSearchChange = viewModel::setSearchQuery,
                        onPanicTap = { viewModel.registerPanicTap() },
                        onOpenConversation = { id -> viewModel.navigateTo(GerehScreen.ChatDetail(id)) },
                        onPinConversation = viewModel::toggleConversationPinned,
                        onCreateDirect = viewModel::createDirectChat,
                        onCreateGroup = viewModel::createGroupChat,
                        onCreateChannel = viewModel::createPasscodeChannel,
                        onOpenRelays = { viewModel.navigateTo(GerehScreen.Relays) }
                    )
                }

                is GerehScreen.ChatDetail -> {
                    val conv = conversations.firstOrNull { it.id == active.conversationId }
                    val messages by viewModel.observeMessages(active.conversationId)
                        .collectAsStateWithLifecycle(initialValue = emptyList())
                    if (conv != null) {
                        ChatScreen(
                            conversation = conv,
                            messages = messages,
                            ramOnlyMode = settings.ramOnlyMode,
                            pendingAttachment = pendingAttachment,
                            onBack = viewModel::navigateBack,
                            onOpenVerify = { viewModel.navigateTo(GerehScreen.PeerVerify(conv.id)) },
                            onSend = { text, reply -> viewModel.sendMessage(conv.id, text, reply) },
                            onPickAttachmentUri = viewModel::pickAttachment,
                            onClearAttachment = viewModel::clearPendingAttachment,
                            onToggleReaction = { msgId, emoji -> viewModel.toggleReaction(conv.id, msgId, emoji) },
                            onPinMessage = { msg -> viewModel.pinMessage(conv.id, msg) },
                            onDeleteMessage = { msgId -> viewModel.deleteMessage(conv.id, msgId) },
                            onSetDisappearingTimer = { sec -> viewModel.setDisappearingTimer(conv.id, sec) },
                            onUnlockChannel = { pass, cb -> viewModel.unlockChannel(conv.id, pass, cb) },
                            onRotateGroupKey = { members -> viewModel.rotateGroupKey(conv.id, members) }
                        )
                    } else {
                        LaunchedEffect(Unit) { viewModel.navigateBack() }
                    }
                }

                is GerehScreen.PeerVerify -> {
                    val conv = conversations.firstOrNull { it.id == active.conversationId }
                    if (conv != null) {
                        val safetyNumber = remember(conv.peerIdentityKeyHex, identity) {
                            viewModel.computeSafetyNumber(conv.peerIdentityKeyHex)
                        }
                        PeerVerificationScreen(
                            conversation = conv,
                            safetyNumber = safetyNumber,
                            onBack = viewModel::navigateBack,
                            onToggleVerified = { v -> viewModel.setPeerVerified(conv.id, v) }
                        )
                    } else {
                        LaunchedEffect(Unit) { viewModel.navigateBack() }
                    }
                }

                GerehScreen.Relays -> {
                    RelaySettingsScreen(
                        settings = settings,
                        relays = relays,
                        relayStatuses = relayStatuses,
                        totalInvalidDropped = totalInvalidDropped,
                        bleStatus = bleStatus,
                        bleStats = bleStats,
                        onTransportModeChange = viewModel::setTransportMode,
                        onTorToggle = viewModel::setTorArtiEnabled,
                        onMaxHopsChange = viewModel::setMaxMeshHops,
                        onGeohashToggle = viewModel::setEphemeralGeohash,
                        onStartBleService = requestStartBleMesh,
                        onStopBleService = { MeshForegroundService.stop(context) },
                        onAddRelay = viewModel::addRelay,
                        onToggleRelay = viewModel::toggleRelay,
                        onDeleteRelay = viewModel::deleteRelay
                    )
                }

                GerehScreen.Security -> {
                    SecurityCenterScreen(
                        identity = identity,
                        settings = settings,
                        crashLogs = crashLogs,
                        panicTapCount = panicTapCount,
                        selfTestReport = selfTestReport,
                        isRunningSelfTest = isRunningSelfTest,
                        onRamOnlyToggle = viewModel::setRamOnlyMode,
                        onCrashOptInToggle = viewModel::setLocalCrashOptIn,
                        onDarkThemeToggle = viewModel::setDarkTheme,
                        onPanicTap = { viewModel.registerPanicTap() },
                        onRunSelfTest = viewModel::runSelfTest,
                        onClearCrashLogs = viewModel::clearCrashLogs
                    )
                }
            }
        }
    }
}
