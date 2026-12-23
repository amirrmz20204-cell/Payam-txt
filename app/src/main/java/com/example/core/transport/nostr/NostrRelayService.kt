package com.example.core.transport.nostr

import com.example.core.crypto.ReplayGuard
import com.example.core.storage.RelayEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class NostrRelayStatus(
    val url: String,
    val connected: Boolean,
    val latencyMs: Long = -1L,
    val invalidSignaturesDropped: Int = 0,
    val lastError: String = ""
)

/**
 * Dynamic, zero-trust Nostr WebSocket relay pool with **Tor (Arti)** ON by default.
 *
 * SECURITY RATIONALE:
 * - **Fail-closed IP leak protection**: When `torArtiEnabled` is true (default), ALL
 *   OkHttp WebSocket connections route strictly through the local Arti SOCKS5 proxy
 *   (`127.0.0.1:9050`). If Arti is unreachable, connections fail cleanly and silently
 *   fall back to BLE Mesh — the user's real IP is NEVER leaked directly to relays!
 * - **Zero relay trust**: Every incoming `EVENT` is checked by [NostrCrypto.verifyEvent]
 *   (canonical SHA-256 ID + BIP-340 Schnorr signature) and deduplicated via [ReplayGuard].
 * - User owns and edits the relay list dynamically; no hardcoded central backend.
 */
