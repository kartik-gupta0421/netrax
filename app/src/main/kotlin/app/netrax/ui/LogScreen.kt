package app.netrax.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.netrax.hub.HubState

@Composable
fun LogScreen(back: () -> Unit) {
    val hub by HubState.state.collectAsStateWithLifecycle()
    Scaffold(topBar = { NetraxTopBar("Activity", back) }, containerColor = MaterialTheme.colorScheme.background) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp)) {
            if (hub.events.isEmpty()) item { Text("Nothing yet.") }
            items(hub.events.reversed()) { e ->
                Text("${Fmt.dateTime(e.timeMs)}  ${e.cameraId}  ${e.kind}  ${e.detail}", style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 4.dp))
            }
        }
    }
}
