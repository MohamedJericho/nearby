package chat.jericho.nearby.net

import android.content.Context
import chat.jericho.nearby.call.CallManager
import chat.jericho.nearby.data.Store
import chat.jericho.nearby.model.Message
import chat.jericho.nearby.model.Peer
import chat.jericho.nearby.model.toHex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

sealed interface LinkState {
    data object Idle : LinkState
    data object Searching : LinkState
    data class Connecting(val name: String) : LinkState
    data class Pairing(val fingerprint: String, val peerName: String) : LinkState
    data class Connected(val peer: Peer) : LinkState
    data class Failed(val reason: String) : LinkState
}

/**
 * Owns the one live link: discovery, the socket, the handshake and the encrypted frames.
 * The UI only reads state from here and asks it to send.
 */
class LinkEngine(context: Context, private val store: Store) {

    val p2p = P2p(context)

    /** Finds the other phone on the same Wi-Fi or hotspot, so no IP has to be typed. */
    val lan = LanDiscovery(context)

    /** Audio and video calls ride the same socket as the messages. */
    val calls: CallManager = CallManager(context) { payload -> session?.sendCallSignal(payload) }
    private val identity = Identity.load(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<LinkState>(LinkState.Idle)
    val state: StateFlow<LinkState> = _state

    private val _messages = MutableStateFlow<List<Message>>(emptyList())
    val messages: StateFlow<List<Message>> = _messages

    private val _typing = MutableStateFlow(false)
    val typing: StateFlow<Boolean> = _typing

    @Volatile private var session: LinkSession? = null
    @Volatile private var server: ServerSocket? = null
    @Volatile private var connectedPeer: Peer? = null
    @Volatile private var pendingIdentity: ByteArray? = null
    @Volatile private var pendingName: String = ""
    private val pendingTexts = mutableListOf<String>()

    init {
        // Listen from the moment the app opens: whichever phone starts the link, the other one
        // is already accepting on the same port. Then announce ourselves on the local network.
        scope.launch { startServer() }
        lan.start(android.os.Build.MODEL ?: "جهاز", localFingerprintPreview)
    }

    val pendingIdentityHex: String?
        get() = pendingIdentity?.toHex()

    val localFingerprintPreview: String
        get() = chat.jericho.nearby.crypto.Crypto.encodePublic(identity.public).toHex().take(8)

    fun startDiscovery() {
        p2p.start()
        _state.value = LinkState.Searching
        p2p.discover { ok, reason ->
            if (ok) {
                p2p.refreshPeers()
            } else {
                _state.value = LinkState.Failed(reason ?: "مش عارف أبدأ البحث")
            }
        }
        scope.launch {
            while (true) {
                val info = p2p.groupInfo.value
                if (info != null) {
                    if (info.isGroupOwner) startServer() else connectToOwner(info.ownerAddress)
                    break
                }
                kotlinx.coroutines.delay(500)
            }
        }
    }

    fun stopDiscovery() {
        p2p.stopDiscovery()
        if (_state.value is LinkState.Searching) _state.value = LinkState.Idle
    }

    fun connectTo(device: DiscoveredDevice) {
        p2p.start()
        _state.value = LinkState.Connecting(device.name)
        pendingName = device.name
        p2p.connect(device.address) { ok, reason ->
            if (!ok) _state.value = LinkState.Failed(reason ?: "مش قادر أتصل")
        }
    }

    fun hostManually() {
        _state.value = LinkState.Connecting("بستنى الجهاز التاني")
        scope.launch { startServer() }
    }

    fun connectManually(host: String) {
        _state.value = LinkState.Connecting(host)
        scope.launch { connectToOwner(host) }
    }

    fun send(text: String): Boolean {
        val current = session ?: return false
        val peer = connectedPeer ?: return false
        val message = store.addMessage(peer.id, true, text, Message.STATE_SENDING)
        if (current.sendText(text)) {
            store.updateState(message.id, Message.STATE_SENT)
        } else {
            store.updateState(message.id, Message.STATE_FAILED)
        }
        refresh()
        return true
    }

    fun notifyTyping() {
        session?.sendTyping()
    }

    fun confirmPairing(name: String) {
        val peerIdentity = pendingIdentity ?: return
        val fingerprint = when (val current = _state.value) {
            is LinkState.Pairing -> current.fingerprint
            else -> return
        }
        val peer = Peer(
            id = peerIdentity.toHex(),
            name = name.ifBlank { pendingName.ifBlank { "الجهاز التاني" } },
            publicKey = peerIdentity,
            fingerprint = fingerprint,
            pairedAt = System.currentTimeMillis(),
        )
        store.savePeer(peer)
        connectedPeer = peer
        _state.value = LinkState.Connected(peer)
        val queued = pendingTexts.toList()
        pendingTexts.clear()
        queued.forEach { store.addMessage(peer.id, false, it, Message.STATE_DELIVERED) }
        refresh()
    }

    fun cancelPairing() {
        pendingIdentity = null
        pendingTexts.clear()
        closeLink("اتلغى الربط")
    }

    fun disconnect() {
        p2p.disconnect()
        closeLink("قفلت الاتصال")
    }

    fun refresh() {
        val peer = connectedPeer ?: return
        _messages.value = store.messages(peer.id)
    }

    fun shutdown() {
        p2p.stop()
        lan.stop()
        closeLink("قفلت")
    }

    private fun startServer() {
        if (server != null) return
        try {
            val socket = ServerSocket()
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(PORT))
            server = socket
            while (true) {
                val client = socket.accept()
                attach(client)
            }
        } catch (error: Exception) {
            if (server != null) _state.value = LinkState.Failed("مش قادر أستقبل اتصال: ${error.message}")
        }
    }

