package chat.jericho.nearby.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import chat.jericho.nearby.data.Store
import chat.jericho.nearby.net.LinkHolder
import chat.jericho.nearby.service.LinkService
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Store(this)
        val engine = LinkHolder.get(this, store)
        requestPermissions()

        setContent {
            NearbyTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    var scanned by remember { mutableStateOf<String?>(null) }
                    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
                        val contents = result.contents
                        scanned = contents?.let { Qr.identityFromPayload(it) } ?: "غير صالح"
                    }
                    Surface(modifier = Modifier.fillMaxSize()) {
                        NearbyApp(
                            engine = engine,
                            scanned = scanned,
                            onScan = {
                                val options = ScanOptions().apply {
                                    setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                    setPrompt("امسح كود الجهاز التاني")
                                    setBeepEnabled(false)
                                    setOrientationLocked(false)
                                }
                                scanner.launch(options)
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        LinkService.start(this)
    }

    private fun requestPermissions() {
        val wanted = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            wanted += Manifest.permission.NEARBY_WIFI_DEVICES
            wanted += Manifest.permission.POST_NOTIFICATIONS
        } else {
            wanted += Manifest.permission.ACCESS_FINE_LOCATION
        }
        wanted += Manifest.permission.CAMERA
        wanted += Manifest.permission.RECORD_AUDIO
        val missing = wanted.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) return
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
            .launch(missing.toTypedArray())
    }
}
