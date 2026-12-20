package app.netrax.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.material3.MaterialTheme

/** Screens, as a tiny back stack of route strings ("home", "camera/<id>", "live/<id>", ...). */
class MainActivity : ComponentActivity() {
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent {
            NetraxTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    var stack by rememberSaveable { mutableStateOf(listOf("home")) }
                    val go: (String) -> Unit = { stack = stack + it }
                    val back: () -> Unit = { if (stack.size > 1) stack = stack.dropLast(1) }
                    BackHandler(enabled = stack.size > 1, onBack = back)
                    val route = stack.last()
                    Box(Modifier.fillMaxSize()) {
                        when {
                            route == "home" -> HomeScreen(go)
                            route == "settings" -> SettingsScreen(back)
                            route == "camera/new" -> CameraEditScreen(null, back)
                            route.startsWith("camera/") -> CameraEditScreen(route.substringAfter('/'), back)
                            route == "live" -> LiveScreen(null, back, go)
                            route.startsWith("live/") -> LiveScreen(route.substringAfter('/'), back, go)
                            route.startsWith("recordings/") -> RecordingsScreen(route.substringAfter('/'), back, go)
                            route.startsWith("play/") -> PlayerScreen(route.substringAfter('/'), back)
                            route == "log" -> LogScreen(back)
                        }
                    }
                }
            }
        }
    }
}
