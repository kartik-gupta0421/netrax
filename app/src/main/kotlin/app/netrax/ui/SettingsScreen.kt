package app.netrax.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.netrax.core.alerts.NtfyClient
import app.netrax.data.ConfigStore
import app.netrax.data.HubSettings
import app.netrax.hub.HubService
import app.netrax.hub.StorageLocator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(back: () -> Unit) {
    val ctx = LocalContext.current
    val store = ConfigStore.get(ctx)
    val config by store.config.collectAsStateWithLifecycle()
    val s = config.settings
    fun set(f: (HubSettings) -> HubSettings) = store.update { it.copy(settings = f(it.settings)) }
    val scope = rememberCoroutineScope()
    var testMsg by remember { mutableStateOf<String?>(null) }
    var confirmNewTopic by remember { mutableStateOf(false) }

    Scaffold(topBar = { NetraxTopBar("Settings", back) }, containerColor = MaterialTheme.colorScheme.background) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionCard {
                Text("Family alerts", style = MaterialTheme.typography.titleMedium)
                Gap(4)
                Text("Each family member installs the free ntfy app, taps +, and scans this code (or enters the topic below). Keep the code private: anyone with it can read NETRAX alerts. Alerts never contain names or pictures.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Gap()
                val client = runCatching { NtfyClient(s.ntfyServer, s.ntfyTopic) }.getOrNull()
                if (client != null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        QrCode(client.subscribeLink(), Modifier.size(220.dp).background(Color.White))
                    }
                    Gap(4)
                    LabelValue("Server", s.ntfyServer)
                    Text(s.ntfyTopic, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Send alerts", Modifier.weight(1f)); Switch(s.alertsEnabled, { v -> set { it.copy(alertsEnabled = v) } }) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Alert if the hub goes silent")
                        Text("ntfy delivers a warning if the hub stops checking in for ${s.silenceAfterMinutes} min (power cut, theft, crash).",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(s.heartbeatEnabled, { v -> set { it.copy(heartbeatEnabled = v) } })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = client != null, onClick = {
                        testMsg = "Sending…"
                        scope.launch {
                            testMsg = withContext(Dispatchers.IO) {
                                runCatching { client!!.publish("NETRAX: test alert", "If you can read this, alerts work.", 3, listOf("white_check_mark")); "Sent. Check a family phone." }
                                    .getOrElse { "Failed: ${it.message}" }
                            }
                        }
                    }) { Text("Send test alert") }
                    TextButton(onClick = { confirmNewTopic = true }) { Text("New topic") }
                }
                testMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (confirmNewTopic) Banner("Make a new topic? Every family phone must scan the new code again.", NetraxColors.warn, "Make new") {
                    set { it.copy(ntfyTopic = NtfyClient.randomTopic()) }; confirmNewTopic = false
                }
            }

            SectionCard {
                Text("Recording storage", style = MaterialTheme.typography.titleMedium)
                val vols = remember { StorageLocator.volumes(ctx) }
                val current = StorageLocator.pick(ctx, s.storagePath)
                for (v in vols) Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(v.dir.path == current?.dir?.path, { set { it.copy(storagePath = v.dir.path) }; HubService.reload(ctx) })
                    Text("${v.label}: ${Fmt.bytes(v.freeBytes)} free of ${Fmt.bytes(v.totalBytes)}")
                }
                Text("Recordings are kept in NETRAX's own folder. Uninstalling NETRAX deletes them, so update the app rather than reinstalling.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            SectionCard {
                Text("Retention", style = MaterialTheme.typography.titleMedium)
                Text("Keep footage for up to ${s.maxAgeDays} days")
                Slider(s.maxAgeDays.toFloat(), { v -> set { it.copy(maxAgeDays = v.roundToInt()) } }, valueRange = 1f..60f)
                Text("Always keep ${s.minFreePercent}% of the card free")
                Slider(s.minFreePercent.toFloat(), { v -> set { it.copy(minFreePercent = v.roundToInt()) } }, valueRange = 5f..30f)
                Text("Oldest footage is deleted first. Starred recordings are never deleted.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            SectionCard {
                Text("Segment length: ${s.segmentMinutes} min", style = MaterialTheme.typography.titleMedium)
                Slider(s.segmentMinutes.toFloat(), { v -> set { it.copy(segmentMinutes = v.roundToInt()) } }, valueRange = 1f..15f,
                    onValueChangeFinished = { HubService.reload(ctx) })
            }
        }
    }
}
