package com.example

import android.app.Application
import com.example.core.crypto.ReplayGuard
import com.example.core.crypto.SignalEngineProvider
import com.example.core.identity.IdentityManager
import com.example.core.repository.MeshRepository
import com.example.core.storage.GerehDatabase
import com.example.core.storage.KeystoreKeyManager
import com.example.core.storage.LocalCrashReporter
import com.example.core.storage.SecurityPreferences
import com.example.core.transport.ble.BluetoothMeshService
import com.example.core.transport.ble.MeshRoutingEngine
import com.example.core.transport.nostr.NostrRelayService
import com.example.core.transport.router.TransportRouter

/**
 * Application-scoped dependency graph using simple constructor injection (no Hilt overhead).
 * Strictly zero Firebase, zero analytics, zero advertising IDs.
 */
class GerehApplication : Application() {

    lateinit var keyManager: KeystoreKeyManager
        private set
    lateinit var preferences: SecurityPreferences
        private set
    lateinit var identityManager: IdentityManager
        private set
    lateinit var bleMeshService: BluetoothMeshService
        private set
    lateinit var nostrRelayService: NostrRelayService
        private set
    lateinit var transportRouter: TransportRouter
        private set
    lateinit var repository: MeshRepository
        private set

    override fun onCreate() {
        super.onCreate()
        keyManager = KeystoreKeyManager(this)
        preferences = SecurityPreferences(this)
        identityManager = IdentityManager()

        val sharedReplayGuard = ReplayGuard()
        val meshRouting = MeshRoutingEngine(replayGuard = sharedReplayGuard)
        bleMeshService = BluetoothMeshService(this, meshRouting)
        nostrRelayService = NostrRelayService(replayGuard = sharedReplayGuard)
        transportRouter = TransportRouter(bleMeshService, nostrRelayService)

        val signalEngine = SignalEngineProvider.create()

        repository = MeshRepository(
            context = this,
            keyManager = keyManager,
            preferences = preferences,
            identityManager = identityManager,
            signalEngine = signalEngine,
            bleMeshService = bleMeshService,
            nostrRelayService = nostrRelayService,
            transportRouter = transportRouter
        )

        runCatching {
            val db = GerehDatabase.getInstance(this, keyManager)
            LocalCrashReporter(db.crashLogDao(), preferences).installHandler()
        }
    }
}
