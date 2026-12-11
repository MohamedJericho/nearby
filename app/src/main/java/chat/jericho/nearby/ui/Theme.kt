package chat.jericho.nearby.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Navy = Color(0xFF0B1220)
private val NavySurface = Color(0xFF131C2E)
private val Green = Color(0xFF3FB950)
private val Grey = Color(0xFF8B949E)

private val JerichoColors = darkColorScheme(
    primary = Green,
    onPrimary = Navy,
    background = Navy,
    onBackground = Color(0xFFE6EDF3),
    surface = NavySurface,
    onSurface = Color(0xFFE6EDF3),
    secondary = Grey,
)

@Composable
fun NearbyTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = JerichoColors, content = content)
}
