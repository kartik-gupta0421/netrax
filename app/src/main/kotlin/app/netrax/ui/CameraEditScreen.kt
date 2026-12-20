package app.netrax.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.netrax.core.h264.Sps
import app.netrax.core.rtsp.RtspClient
import app.netrax.core.rtsp.RtspUrl
import app.netrax.data.CameraConfig
import app.netrax.data.ConfigStore
import app.netrax.data.SecretBox
import app.netrax.hub.HubService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CameraEditScreen(cameraId: String?, back: () -> Unit) {
    val ctx = LocalContext.current
    val store = ConfigStore.get(ctx)
    val existing = remember(cameraId) { store.config.value.cameras.firstOrNull { it.id == cameraId } }
    var name by remember { mutableStateOf(existing?.name ?: "Camera ${store.config.value.cameras.size + 1}") }
    var host by remember { mutableStateOf(existing?.host ?: "") }
    var port by remember { mutableStateOf((existing?.port ?: 554).toString()) }
    var user by remember { mutableStateOf(existing?.username ?: "") }
    var pass by remember { mutableStateOf(existing?.let { SecretBox.decrypt(it.passwordEnc) } ?: "") }
    var recordPath by remember { mutableStateOf(existing?.recordPath ?: "stream1") }
    var livePath by remember { mutableStateOf(existing?.livePath ?: "stream2") }
    var enabled by remember { mutableStateOf(existing?.enabled ?: true) }
    var testResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var testing by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val valid = host.isNotBlank() && user.isNotBlank() && pass.isNotBlank() && port.toIntOrNull() != null

    fun build() = CameraConfig(
        id = existing?.id ?: CameraConfig(name = "", host = "", username = "", passwordEnc = "").id,
        name = name.trim().ifEmpty { "Camera" }, host = host.trim(), port = port.toIntOrNull() ?: 554,
        username = user.trim(), passwordEnc = SecretBox.encrypt(pass), recordPath = recordPath.trim(), livePath = livePath.trim(), enabled = enabled,
    )

    Scaffold(topBar = { NetraxTopBar(if (existing == null) "Add camera" else "Edit camera", back) }, containerColor = MaterialTheme.colorScheme.background) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Use the Camera Account you created in the Tapo app (gear icon, Advanced Settings, Camera Account), not your TP-Link login. Give the camera a fixed IP in your router.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(name, { name = it }, label = { Text("Name (shown only in the app)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(host, { host = it }, label = { Text("Camera IP address") }, singleLine = true, modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                OutlinedTextField(port, { port = it.filter(Char::isDigit) }, label = { Text("Port") }, singleLine = true, modifier = Modifier.weight(0.4f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
            OutlinedTextField(user, { user = it }, label = { Text("Camera account username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(pass, { pass = it }, label = { Text("Camera account password") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(recordPath, { recordPath = it }, label = { Text("Recording stream") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(livePath, { livePath = it }, label = { Text("Live stream") }, singleLine = true, modifier = Modifier.weight(1f))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Record this camera", Modifier.weight(1f)); Switch(enabled, { enabled = it })
            }
            OutlinedButton(enabled = valid && !testing, onClick = {
                testing = true; testResult = null
                scope.launch {
                    testResult = withContext(Dispatchers.IO) { testConnection(build().url(recordPath), user.trim(), pass) }
                    testing = false
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(if (testing) "Testing…" else "Test connection") }
            testResult?.let { (ok, msg) -> Banner(msg, if (ok) NetraxColors.ok else NetraxColors.bad) }
            Button(enabled = valid, onClick = {
                val cam = build()
                store.update { c ->
                    val list = if (existing == null) c.cameras + cam else c.cameras.map { if (it.id == cam.id) cam else it }
                    c.copy(cameras = list)
                }
                HubService.reload(ctx)
                back()
            }, modifier = Modifier.fillMaxWidth()) { Text("Save") }
            if (existing != null) {
                if (!confirmDelete) TextButton(onClick = { confirmDelete = true }) { Text("Remove camera", color = NetraxColors.bad) }
                else Banner("Remove this camera? Its recordings stay on the card until cleanup deletes them.", NetraxColors.bad, "Remove") {
                    store.update { c -> c.copy(cameras = c.cameras.filterNot { it.id == existing.id }) }
                    HubService.reload(ctx)
                    back()
                }
            }
        }
    }
}

private fun testConnection(url: String, user: String, pass: String): Pair<Boolean, String> {
    val client = RtspClient(RtspUrl.parse(url, user, pass))
    return try {
        val info = client.start()
        val dims = info.track.sps?.let { runCatching { Sps.parse(it) }.getOrNull() }
        true to "Connected. H.264" + (dims?.let { " ${it.width}×${it.height}" } ?: "") + (info.server?.let { " · $it" } ?: "")
    } catch (e: Exception) {
        false to (e.message ?: "Could not connect") + if (e is java.net.ConnectException || e is java.net.SocketTimeoutException) ". Is the IP right and the phone on the same Wi-Fi?" else ""
    } finally {
        client.close()
    }
}
