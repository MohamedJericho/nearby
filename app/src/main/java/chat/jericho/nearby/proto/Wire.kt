package chat.jericho.nearby.proto

import java.io.InputStream

/** Length-prefixed frames: 4-byte big-endian length (type byte + body), then the payload. */
object Wire {
    const val HELLO = 1
    const val CONFIRM = 2
    const val DATA = 3
    const val BYE = 4
    const val MAX_FRAME = 64 * 1024

    class Frame(val type: Int, val body: ByteArray)

    fun frame(type: Int, body: ByteArray): ByteArray {
        require(body.size <= MAX_FRAME) { "frame too large" }
        val length = body.size + 1
        val out = ByteArray(4 + length)
        out[0] = (length ushr 24).toByte()
        out[1] = (length ushr 16).toByte()
        out[2] = (length ushr 8).toByte()
        out[3] = length.toByte()
        out[4] = type.toByte()
        System.arraycopy(body, 0, out, 5, body.size)
        return out
    }

    /** Reads one frame, or null on a clean end of stream. */
    fun read(input: InputStream): Frame? {
        val header = ByteArray(4)
        val headerRead = readFully(input, header)
        if (headerRead == 0) return null
        require(headerRead == 4) { "truncated header" }
        var length = 0
        for (i in 0 until 4) length = (length shl 8) or (header[i].toInt() and 0xFF)
        require(length in 1..(MAX_FRAME + 1)) { "bad frame length" }
        val payload = ByteArray(length)
        require(readFully(input, payload) == length) { "truncated frame" }
        return Frame(payload[0].toInt() and 0xFF, payload.copyOfRange(1, payload.size))
    }

    private fun readFully(input: InputStream, target: ByteArray): Int {
        var offset = 0
        while (offset < target.size) {
            val read = input.read(target, offset, target.size - offset)
            if (read < 0) return offset
            offset += read
        }
        return offset
    }
}

/** What travels inside an encrypted frame. */
object MessageCodec {
    const val KIND_TEXT = 0
    const val KIND_TYPING = 1
    const val KIND_DELIVERED = 2
    const val KIND_CALL = 3

    fun text(body: String): ByteArray = byteArrayOf(KIND_TEXT.toByte()) + body.toByteArray(Charsets.UTF_8)

    fun typing(): ByteArray = byteArrayOf(KIND_TYPING.toByte())

    fun delivered(): ByteArray = byteArrayOf(KIND_DELIVERED.toByte())

    fun call(payload: String): ByteArray = byteArrayOf(KIND_CALL.toByte()) + payload.toByteArray(Charsets.UTF_8)

    fun kind(payload: ByteArray): Int = payload[0].toInt() and 0xFF

    fun body(payload: ByteArray): String =
        String(payload, 1, payload.size - 1, Charsets.UTF_8)
}
