package chat.jericho.nearby

import chat.jericho.nearby.crypto.Crypto
import chat.jericho.nearby.crypto.Handshake
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HandshakeTest {

    private fun party() = Handshake(Crypto.newKeyPair(), Crypto.newKeyPair(), Crypto.randomBytes(16))

    private fun pair(): Pair<Handshake, Handshake> {
        val a = party()
        val b = party()
        a.acceptHello(b.hello())
        b.acceptHello(a.hello())
        return a to b
    }

    @Test
    fun bothSidesDeriveTheSameKeyAndConfirm() {
        val (a, b) = pair()
        assertTrue(a.verifyConfirm(b.confirm()))
        assertTrue(b.verifyConfirm(a.confirm()))
    }

    @Test
    fun bothSidesShowTheSameFingerprint() {
        val (a, b) = pair()
        assertEquals(a.fingerprint(), b.fingerprint())
        assertEquals(14, a.fingerprint().length)
    }

    @Test
    fun differentPairsShowDifferentFingerprints() {
        val (a, _) = pair()
        val (c, _) = pair()
        assertNotEquals(a.fingerprint(), c.fingerprint())
    }

    @Test
    fun aManInTheMiddleGetsTwoDifferentFingerprints() {
        // Mallory talks to A with her own keys and to B with her own keys.
        val a = party()
        val b = party()
        val malloryForA = party()
        val malloryForB = party()
        a.acceptHello(malloryForA.hello())
        malloryForA.acceptHello(a.hello())
        b.acceptHello(malloryForB.hello())
        malloryForB.acceptHello(b.hello())
        assertNotEquals(a.fingerprint(), b.fingerprint())
        // A and Mallory agree with each other; the fingerprints are what expose it.
        assertTrue(a.verifyConfirm(malloryForA.confirm()))
    }

    @Test
    fun aTamperedConfirmIsRejected() {
        val (a, b) = pair()
        val confirm = b.confirm()
        confirm[0] = (confirm[0].toInt() xor 0x01).toByte()
        assertFalse(a.verifyConfirm(confirm))
    }

    @Test
    fun aThirdPartyCannotConfirm() {
        val (_, b) = pair()
        val (stranger, _) = pair()
        assertFalse(b.verifyConfirm(stranger.confirm()))
    }

    @Test
    fun sessionsExchangeMessagesBothWays() {
        val (a, b) = pair()
        val sessionA = a.session()
        val sessionB = b.session()
        val fromA = sessionA.seal("أهلاً".toByteArray(Charsets.UTF_8))
        assertArrayEquals("أهلاً".toByteArray(Charsets.UTF_8), sessionB.open(fromA))
        val fromB = sessionB.seal("إزيك".toByteArray(Charsets.UTF_8))
        assertArrayEquals("إزيك".toByteArray(Charsets.UTF_8), sessionA.open(fromB))
    }

    @Test
    fun tamperedCiphertextIsRejected() {
        val (a, b) = pair()
        val sessionA = a.session()
        val sessionB = b.session()
        val frame = sessionA.seal("secret".toByteArray())
        frame[frame.size - 1] = (frame[frame.size - 1].toInt() xor 0x01).toByte()
        try {
            sessionB.open(frame)
            fail("tampered frame was accepted")
        } catch (expected: Exception) {
            // ok
        }
    }

    @Test
    fun replayedFrameIsRejected() {
        val (a, b) = pair()
        val sessionA = a.session()
        val sessionB = b.session()
        val first = sessionA.seal("one".toByteArray())
        sessionB.open(first)
        try {
            sessionB.open(first)
            fail("replayed frame was accepted")
        } catch (expected: Exception) {
            // ok
        }
    }
}
