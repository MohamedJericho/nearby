package chat.jericho.nearby.crypto

import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * One direction-agnostic encrypted channel: AES-256-GCM with a random IV per message and the
 * sequence number as associated data, so a replayed, reordered or edited frame is rejected.
 */
class AeadSession(private val key: ByteArray) {
    private var sendSequence = 0L
    private var receiveSequence = 0L

    fun seal(plain: ByteArray): ByteArray {
        val iv = Crypto.randomBytes(IV_SIZE)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad(sendSequence))
        val sealed = cipher.doFinal(plain)
        val frame = ByteArray(SEQ_SIZE + IV_SIZE + sealed.size)
        writeSequence(frame, sendSequence)
        System.arraycopy(iv, 0, frame, SEQ_SIZE, IV_SIZE)
        System.arraycopy(sealed, 0, frame, SEQ_SIZE + IV_SIZE, sealed.size)
        sendSequence++
        return frame
    }

    fun open(frame: ByteArray): ByteArray {
        require(frame.size > SEQ_SIZE + IV_SIZE) { "frame too short" }
        val sequence = readSequence(frame)
        require(sequence == receiveSequence) { "unexpected sequence number" }
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, frame.copyOfRange(SEQ_SIZE, SEQ_SIZE + IV_SIZE)),
        )
        cipher.updateAAD(aad(sequence))
        val plain = cipher.doFinal(frame, SEQ_SIZE + IV_SIZE, frame.size - SEQ_SIZE - IV_SIZE)
        receiveSequence++
        return plain
    }

    private fun aad(sequence: Long): ByteArray = ByteArray(SEQ_SIZE).also { writeSequence(it, sequence) }

    private fun writeSequence(target: ByteArray, sequence: Long) {
        for (i in 0 until SEQ_SIZE) {
            target[i] = ((sequence ushr (8 * (SEQ_SIZE - 1 - i))) and 0xFF).toByte()
        }
    }

    private fun readSequence(frame: ByteArray): Long {
        var value = 0L
        for (i in 0 until SEQ_SIZE) value = (value shl 8) or (frame[i].toLong() and 0xFF)
        return value
    }

    private companion object {
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val SEQ_SIZE = 8
        const val IV_SIZE = 12
    }
}
