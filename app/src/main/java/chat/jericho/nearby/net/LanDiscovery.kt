package chat.jericho.nearby.net

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.Collections

/**
 * Finds the other phone when both are on the same Wi-Fi or on one phone's hotspot.
 *
 * Each phone shouts a small beacon over UDP broadcast every couple of seconds and listens for the
 * other one, so nobody has to type an IP address. This is plain local traffic: no server, no
 * internet, no router lookup beyond the local link.
 */
class LanDiscovery(private val context: Context) {

    data class Found(val address: String, val name: String, val id: String, val seenAt: Long)

    private val _found = MutableStateFlow<List<Found>>(emptyList())
    val found: StateFlow<List<Found>> = _found

    @Volatile private var socket: DatagramSocket? = null
    @Volatile private var running = false
    @Volatile private var selfId: String = ""
    private var multicastLock: WifiManager.MulticastLock? = null

    fun start(name: String, id: String) {
        if (running) return
        selfId = id
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        multicastLock = try {
            wifi?.createMulticastLock("nearby-lan")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (ignored: Exception) {
            null
        }
        val bound = try {
            DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                bind(InetSocketAddress(PORT))
                soTimeout = 1500
            }
        } catch (error: Exception) {
            try {
                multicastLock?.release()
            } catch (ignored: Exception) {
                // nothing to release
            }
            multicastLock = null
            return
        }
        socket = bound
        running = true
        joinGroups(bound)
        startThread("nearby-lan-listen") { listenLoop() }
        startThread("nearby-lan-announce") { announceLoop(name) }
    }

    fun stop() {
        running = false
        try {
            socket?.close()
        } catch (ignored: Exception) {
            // already closed
        }
        socket = null
        try {
            multicastLock?.release()
        } catch (ignored: Exception) {
            // already released
        }
        multicastLock = null
        _found.value = emptyList()
    }

    private fun startThread(name: String, body: () -> Unit) {
        Thread({ body() }, name).apply { isDaemon = true }.start()
    }

    private fun joinGroups(target: DatagramSocket) {
        val group = try {
            InetAddress.getByName(GROUP)
        } catch (ignored: Exception) {
            return
        }
        val interfaces = try {
            Collections.list(NetworkInterface.getNetworkInterfaces())
        } catch (ignored: Exception) {
            emptyList<NetworkInterface>()
        }
        for (network in interfaces) {
            try {
                if (!network.isUp || network.isLoopback) continue
                target.joinGroup(InetSocketAddress(group, PORT), network)
            } catch (ignored: Exception) {
                // this interface cannot do multicast; broadcast still covers it
            }
        }
    }

    private fun announceLoop(name: String) {
        val payload = beacon(name, selfId).toByteArray(Charsets.UTF_8)
        val targets = listOfNotNull(
            try {
                InetAddress.getByName(GROUP)
            } catch (ignored: Exception) {
                null
            },
            try {
                InetAddress.getByName("255.255.255.255")
            } catch (ignored: Exception) {
                null
            },
        )
        while (running) {
            val current = socket ?: break
            for (target in targets) {
                try {
                    current.send(DatagramPacket(payload, payload.size, target, PORT))
                } catch (ignored: Exception) {
                    // the link may be down for a moment; try again next round
                }
            }
            try {
                Thread.sleep(ANNOUNCE_EVERY_MS)
            } catch (ignored: InterruptedException) {
                break
            }
        }
    }

    private fun listenLoop() {
        val buffer = ByteArray(512)
        while (running) {
            val current = socket ?: break
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                current.receive(packet)
            } catch (ignored: SocketTimeoutException) {
                prune()
                continue
            } catch (ignored: Exception) {
                break
            }
            val text = String(packet.data, 0, packet.length, Charsets.UTF_8)
            val parsed = parse(text) ?: continue
            if (parsed.second == selfId) continue
            val address = packet.address?.hostAddress ?: continue
            val seen = Found(address, parsed.first, parsed.second, System.currentTimeMillis())
            val others = _found.value.filterNot { it.address == address }
            _found.value = (others + seen).sortedBy { it.name }
        }
    }

    private fun prune() {
        val cutoff = System.currentTimeMillis() - FORGET_AFTER_MS
        val fresh = _found.value.filter { it.seenAt > cutoff }
        if (fresh.size != _found.value.size) _found.value = fresh
    }

    companion object {
        const val PORT = 8987
        private const val GROUP = "239.255.42.99"
        private const val TAG = "NEARBY1"
        private const val ANNOUNCE_EVERY_MS = 2000L
        private const val FORGET_AFTER_MS = 9000L

        fun beacon(name: String, id: String): String = "$TAG|$name|$id"

        /** Returns (name, id), or null when the packet is not one of ours. */
        fun parse(text: String): Pair<String, String>? {
            val parts = text.split('|')
            if (parts.size != 3 || parts[0] != TAG) return null
            if (parts[1].isBlank() || parts[2].isBlank()) return null
            return parts[1] to parts[2]
        }
    }
}
