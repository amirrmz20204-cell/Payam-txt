package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.crypto.ChannelCrypto
import com.example.core.crypto.CryptoUtils
import com.example.core.crypto.CryptoUtils.toHex
import com.example.core.crypto.NoiseSessionManager
import com.example.core.crypto.ReplayGuard
import com.example.core.identity.HumanFingerprintFormatter
import com.example.core.identity.IdentityManager
import com.example.core.storage.TransportKind
import com.example.core.storage.TransportMode
import com.example.core.transport.ble.BleFragmenter
import com.example.core.transport.ble.BleMeshPacket
import com.example.core.transport.ble.BlePacketType
import com.example.core.transport.ble.BluetoothMeshService
import com.example.core.transport.ble.MeshRoutingEngine
import com.example.core.transport.nostr.NostrCrypto
import com.example.core.transport.nostr.NostrRelayService
import com.example.core.transport.router.TransportRouter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GerehSecurityAndTransportTest {

    @Test
    fun `noise xx mutual handshake authenticates static keys and rejects tampering`() {
        val (aPriv, aPub) = NoiseSessionManager.generateX25519KeyPair()
        val (bPriv, bPub) = NoiseSessionManager.generateX25519KeyPair()
        val alice = NoiseSessionManager(aPriv, aPub)
        val bob = NoiseSessionManager(bPriv, bPub)

        val init = alice.startInitiator("gereh-v1".toByteArray())
        val resp = bob.startResponder("gereh-v1".toByteArray())

        val msg1 = init.writeMessage()
        resp.readMessage(msg1)
        val msg2 = resp.writeMessage()
        init.readMessage(msg2)
        val msg3 = init.writeMessage()
        resp.readMessage(msg3)

        assertTrue(init.isComplete())
        assertTrue(resp.isComplete())

        val sAlice = init.finalizeSession()
        val sBob = resp.finalizeSession()

        assertArrayEquals(aPub, sBob.remoteStaticPublic)
        assertArrayEquals(bPub, sAlice.remoteStaticPublic)

        val secret = "سلام از مش بلوتوث رمزگذاری‌شده".toByteArray(Charsets.UTF_8)
        val ciphertext = sAlice.encrypt(secret, "hdr".toByteArray())
        val decrypted = sBob.decrypt(ciphertext, "hdr".toByteArray())
        assertArrayEquals(secret, decrypted)

        // Flip 1 bit in ciphertext and verify ChaCha20-Poly1305 rejects forgery
        ciphertext[0] = (ciphertext[0].toInt() xor 0x01).toByte()
        val tamperedFailed = runCatching { sBob.decrypt(ciphertext, "hdr".toByteArray()) }.isFailure
        assertTrue("Tampered Noise frame must fail AEAD auth", tamperedFailed)
    }

    @Test
    fun `ble mesh packet encodes decodes fragments reassembles and enforces 7 hop ttl`() {
        val payload = CryptoUtils.randomBytes(1250)
        val routeTag = CryptoUtils.randomBytes(8)
        val routing = MeshRoutingEngine(
            replayGuard = ReplayGuard(),
            fragmenter = BleFragmenter(chunkSizeBytes = 180)
        )

        val frames = routing.fragmenter.fragment(
            type = BlePacketType.FILE_CHUNK,
            fullEncryptedPayload = payload,
            ephemeralRouteTag = routeTag,
            ttl = BleMeshPacket.MAX_HOPS
        )
        assertTrue("1250 bytes should split into 7 fragments", frames.size == 7)

        var reassembled: ByteArray? = null
        frames.forEachIndexed { idx, frame ->
            val raw = frame.encode()
            val outcome = routing.processIncomingRaw(raw)
            assertTrue(outcome is MeshRoutingEngine.RouteOutcome.Accepted)
            val accepted = outcome as MeshRoutingEngine.RouteOutcome.Accepted
            assertEquals(6, accepted.relayForwardPacket?.ttl)
            assertEquals(1, accepted.relayForwardPacket?.hopCount)
            if (idx == frames.lastIndex) {
                reassembled = accepted.reassembledPayload
            }
            // Replay of exact same fragment must be dropped immediately
            val dup = routing.processIncomingRaw(raw)
            assertTrue(dup is MeshRoutingEngine.RouteOutcome.Dropped)
        }
        assertArrayEquals(payload, reassembled)

        // TTL == 0 must NOT forward further
        val exhausted = frames.first().copy(ttl = 0, hopCount = BleMeshPacket.MAX_HOPS)
        assertNull(exhausted.nextHopCopy())

        // Corrupted CRC must drop
        val corrupt = frames.first().encode().also { it[it.size - 1] = (it.last().toInt() xor 0xFF).toByte() }
        assertNull(BleMeshPacket.decode(corrupt))
    }

    @Test
    fun `replay guard blocks duplicate ids stale timestamps and regressed sequences`() {
        val guard = ReplayGuard(maxCacheEntries = 32, maxClockSkewMs = 60_000L)
        val now = 1_700_000_000_000L

        assertTrue(guard.acceptPacket("evt1", now, now))
        assertFalse("Duplicate packet ID must be dropped", guard.acceptPacket("evt1", now, now))
        assertFalse("Stale packet outside skew window must be dropped", guard.acceptPacket("evt2", now - 120_000L, now))

        assertTrue(guard.acceptSequence("peerA", 1))
        assertTrue(guard.acceptSequence("peerA", 5))
        assertFalse("Replayed sequence counter must be dropped", guard.acceptSequence("peerA", 5))
        assertFalse("Out-of-order lower counter must be dropped", guard.acceptSequence("peerA", 3))
    }

    @Test
    fun `channel crypto argon2id and aes gcm reject wrong password and tampered aad`() {
        val salt = ChannelCrypto.generateSalt()
        val key = ChannelCrypto.derivePasscodeKey("Tehran#1405".toCharArray(), salt, memoryKb = 4096, iterations = 1)
        val wrongKey = ChannelCrypto.derivePasscodeKey("Wrong#1405".toCharArray(), salt, memoryKb = 4096, iterations = 1)
        val plaintext = "اطلاعیه محرمانه کانال".toByteArray(Charsets.UTF_8)
        val aad = "channel:alpha:v1".toByteArray(Charsets.UTF_8)

        val sealed = ChannelCrypto.encryptAesGcm(key, plaintext, aad)
        assertArrayEquals(plaintext, ChannelCrypto.decryptAesGcm(key, sealed, aad))
        assertTrue(runCatching { ChannelCrypto.decryptAesGcm(wrongKey, sealed, aad) }.isFailure)
        assertTrue(runCatching { ChannelCrypto.decryptAesGcm(key, sealed, "channel:evil:v1".toByteArray()) }.isFailure)
    }

    @Test
    fun `human fingerprint formatter and symmetric 60 digit safety number`() {
        val (_, aPub) = NoiseSessionManager.generateX25519KeyPair()
        val (_, bPub) = NoiseSessionManager.generateX25519KeyPair()

        val tag = HumanFingerprintFormatter.formatHumanTag("سارا", aPub)
        assertTrue("Tag should match name·XXXX pattern: $tag", Regex("^سارا·\\d{4}$").matches(tag))

        val snAB = HumanFingerprintFormatter.computeSafetyNumber(aPub, bPub)
        val snBA = HumanFingerprintFormatter.computeSafetyNumber(bPub, aPub)
        assertEquals("Safety number must be order-independent", snAB, snBA)
        assertEquals("60 digits grouped in 12 blocks of 5", 12, snAB.split(" ").size)
    }

    @Test
    fun `nostr bip340 nip44 v2 and nip17 gift wrap verify and drop tampered relays`() {
        val (senderPriv, senderPubX) = IdentityManager.generateSecp256k1KeyPair()
        val (receiverPriv, receiverPubX) = IdentityManager.generateSecp256k1KeyPair()

        val giftWrap = NostrCrypto.createNip17GiftWrap(
            senderPrivateKey = senderPriv,
            recipientPubkeyHex = receiverPubX.toHex(),
            sealedInnerContent = "پیام خصوصی درون پاکت NIP-17"
        )

        // Outer ephemeral key MUST hide the real sender pubkey
        assertTrue("Outer gift wrap must use ephemeral throwaway key", giftWrap.pubkey != senderPubX.toHex())
        assertTrue("Valid gift wrap signature must verify", NostrCrypto.verifyEvent(giftWrap))

        val unwrapped = NostrCrypto.unwrapNip17GiftWrap(receiverPriv, giftWrap)
        assertNotNull(unwrapped)
        assertEquals(senderPubX.toHex(), unwrapped!!.senderPubkeyHex)
        assertEquals("پیام خصوصی درون پاکت NIP-17", unwrapped.content)

        // Tampering with relay routing tags MUST invalidate the signature and drop the packet
        val tampered = giftWrap.copy(tags = giftWrap.tags + listOf(listOf("relay", "wss://evil.example")))
        assertFalse(NostrCrypto.verifyEvent(tampered))
        assertNull(NostrCrypto.unwrapNip17GiftWrap(receiverPriv, tampered))
    }

    @Test
    fun `transport router silently falls back to ble mesh when no nostr relay is reachable`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val ble = BluetoothMeshService(context)
        val nostr = NostrRelayService()
        val router = TransportRouter(ble, nostr)

        val (kindAuto, fellBackAuto) = router.resolveActiveTransport(TransportMode.AUTO, torEnabled = true)
        assertEquals(TransportKind.BLE_MESH, kindAuto)
        assertTrue(fellBackAuto)

        val (kindNostr, fellBackNostr) = router.resolveActiveTransport(TransportMode.NOSTR_ONLY, torEnabled = true)
        assertEquals(TransportKind.BLE_MESH, kindNostr)
        assertTrue(fellBackNostr)

        val (kindBle, fellBackBle) = router.resolveActiveTransport(TransportMode.BLE_ONLY, torEnabled = true)
        assertEquals(TransportKind.BLE_MESH, kindBle)
        assertFalse(fellBackBle)

        assertTrue(nostr.isAllowedRelayUrl("wss://relay.damus.io"))
        assertTrue(nostr.isAllowedRelayUrl("ws://abcdef123456.onion"))
        assertFalse("Cleartext non-onion ws:// relays must be rejected", nostr.isAllowedRelayUrl("ws://insecure.example.com"))
    }
}
