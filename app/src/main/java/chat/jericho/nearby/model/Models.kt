package chat.jericho.nearby.model

data class Peer(
    val id: String,
    val name: String,
    val publicKey: ByteArray,
    val fingerprint: String,
    val pairedAt: Long,
) {
    override fun equals(other: Any?): Boolean = other is Peer && other.id == id
    override fun hashCode(): Int = id.hashCode()
}

data class Message(
    val id: Long,
    val peerId: String,
    val outgoing: Boolean,
    val sentAt: Long,
    val body: String,
    val state: Int,
) {
    companion object {
        const val STATE_SENDING = 0
        const val STATE_SENT = 1
        const val STATE_DELIVERED = 2
        const val STATE_FAILED = 3
    }
}

fun ByteArray.toHex(): String {
    val builder = StringBuilder(size * 2)
    for (byte in this) {
        val value = byte.toInt() and 0xFF
        builder.append(HEX[value ushr 4]).append(HEX[value and 0x0F])
    }
    return builder.toString()
}

private const val HEX = "0123456789abcdef"