class NostrRelayService(
    private val replayGuard: ReplayGuard = ReplayGuard()
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sockets = ConcurrentHashMap<String, WebSocket>()
    private val connectStartMs = ConcurrentHashMap<String, Long>()

    private val _statuses = MutableStateFlow<Map<String, NostrRelayStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, NostrRelayStatus>> = _statuses.asStateFlow()

    private val _verifiedEvents = MutableSharedFlow<Pair<String, NostrEvent>>(extraBufferCapacity = 64)
    val verifiedEvents: SharedFlow<Pair<String, NostrEvent>> = _verifiedEvents.asSharedFlow()

    private val _totalInvalidDropped = MutableStateFlow(0L)
    val totalInvalidDropped: StateFlow<Long> = _totalInvalidDropped.asStateFlow()

    @Volatile
    private var torEnabled: Boolean = true

    @Volatile
    private var torHost: String = "127.0.0.1"

    @Volatile
    private var torPort: Int = 9050

    fun hasReachableRelay(): Boolean = _statuses.value.values.any { it.connected }

    fun configureTor(enabled: Boolean, host: String = "127.0.0.1", port: Int = 9050) {
        val changed = torEnabled != enabled || torHost != host || torPort != port
        torEnabled = enabled
        torHost = host
        torPort = port
        if (changed) {
            disconnectAll()
        }
    }

    private fun buildClient(): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS) // WebSocket keep-open
            .pingInterval(30, TimeUnit.SECONDS)

        if (torEnabled) {
            // Route strictly through local Tor/Arti SOCKS5 listener — never bypass on failure
            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved(torHost, torPort))
            builder.proxy(proxy)
        }
        return builder.build()
    }

    /**
     * Validates relay URLs strictly (`wss://` only; `ws://` permitted ONLY for `.onion` or loopback).
     */
    fun isAllowedRelayUrl(rawUrl: String): Boolean {
        val url = rawUrl.trim().lowercase()
        if (url.startsWith("wss://") && url.length > 8) return true
        if (url.startsWith("ws://") && (url.contains(".onion") || url.contains("127.0.0.1"))) return true
        return false
    }

    fun connectRelays(relays: List<RelayEntity>, recipientPubkeyHex: String) {
        val enabledUrls = relays.filter { it.enabled && isAllowedRelayUrl(it.url) }.map { it.url }.toSet()
        // Close removed/disabled relays
        sockets.keys.filterNot { it in enabledUrls }.forEach { url ->
            sockets.remove(url)?.close(1000, "disabled")
            _statuses.update { it - url }
        }

        val client = buildClient()
        enabledUrls.forEach { url ->
            if (sockets.containsKey(url)) return@forEach
            connectStartMs[url] = System.currentTimeMillis()
            _statuses.update {
                it + (url to NostrRelayStatus(url = url, connected = false, lastError = ""))
            }
            val request = Request.Builder().url(url).build()
            val ws = client.newWebSocket(request, createListener(url, recipientPubkeyHex))
            sockets[url] = ws
        }
    }

    private fun createListener(url: String, recipientPubkeyHex: String) = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            val started = connectStartMs[url] ?: System.currentTimeMillis()
            val latency = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            _statuses.update {
                it + (url to NostrRelayStatus(url = url, connected = true, latencyMs = latency))
            }
            // Subscribe ONLY to encrypted NIP-17 Gift Wrap events (kind: 1059) tagged for us
            val filter = JSONObject().apply {
                put("kinds", JSONArray().apply { put(1059) })
                put("#p", JSONArray().apply { put(recipientPubkeyHex) })
            }
            val req = JSONArray().apply {
                put("REQ")
                put("gereh-gw-sub")
                put(filter)
            }
            webSocket.send(req.toString())
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            handleRelayMessage(url, text)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            sockets.remove(url)
            val errFa = if (torEnabled) {
                "Tor (Arti) در دسترس نیست؛ بازگشت بی‌صدا به بلوتوث مش"
            } else {
                "خطا در اتصال به رله؛ بازگشت بی‌صدا به بلوتوث مش"
            }
            _statuses.update { map ->
                val prev = map[url]
                map + (url to NostrRelayStatus(
                    url = url,
                    connected = false,
                    latencyMs = -1L,
                    invalidSignaturesDropped = prev?.invalidSignaturesDropped ?: 0,
                    lastError = errFa
                ))
            }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            sockets.remove(url)
            _statuses.update { map ->
                val prev = map[url]
                map + (url to NostrRelayStatus(
                    url = url,
                    connected = false,
                    invalidSignaturesDropped = prev?.invalidSignaturesDropped ?: 0
                ))
            }
        }
    }

    internal fun handleRelayMessage(relayUrl: String, rawMessage: String) {
        val arr = runCatching { JSONArray(rawMessage) }.getOrNull() ?: return
        if (arr.length() < 3 || arr.optString(0) != "EVENT") return
        val eventObj = arr.optJSONObject(2) ?: return
        val event = NostrEvent.fromJson(eventObj) ?: return

        if (!NostrCrypto.verifyEvent(event)) {
            _totalInvalidDropped.update { it + 1 }
            _statuses.update { map ->
                val prev = map[relayUrl] ?: NostrRelayStatus(relayUrl, connected = true)
                map + (relayUrl to prev.copy(invalidSignaturesDropped = prev.invalidSignaturesDropped + 1))
            }
            return
        }

        // Gift Wrap (kind: 1059) intentionally randomizes created_at, so ignore window skew
        val isGiftWrap = event.kind == 1059
        if (!replayGuard.acceptPacket(event.id, event.createdAt * 1000L, ignoreTimestampWindow = isGiftWrap)) {
            return
        }
        _verifiedEvents.tryEmit(relayUrl to event)
    }

    /**
     * Publishes a pre-signed NIP-17 Gift Wrap event to all connected relays.
     * Returns the count of relays that accepted the frame for transmission.
     */
    fun publishEvent(event: NostrEvent): Int {
        if (!NostrCrypto.verifyEvent(event)) return 0
        val wireJson = event.toEventMessageJson()
        var sentCount = 0
        sockets.values.forEach { ws ->
            if (ws.send(wireJson)) sentCount++
        }
        return sentCount
    }

    fun disconnectAll() {
        sockets.values.forEach { runCatching { it.close(1000, "wipe_or_reconfig") } }
        sockets.clear()
        _statuses.value = emptyMap()
    }

    fun clearAll() {
        disconnectAll()
        _totalInvalidDropped.value = 0L
    }

    companion object {
        /**
         * User-editable starter pool of public relays (none are trusted!).
         * Users can disable, delete, or add their own self-hosted / intranet / .onion relays.
         */
        val DEFAULT_UNTRUSTED_RELAYS = listOf(
            RelayEntity(url = "wss://relay.damus.io", label = "رله عمومی ۱ (غیرقابل اعتماد)"),
            RelayEntity(url = "wss://nos.lol", label = "رله عمومی ۲ (غیرقابل اعتماد)"),
            RelayEntity(url = "wss://relay.nostr.band", label = "رله عمومی ۳ (غیرقابل اعتماد)")
        )
    }
}
