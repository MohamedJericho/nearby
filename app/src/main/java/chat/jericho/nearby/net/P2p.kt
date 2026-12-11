package chat.jericho.nearby.net

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class DiscoveredDevice(val address: String, val name: String, val status: Int)

/**
 * Thin wrapper over Wi-Fi Direct: who is visible nearby, and what the group negotiation produced.
 * The sockets themselves live in [Link].
 */
class P2p(context: Context) {

    private val manager: WifiP2pManager? =
        context.applicationContext.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager

    private var channel: WifiP2pManager.Channel? = null
    private val appContext = context.applicationContext

    private val _devices = MutableStateFlow<List<DiscoveredDevice>>(emptyList())
    val devices: StateFlow<List<DiscoveredDevice>> = _devices

    private val _groupInfo = MutableStateFlow<GroupInfo?>(null)
    val groupInfo: StateFlow<GroupInfo?> = _groupInfo

    private val _available = MutableStateFlow(manager != null)
    val available: StateFlow<Boolean> = _available

    data class GroupInfo(val isGroupOwner: Boolean, val ownerAddress: String?)

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> refreshPeers()
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> refreshConnection()
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    _available.value = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                }
            }
        }
    }

    private var registered = false

    fun start() {
        val manager = manager ?: return
        if (channel == null) channel = manager.initialize(appContext, Looper.getMainLooper(), null)
        if (!registered) {
            val filter = IntentFilter().apply {
                addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
            }
            appContext.registerReceiver(receiver, filter)
            registered = true
        }
    }

    fun stop() {
        if (registered) {
            try {
                appContext.unregisterReceiver(receiver)
            } catch (ignored: IllegalArgumentException) {
                // already gone
            }
            registered = false
        }
    }

    @SuppressLint("MissingPermission")
    fun discover(onResult: (Boolean, String?) -> Unit) {
        val manager = manager
        val channel = channel
        if (manager == null || channel == null) {
            onResult(false, "الجهاز مش بيدعم واي فاي مباشر")
            return
        }
        try {
            manager.discoverPeers(channel, listener(onResult))
        } catch (error: SecurityException) {
            onResult(false, "محتاج صلاحية الواي فاي والموقع")
        }
    }

    fun stopDiscovery() {
        val manager = manager ?: return
        val channel = channel ?: return
        try {
            manager.stopPeerDiscovery(channel, null)
        } catch (ignored: SecurityException) {
            // nothing to do
        }
    }

    @SuppressLint("MissingPermission")
    fun refreshPeers() {
        val manager = manager ?: return
        val channel = channel ?: return
        try {
            manager.requestPeers(channel) { list ->
                val devices = list.deviceList.map {
                    DiscoveredDevice(it.deviceAddress, it.deviceName ?: it.deviceAddress, it.status)
                }
                _devices.value = devices.sortedBy { it.name }
            }
        } catch (ignored: SecurityException) {
            // permission lost
        }
    }

    @SuppressLint("MissingPermission")
    fun refreshConnection() {
        val manager = manager ?: return
        val channel = channel ?: return
        try {
            manager.requestConnectionInfo(channel) { info: WifiP2pInfo ->
                if (!info.groupFormed) {
                    _groupInfo.value = null
                } else {
                    _groupInfo.value = GroupInfo(info.isGroupOwner, info.groupOwnerAddress?.hostAddress)
                }
            }
        } catch (ignored: SecurityException) {
            // permission lost
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(address: String, onResult: (Boolean, String?) -> Unit) {
        val manager = manager
        val channel = channel
        if (manager == null || channel == null) {
            onResult(false, "الجهاز مش بيدعم واي فاي مباشر")
            return
        }
        val config = WifiP2pConfig().apply {
            deviceAddress = address
            groupOwnerIntent = 7
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                @Suppress("DEPRECATION")
                wps.setup = android.net.wifi.WpsInfo.PBC
            }
        }
        try {
            manager.connect(channel, config, listener(onResult))
        } catch (error: SecurityException) {
            onResult(false, "محتاج صلاحية الواي فاي والموقع")
        }
    }

    fun disconnect() {
        val manager = manager ?: return
        val channel = channel ?: return
        try {
            manager.removeGroup(channel, null)
        } catch (ignored: SecurityException) {
            // nothing to do
        }
    }

    private fun listener(onResult: (Boolean, String?) -> Unit) = object : WifiP2pManager.ActionListener {
        override fun onSuccess() = onResult(true, null)
        override fun onFailure(reason: Int) = onResult(false, reasonText(reason))
    }

    private fun reasonText(reason: Int): String = when (reason) {
        WifiP2pManager.P2P_UNSUPPORTED -> "الواي فاي مباشر مش مدعوم"
        WifiP2pManager.BUSY -> "الواي فاي مشغول، جرب تاني"
        WifiP2pManager.ERROR -> "حصل خطأ في الواي فاي مباشر"
        else -> "فشل الاتصال (كود $reason)"
    }

    fun peerNameFor(address: String): String? =
        _devices.value.firstOrNull { it.address == address }?.name
}
