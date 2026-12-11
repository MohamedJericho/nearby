package chat.jericho.nearby

import chat.jericho.nearby.proto.MessageCodec
import chat.jericho.nearby.proto.Wire
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class WireTest {
    @Test
    fun framesRoundTrip() {
        val stream = ByteArrayOutputStream()
        stream.write(Wire.frame(Wire.HELLO, byteArrayOf(1, 2, 3)))
        stream.write(Wire.frame(Wire.DATA, ByteArray(0)))
        val input = ByteArrayInputStream(stream.toByteArray())
        val first = Wire.read(input)!!
        assertEquals(Wire.HELLO, first.type)
        assertEquals(3, first.body.size)
        val second = Wire.read(input)!!
        assertEquals(Wire.DATA, second.type)
        assertEquals(0, second.body.size)
        assertNull(Wire.read(input))
    }

    @Test
    fun textMessagesSurviveUtf8() {
        val payload = MessageCodec.text("السلام عليكم")
        assertEquals(MessageCodec.KIND_TEXT, MessageCodec.kind(payload))
        assertEquals("السلام عليكم", MessageCodec.body(payload))
    }

    @Test(expected = IllegalArgumentException::class)
    fun oversizedFramesAreRefused() {
        Wire.frame(Wire.DATA, ByteArray(Wire.MAX_FRAME + 1))
    }
}
