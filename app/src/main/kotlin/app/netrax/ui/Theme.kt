package app.netrax.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object NetraxColors {
    val ok = Color(0xFF4FD1C5)
    val warn = Color(0xFFF6AD55)
    val bad = Color(0xFFF56565)
    val muted = Color(0xFF8A94A6)
}

private val scheme = darkColorScheme(
    primary = NetraxColors.ok,
    onPrimary = Color(0xFF00201D),
    background = Color(0xFF0E1116),
    surface = Color(0xFF161B22),
    surfaceVariant = Color(0xFF1F2630),
    onSurface = Color(0xFFE6EAF0),
    onSurfaceVariant = Color(0xFFB4BDCB),
    error = NetraxColors.bad,
)

@Composable
fun NetraxTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, content = content)
