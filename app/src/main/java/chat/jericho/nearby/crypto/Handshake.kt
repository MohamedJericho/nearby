package chat.jericho.nearby.crypto

import java.security.KeyPair

/**
 * Three-pass-free local handshake: both sides send HELLO (identity key, ephemeral key, nonce),
 * then both compute the same key from four ECDH agreements and prove it with a CONFIRM MAC.
 * The identity keys give mutual authentication, the ephemeral keys give forward secrecy.
 */
class Handshake(
    val identity: KeyPair,
    private val ephemeral: KeyPair,
    private val nonce: ByteArray,
) {
    private var peerIdentity: ByteArray? = null
    private var peerEphemeral: ByteArray? = null
    private var peerNonce: ByteArray? = null
    private var derivedKey: ByteArray? = null

    val localIdentityBytes: ByteArray get() = Crypto.encodePublic(identity.public)

    fun hello(): ByteArray = localIdentityBytes + Crypto.encodePublic(ephemeral.public) + nonce

    fun acceptHello(body: ByteArray) {
        require(body.size == HELLO_SIZE) { "bad hello size" }
        peerIdentity = body.copyOfRange(0, 65)
        peerEphemeral = body.copyOfRange(65, 130)
        peerNonce = body.copyOfRange(130, 146)
        derivedKey = deriveKey()
    }

    val peerIdentityBytes: ByteArray get() = peerIdentity ?: error("no hello yet")

    fun fingerprint(): String = Crypto.fingerprint(localIdentityBytes, peerIdentityBytes)

    fun confirm(): ByteArray = Crypto.hmac(requireKey(), CONFIRM_LABEL + transcript())

    fun verifyConfirm(peerConfirm: ByteArray): Boolean =
        Crypto.constantTimeEquals(confirm(), peerConfirm)

    fun session(): AeadSession = AeadSession(requireKey())

    private fun requireKey(): ByteArray = derivedKey ?: error("no hello yet")

    private fun deriveKey(): ByteArray {
        val peerStaticKey = Crypto.decodePublic(peerIdentityBytes)
        val peerEphemeralKey = Crypto.decodePublic(peerEphemeral!!)
        val staticStatic = Crypto.sharedSecret(identity.private, peerStaticKey)
        val ephemeralEphemeral = Crypto.sharedSecret(ephemeral.private, peerEphemeralKey)
        val staticEphemeral = Crypto.sharedSecret(identity.private, peerEphemeralKey)
        val ephemeralStatic = Crypto.sharedSecret(ephemeral.private, peerStaticKey)
        // The two cross agreements are each other's mirror image, so they are ordered by value
        // rather than by role: both devices then build the same input.
        val cross = listOf(staticEphemeral, ephemeralStatic)
            .sortedWith { left, right -> Crypto.compareBytes(left, right) }
        val ikm = staticStatic + ephemeralEphemeral + cross[0] + cross[1]
        val (firstNonce, secondNonce) =
            if (Crypto.compareBytes(localIdentityBytes, peerIdentityBytes) <= 0) {
                nonce to peerNonce!!
            } else {
                peerNonce!! to nonce
            }
        return Crypto.hkdf(ikm, Crypto.sha256(firstNonce, secondNonce), INFO, 32)
    }

    private fun transcript(): ByteArray {
        val mine = localIdentityBytes
        val theirs = peerIdentityBytes
        val (staticFirst, staticSecond) =
            if (Crypto.compareBytes(mine, theirs) <= 0) mine to theirs else theirs to mine
        val myEphemeral = Crypto.encodePublic(ephemeral.public)
        val theirEphemeral = peerEphemeral!!
        val (ephemeralFirst, ephemeralSecond) =
            if (Crypto.compareBytes(myEphemeral, theirEphemeral) <= 0) {
                myEphemeral to theirEphemeral
            } else {
                theirEphemeral to myEphemeral
            }
        val (nonceFirst, nonceSecond) =
            if (Crypto.compareBytes(mine, theirs) <= 0) nonce to peerNonce!! else peerNonce!! to nonce
        return Crypto.sha256(
            staticFirst, staticSecond,
            ephemeralFirst, ephemeralSecond,
            nonceFirst, nonceSecond,
        )
    }

    private companion object {
        const val HELLO_SIZE = 65 + 65 + 16
        val INFO = "jericho-nearby-v1".toByteArray(Charsets.UTF_8)
        val CONFIRM_LABEL = "confirm".toByteArray(Charsets.UTF_8)
    }
}
