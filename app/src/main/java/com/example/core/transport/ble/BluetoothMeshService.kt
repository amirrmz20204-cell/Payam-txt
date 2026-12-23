package com.example.core.transport.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class DiscoveredBlePeer(
    val ephemeralTagHex: String,
    val addressHash: String,
    val rssi: Int,
    val estimatedHops: Int = 1,
    val lastSeenMs: Long = System.currentTimeMillis()
)

sealed interface BleMeshStatus {
    data object Idle : BleMeshStatus
    data object PermissionRequired : BleMeshStatus
    data object BluetoothDisabled : BleMeshStatus
    data object HardwareUnavailable : BleMeshStatus
    data class Active(val connectedCount: Int, val advertising: Boolean, val scanning: Boolean) : BleMeshStatus
    data class Error(val messageFa: String) : BleMeshStatus
}

/**
 * Direct Android Bluetooth Low Energy (BLE) Mesh transport — ZERO Google Nearby Connections!
 *
 * SECURITY RATIONALE:
 * - Uses native Android `BluetoothLeAdvertiser`, `BluetoothLeScanner`, `BluetoothGattServer`,
 *   and `BluetoothGatt` directly so it works on stripped/de-Googled devices inside an offline
 *   or national-intranet environment.
 * - Broadcasts ONLY the fixed Gereh Service UUID and rotating ephemeral routing tag —
 *   NEVER static identity keys, device names, or plaintext.
 * - Handles runtime permission checks gracefully on Android 12+ (`BLUETOOTH_SCAN`,
 *   `BLUETOOTH_ADVERTISE`, `BLUETOOTH_CONNECT`) and Android <=11.
 */
