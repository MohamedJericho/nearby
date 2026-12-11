package chat.jericho.nearby.net

import chat.jericho.nearby.crypto.AeadSession
import chat.jericho.nearby.crypto.Crypto
import chat.jericho.nearby.crypto.Handshake
import chat.jericho.nearby.proto.MessageCodec
import chat.jericho.nearby.proto.Wire
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.security.KeyPair

/**
 * One connected socket: HELLO/CONFIRM handshake, then encrypted frames until either side hangs up.
 * Blocking IO on a background thread; the caller owns the thread.
 */
class LinkSession(
    private val socket: Socket,
    private val identity: KeyPair,
    private val listener: Listener,
) {
    interface Listener {
        fun onHandshakeReady(fingerprint: String, peerIdentity: ByteArray)
        fun onText(text: String)
        fun onTyping()
        fun onDelivered()
        fun onCallSignal(payload: String)
        fun onClosed(reason: String)
    }

    private val input: InputStream = BufferedInputStream(socket.getInputStream())
    private val output: OutputStream = BufferedOutputStream(socket.getOutputStream())
    private val writeLock = Any()

    @Volatile
    private var session: AeadSession? = null

    @Volatile
    private var closed = false

    fun run() {
        try {
            socket.soTimeout = HANDSHAKE_TIMEOUT_MS
            val handshake = Handshake(identity, Crypto.newKeyPair(), Crypto.randomBytes(16))
            writeFrame(Wire.HELLO, handshake.hello())

            val hello = Wire.read(input) ?: throw IllegalStateException("الجهاز التاني قفل الاتصال")
            require(hello.type == Wire.HELLO) { "رد غير متوقع من الجهاز التاني" }
            handshake.acceptHello(hello.body)

            writeFrame(Wire.CONFIRM, handshake.confirm())
            val confirm = Wire.read(input) ?: throw IllegalStateException("الجهاز التاني قفل الاتصال")
            require(confirm.type == Wire.CONFIRM) { "رد غير متوقع من الجهاز التاني" }
            require(handshake.verifyConfirm(confirm.body)) { "التأكيد مش مطابق، في حاجة غلط في الاتصال" }

            session = handshake.session()
            listener.onHandshakeReady(handshake.fingerprint(), handshake.peerIdentityBytes)

            socket.soTimeout = 0
            while (!closed) {
                val frame = Wire.read(input) ?: break
                when (frame.type) {
                    Wire.DATA -> {
                        val payload = try {
                            session?.open(frame.body)
                        } catch (error: Exception) {
                            null
                        } ?: continue
                        when (MessageCodec.kind(payload)) {
                            MessageCodec.KIND_TEXT -> listener.onText(MessageCodec.body(payload))
                            MessageCodec.KIND_TYPING -> listener.onTyping()
                            MessageCodec.KIND_DELIVERED -> listener.onDelivered()
                            MessageCodec.KIND_CALL -> listener.onCallSignal(MessageCodec.body(payload))
                        }
                    }
                    Wire.BYE -> break
                }
            }
            listener.onClosed("الجهاز التاني قفل الاتصال")
        } catch (error: Exception) {
            listener.onClosed(error.message ?: "انقطع الاتصال")
        } finally {
            closeQuietly()
        }
    }

    fun sendText(text: String): Boolean = sendPayload(MessageCodec.text(text))

    fun sendTyping(): Boolean = sendPayload(MessageCodec.typing())

    fun sendDelivered(): Boolean = sendPayload(MessageCodec.delivered())

    fun sendCallSignal(payload: String): Boolean = sendPayload(MessageCodec.call(payload))

    fun close() {
        closed = true
        try {
            writeFrame(Wire.BYE, ByteArray(0))
        } catch (ignored: Exception) {
            // the socket may already be gone
        }
        closeQuietly()
    }

    private fun sendPayload(payload: ByteArray): Boolean {
        val current = session ?: return false
        return try {
            writeFrame(Wire.DATA, current.seal(payload))
            true
        } catch (error: Exception) {
            false
        }
    }

    private fun writeFrame(type: Int, body: ByteArray) {
        val bytes = Wire.frame(type, body)
        synchronized(writeLock) {
            output.write(bytes)
            output.flush()
        }
    }

    private fun closeQuietly() {
        closed = true
        try {
            socket.close()
        } catch (ignored: Exception) {
            // nothing to do
        }
    }

    private companion object {
        const val HANDSHAKE_TIMEOUT_MS = 20_000
    }
}
