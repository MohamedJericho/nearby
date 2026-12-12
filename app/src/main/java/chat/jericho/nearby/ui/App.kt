package chat.jericho.nearby.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import chat.jericho.nearby.call.CallState
import chat.jericho.nearby.net.DiscoveredDevice
import chat.jericho.nearby.net.LinkEngine
import chat.jericho.nearby.net.LinkState

@Composable
fun NearbyApp(
    engine: LinkEngine,
    scanned: String?,
    onScan: () -> Unit,
) {
    val state by engine.state.collectAsState()
    val messages by engine.messages.collectAsState()
    val callState by engine.calls.state.collectAsState()
    if (callState is CallState.Ringing || callState is CallState.Dialling || callState is CallState.Active) {
        val peerName = (state as? LinkState.Connected)?.peer?.name ?: "الجهاز التاني"
        CallScreen(manager = engine.calls, state = callState, peerName = peerName)
        return
    }
    when (val current = state) {
        is LinkState.Connected -> ChatScreen(
            engine = engine,
            peerName = current.peer.name,
            messages = messages,
        )
        is LinkState.Pairing -> PairScreen(
            engine = engine,
            fingerprint = current.fingerprint,
            peerName = current.peerName,
            scanned = scanned,
            onScan = onScan,
        )
        else -> HomeScreen(engine = engine, state = current)
    }
}

@Composable
private fun HomeScreen(engine: LinkEngine, state: LinkState) {
    val devices by engine.p2p.devices.collectAsState()
    val lanDevices by engine.lan.found.collectAsState()
    var manualIp by remember { mutableStateOf("") }
    var showManual by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().padding(20.dp)) {
        Text(
            text = "قريب",
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = "محادثة بين جهازين على نفس المكان، بدون إنترنت",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
        )
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(text = statusText(state), style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "بصمة جهازك: " + engine.localFingerprintPreview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(
                onClick = { if (state is LinkState.Searching) engine.stopDiscovery() else engine.startDiscovery() },
                modifier = Modifier.weight(1f),
            ) {
                Text(if (state is LinkState.Searching) "قف" else "ابحث")
            }
            OutlinedButton(onClick = { showManual = !showManual }, modifier = Modifier.weight(1f)) {
                Text("اتصال يدوي")
            }
        }
        if (showManual) {
            Column(modifier = Modifier.padding(top = 12.dp)) {
                Text(
                    text = "لو الواي فاي مباشر مش شغال: وصّلوا الجهازين على نفس الهوت سبوت، وخلي جهاز يبدأ استقبال والتاني يكتب عنوانه.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
                OutlinedTextField(
                    value = manualIp,
                    onValueChange = { manualIp = it },
                    label = { Text("عنوان الجهاز التاني (مثال 192.168.43.1)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Button(onClick = { engine.hostManually() }, modifier = Modifier.weight(1f)) {
                        Text("أستقبل")
                    }
                    Button(
                        onClick = { engine.connectManually(manualIp.trim()) },
                        enabled = manualIp.isNotBlank(),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("اتصل")
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = if (devices.isEmpty() && lanDevices.isEmpty()) "مفيش أجهزة ظاهرة لسه" else "الأجهزة القريبة",
            style = MaterialTheme.typography.titleSmall,
        )
        LazyColumn(modifier = Modifier.fillMaxSize().padding(top = 8.dp)) {
            items(devices) { device ->
                DeviceRow(device = device, onClick = { engine.connectTo(device) })
            }
            items(lanDevices) { device ->
                LanDeviceRow(
                    name = device.name,
                    address = device.address,
                    onClick = { engine.connectManually(device.address) },
                )
            }
        }
    }
}

@Composable
private fun LanDeviceRow(name: String, address: String, onClick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = "$address — نفس الشبكة",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Button(onClick = onClick) { Text("اتصل") }
        }
    }
}

@Composable
private fun DeviceRow(device: DiscoveredDevice, onClick: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = device.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = device.address,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            Button(onClick = onClick) { Text("اتصل") }
        }
    }
}

@Composable
private fun PairScreen(
    engine: LinkEngine,
    fingerprint: String,
    peerName: String,
    scanned: String?,
    onScan: () -> Unit,
) {
    val identityHex = engine.pendingIdentityHex
    var name by remember { mutableStateOf("") }
    val matches = scanned != null && scanned == identityHex

    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = "ربط جهاز جديد", style = MaterialTheme.typography.headlineSmall)
        Text(
            text = peerName,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )
        Text(
            text = fingerprint,
            style = MaterialTheme.typography.headlineMedium,
            fontFamily = FontFamily.Monospace,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = "لازم نفس الأرقام تظهر على الجهاز التاني. لو مختلفة، في حد في النص: الغي الربط.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
        )
        if (identityHex != null) {
            val bitmap = remember(identityHex) { Qr.bitmap(Qr.payload(identityHex), 420) }
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "كود الربط",
                    modifier = Modifier.size(200.dp).background(androidx.compose.ui.graphics.Color.White),
                )
            }
        }
        OutlinedButton(onClick = onScan, modifier = Modifier.padding(top = 16.dp)) {
            Text("امسح كود الجهاز التاني")
        }
        Text(
            text = when {
                scanned == null -> "لسه ما امسحتش كود الجهاز التاني"
                matches -> "الكود مطابق لجهاز الاتصال"
                else -> "الكود مش مطابق! متكملش"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (matches) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
            modifier = Modifier.padding(top = 8.dp),
        )
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("اسم الجهاز التاني") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        )
        Button(
            onClick = { engine.confirmPairing(name) },
            enabled = matches,
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        ) {
            Text("الأرقام مطابقة، اربط")
        }
        OutlinedButton(
            onClick = { engine.cancelPairing() },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        ) {
            Text("إلغاء")
        }
    }
}

private fun statusText(state: LinkState): String = when (state) {
    is LinkState.Idle -> "غير متصل"
    is LinkState.Searching -> "بيدور على الجهاز التاني…"
    is LinkState.Connecting -> "بيتصل بـ ${state.name}"
    is LinkState.Pairing -> "محتاج تأكيد الربط"
    is LinkState.Connected -> "متصل"
    is LinkState.Failed -> state.reason
}