    private fun connectToOwner(host: String?) {
        if (host == null) {
            _state.value = LinkState.Failed("مفيش عنوان للجهاز التاني")
            return
        }
        try {
            val socket = Socket()
            socket.connect(InetSocketAddress(host, PORT), CONNECT_TIMEOUT_MS)
            attach(socket)
        } catch (error: Exception) {
            _state.value = LinkState.Failed("مش قادر أوصل للجهاز التاني: ${error.message}")
        }
    }

    private fun attach(socket: Socket) {
        try {
            socket.tcpNoDelay = true
        } catch (ignored: Exception) {
            // not fatal
        }
        val link = LinkSession(socket, identity, object : LinkSession.Listener {
            override fun onHandshakeReady(fingerprint: String, peerIdentity: ByteArray) {
                pendingIdentity = peerIdentity
                val known = store.peer(peerIdentity.toHex())
                if (known != null) {
                    connectedPeer = known
                    _state.value = LinkState.Connected(known)
                    refresh()
                } else {
                    _state.value = LinkState.Pairing(fingerprint, pendingName.ifBlank { "جهاز جديد" })
                }
            }

            override fun onText(text: String) {
                val peer = connectedPeer
                if (peer == null) {
                    pendingTexts += text
                    return
                }
                store.addMessage(peer.id, false, text, Message.STATE_DELIVERED)
                session?.sendDelivered()
                refresh()
            }

            override fun onTyping() {
                _typing.value = true
                scope.launch {
                    kotlinx.coroutines.delay(3000)
                    _typing.value = false
                }
            }

            override fun onCallSignal(payload: String) {
                calls.onSignal(payload)
            }

            override fun onDelivered() {
                val peer = connectedPeer ?: return
                val last = store.messages(peer.id).lastOrNull { it.outgoing && it.state != Message.STATE_DELIVERED }
                if (last != null) store.updateState(last.id, Message.STATE_DELIVERED)
                refresh()
            }

            override fun onClosed(reason: String) {
                session = null
                if (calls.state.value is chat.jericho.nearby.call.CallState.Active ||
                    calls.state.value is chat.jericho.nearby.call.CallState.Dialling
                ) {
                    calls.hangup()
                }
                if (_state.value is LinkState.Connected) {
                    _state.value = LinkState.Failed(reason)
                }
            }
        })
        session = link
        scope.launch { link.run() }
    }

    private fun closeLink(reason: String) {
        session?.close()
        session = null
        connectedPeer = null
        _typing.value = false
        try {
            server?.close()
        } catch (ignored: Exception) {
            // already closed
        }
        server = null
        _state.value = LinkState.Idle
        _messages.value = emptyList()
    }

    companion object {
        const val PORT = 8988
        private const val CONNECT_TIMEOUT_MS = 12_000
    }
}

/** One engine for the whole app, shared by the activity and the foreground service. */
object LinkHolder {
    @Volatile private var engine: LinkEngine? = null

    fun get(context: Context, store: Store): LinkEngine =
        engine ?: synchronized(this) {
            engine ?: LinkEngine(context.applicationContext, store).also { engine = it }
        }

    fun peek(): LinkEngine? = engine
}