class BluetoothMeshService(
    private val context: Context,
    val routingEngine: MeshRoutingEngine = MeshRoutingEngine()
) {
    companion object {
        // Custom 128-bit UUIDs for Gereh BLE Mesh service & encrypted packet characteristic
        val MESH_SERVICE_UUID: UUID = UUID.fromString("6f7a1c00-4821-4e7b-9a3c-001122334455")
        val PACKET_CHAR_UUID: UUID = UUID.fromString("6f7a1c01-4821-4e7b-9a3c-001122334455")
    }

    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(BluetoothManager::class.java)
    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanner: BluetoothLeScanner? = null
    private var gattServer: BluetoothGattServer? = null
    private val activeClients = ConcurrentHashMap<String, BluetoothGatt>()
    private val connectedCentralDevices = ConcurrentHashMap<String, BluetoothDevice>()

    private val _status = MutableStateFlow<BleMeshStatus>(BleMeshStatus.Idle)
    val status: StateFlow<BleMeshStatus> = _status.asStateFlow()

    private val _nearbyPeers = MutableStateFlow<List<DiscoveredBlePeer>>(emptyList())
    val nearbyPeers: StateFlow<List<DiscoveredBlePeer>> = _nearbyPeers.asStateFlow()

    private val _incomingSealedPackets = MutableSharedFlow<Pair<BleMeshPacket, ByteArray?>>(extraBufferCapacity = 64)
    val incomingSealedPackets: SharedFlow<Pair<BleMeshPacket, ByteArray?>> = _incomingSealedPackets.asSharedFlow()

    fun hasRequiredPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                android.Manifest.permission.BLUETOOTH_SCAN,
                android.Manifest.permission.BLUETOOTH_ADVERTISE,
                android.Manifest.permission.BLUETOOTH_CONNECT
            ).all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
        } else {
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    @SuppressLint("MissingPermission")
    fun startMesh() {
        val adapter = bluetoothAdapter
        if (adapter == null) {
            _status.value = BleMeshStatus.HardwareUnavailable
            return
        }
        if (!hasRequiredPermissions()) {
            _status.value = BleMeshStatus.PermissionRequired
            return
        }
        if (!adapter.isEnabled) {
            _status.value = BleMeshStatus.BluetoothDisabled
            return
        }

        val serverStarted = startGattServer()
        val advStarted = startAdvertising()
        val scanStarted = startScanning()

        if (!serverStarted && !advStarted && !scanStarted) {
            _status.value = BleMeshStatus.Error("راه‌اندازی BLE روی این دستگاه پشتیبانی نمی‌شود")
            return
        }
        _status.value = BleMeshStatus.Active(
            connectedCount = activeClients.size + connectedCentralDevices.size,
            advertising = advStarted,
            scanning = scanStarted
        )
    }

    @SuppressLint("MissingPermission")
    fun stopMesh() {
        runCatching { advertiser?.stopAdvertising(advertiseCallback) }
        runCatching { scanner?.stopScan(scanCallback) }
        activeClients.values.forEach { runCatching { it.close() } }
        activeClients.clear()
        connectedCentralDevices.clear()
        runCatching { gattServer?.close() }
        gattServer = null
        _status.value = BleMeshStatus.Idle
    }

    /**
     * Broadcasts an encrypted payload across connected BLE mesh peers, fragmenting automatically
     * into MTU-safe frames with TTL = [maxHops].
     */
    fun broadcastEncryptedPayload(
        type: BlePacketType,
        sealedCiphertext: ByteArray,
        ephemeralRouteTag: ByteArray,
        maxHops: Int = BleMeshPacket.MAX_HOPS
    ): Int {
        val frames = routingEngine.fragmenter.fragment(
            type = type,
            fullEncryptedPayload = sealedCiphertext,
            ephemeralRouteTag = ephemeralRouteTag,
            ttl = maxHops.coerceIn(1, BleMeshPacket.MAX_HOPS)
        )
        frames.forEach { frame ->
            routingEngine.recordOutbound(frame)
            transmitRawFrame(frame.encode())
        }
        return frames.size
    }

    @SuppressLint("MissingPermission")
    private fun transmitRawFrame(rawFrame: ByteArray) {
        if (!hasRequiredPermissions()) return
        // Notify connected centrals via GATT Server
        val server = gattServer
        val char = server?.getService(MESH_SERVICE_UUID)?.getCharacteristic(PACKET_CHAR_UUID)
        if (server != null && char != null) {
            connectedCentralDevices.values.forEach { device ->
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        server.notifyCharacteristicChanged(device, char, false, rawFrame)
                    } else {
                        @Suppress("DEPRECATION")
                        char.value = rawFrame
                        @Suppress("DEPRECATION")
                        server.notifyCharacteristicChanged(device, char, false)
                    }
                }
            }
        }
        // Write to connected peripherals via GATT clients
        activeClients.values.forEach { gatt ->
            val remoteChar = gatt.getService(MESH_SERVICE_UUID)?.getCharacteristic(PACKET_CHAR_UUID)
            if (remoteChar != null) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        gatt.writeCharacteristic(
                            remoteChar,
                            rawFrame,
                            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        remoteChar.value = rawFrame
                        @Suppress("DEPRECATION")
                        gatt.writeCharacteristic(remoteChar)
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startGattServer(): Boolean = runCatching {
        val server = bluetoothManager?.openGattServer(context, gattServerCallback) ?: return false
        val service = BluetoothGattService(MESH_SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val char = BluetoothGattCharacteristic(
            PACKET_CHAR_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ or
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or
                BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ or BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        service.addCharacteristic(char)
        server.addService(service)
        gattServer = server
        true
    }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    private fun startAdvertising(): Boolean = runCatching {
        val adv = bluetoothAdapter?.bluetoothLeAdvertiser ?: return false
        advertiser = adv
        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
            .setConnectable(true)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .build()
        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(false) // NEVER leak device name over BLE advertisements
            .addServiceUuid(ParcelUuid(MESH_SERVICE_UUID))
            .build()
        adv.startAdvertising(settings, data, advertiseCallback)
        true
    }.getOrDefault(false)

    @SuppressLint("MissingPermission")
    private fun startScanning(): Boolean = runCatching {
        val sc = bluetoothAdapter?.bluetoothLeScanner ?: return false
        scanner = sc
        val filter = ScanFilter.Builder()
            .setServiceUuid(ParcelUuid(MESH_SERVICE_UUID))
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
            .build()
        sc.startScan(listOf(filter), settings, scanCallback)
        true
    }.getOrDefault(false)

    private val advertiseCallback = object : AdvertiseCallback() {}

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val addrHash = Integer.toHexString(device.address.hashCode())
            _nearbyPeers.update { current ->
                val filtered = current.filterNot { it.addressHash == addrHash }
                (filtered + DiscoveredBlePeer(
                    ephemeralTagHex = addrHash.take(8).padStart(8, '0'),
                    addressHash = addrHash,
                    rssi = result.rssi,
                    estimatedHops = 1,
                    lastSeenMs = System.currentTimeMillis()
                )).takeLast(32)
            }
            if (!activeClients.containsKey(device.address) && hasRequiredPermissions()) {
                runCatching {
                    device.connectGatt(context, false, gattClientCallback, BluetoothDevice.TRANSPORT_LE)
                }
            }
        }
    }

    private val gattServerCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectedCentralDevices[device.address] = device
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connectedCentralDevices.remove(device.address)
            }
            updateActiveCount()
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (value != null && characteristic.uuid == PACKET_CHAR_UUID) {
                handleIncomingRaw(value)
            }
            if (responseNeeded && hasRequiredPermissions()) {
                runCatching {
                    @SuppressLint("MissingPermission")
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null)
                }
            }
        }
    }

    private val gattClientCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                activeClients[gatt.device.address] = gatt
                runCatching { gatt.requestMtu(247) }
                runCatching { gatt.discoverServices() }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                activeClients.remove(gatt.device.address)
                runCatching { gatt.close() }
            }
            updateActiveCount()
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            val char = gatt.getService(MESH_SERVICE_UUID)?.getCharacteristic(PACKET_CHAR_UUID) ?: return
            runCatching { gatt.setCharacteristicNotification(char, true) }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (characteristic.uuid == PACKET_CHAR_UUID) {
                @Suppress("DEPRECATION")
                characteristic.value?.let { handleIncomingRaw(it) }
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            if (characteristic.uuid == PACKET_CHAR_UUID) {
                handleIncomingRaw(value)
            }
        }
    }

    private fun handleIncomingRaw(rawBytes: ByteArray) {
        when (val outcome = routingEngine.processIncomingRaw(rawBytes)) {
            is MeshRoutingEngine.RouteOutcome.Dropped -> Unit
            is MeshRoutingEngine.RouteOutcome.Accepted -> {
                _incomingSealedPackets.tryEmit(outcome.packet to outcome.reassembledPayload)
                outcome.relayForwardPacket?.let { nextHop ->
                    // Multi-hop blind relay: forwards sealed bytes without decrypting or logging
                    transmitRawFrame(nextHop.encode())
                }
            }
        }
    }

    private fun updateActiveCount() {
        val current = _status.value
        if (current is BleMeshStatus.Active) {
            _status.value = current.copy(connectedCount = activeClients.size + connectedCentralDevices.size)
        }
    }

    fun clearAll() {
        stopMesh()
        routingEngine.clear()
        _nearbyPeers.value = emptyList()
    }
}
