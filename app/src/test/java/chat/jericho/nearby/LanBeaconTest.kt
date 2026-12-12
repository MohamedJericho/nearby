package chat.jericho.nearby

import chat.jericho.nearby.net.LanDiscovery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanBeaconTest {

    @Test
    fun aBeaconComesBackOut() {
        val beacon = LanDiscovery.beacon("SM-A105F", "a1b2c3d4")
        assertEquals("SM-A105F" to "a1b2c3d4", LanDiscovery.parse(beacon))
    }

    @Test
    fun otherTrafficIsIgnored() {
        assertNull(LanDiscovery.parse("hello"))
        assertNull(LanDiscovery.parse("NEARBY1|only-name"))
        assertNull(LanDiscovery.parse("NEARBY1||empty-id"))
        assertNull(LanDiscovery.parse("SOMETHING|name|id"))
    }
}
