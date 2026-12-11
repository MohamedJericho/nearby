package chat.jericho.nearby.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import chat.jericho.nearby.call.CallManager
import chat.jericho.nearby.call.CallState
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

@Composable
fun CallScreen(manager: CallManager, state: CallState, peerName: String) {
    val video = when (state) {
        is CallState.Active -> state.video
        is CallState.Dialling -> state.video
        is CallState.Ringing -> state.video
        else -> false
    }
    Box(modifier = Modifier.fillMaxSize().background(Color(0xFF0B1220))) {
        if (video) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { context ->
                    SurfaceViewRenderer(context).apply {
                        setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                        setEnableHardwareScaler(true)
                    }
                },
                update = { view -> manager.attachRemoteView(view) },
            )
            AndroidView(
                modifier = Modifier.align(Alignment.TopEnd).padding(16.dp).size(110.dp, 150.dp),
                factory = { context ->
                    SurfaceViewRenderer(context).apply {
                        setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
                        setMirror(true)
                    }
                },
                update = { view -> manager.attachLocalView(view) },
            )
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Bottom,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = peerName,
                style = MaterialTheme.typography.headlineSmall,
                color = Color(0xFFE6EDF3),
                modifier = Modifier.padding(bottom = 8.dp),
            )
            Text(
                text = when (state) {
                    is CallState.Ringing -> "مكالمة جاية" + if (video) " (فيديو)" else ""
                    is CallState.Dialling -> "بترن على الجهاز التاني…"
                    is CallState.Active -> "المكالمة شغالة"
                    else -> ""
                },
                style = MaterialTheme.typography.bodyLarge,
                color = Color(0xFF8B949E),
                modifier = Modifier.padding(bottom = 24.dp),
            )
            if (state is CallState.Ringing) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Button(
                        onClick = { manager.decline() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB62324)),
                        modifier = Modifier.weight(1f).height(52.dp),
                    ) { Text("ارفض") }
                    Button(
                        onClick = { manager.accept() },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3FB950)),
                        modifier = Modifier.weight(1f).height(52.dp),
                    ) { Text("رد") }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedButton(
                        onClick = { manager.toggleMute() },
                        modifier = Modifier.weight(1f),
                    ) { Text(if (manager.muted.value) "شغّل الصوت" else "اكتم") }
                    if (video) {
                        OutlinedButton(
                            onClick = { manager.switchCamera() },
                            modifier = Modifier.weight(1f),
                        ) { Text("بدّل الكاميرا") }
                    }
                }
                Button(
                    onClick = { manager.hangup() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB62324)),
                    shape = RoundedCornerShape(26.dp),
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text("اقفل المكالمة") }
            }
        }
    }
}
