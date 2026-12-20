package app.netrax.ui

import android.annotation.SuppressLint
import android.content.Intent
import androidx.core.net.toUri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.netrax.core.record.CameraStatus
import app.netrax.core.record.RecorderState
import app.netrax.data.CameraConfig
import app.netrax.data.ConfigStore
import app.netrax.hub.HubService
import app.netrax.hub.HubSnapshot
import app.netrax.hub.HubState
import kotlinx.coroutines.delay

@SuppressLint("BatteryLife")
@Composable
fun HomeScreen(go: (String) -> Unit) {
    val ctx = LocalContext.current
    val config by ConfigStore.get(ctx).config.collectAsStateWithLifecycle()
    val hub by HubState.state.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val pm = ctx.getSystemService(PowerManager::class.java)
    var batteryExempt by remember { mutableLongStateOf(0L) }
    val exempt = remember(batteryExempt, now / 5000) { pm.isIgnoringBatteryOptimizations(ctx.packageName) }

    Scaffold(
        topBar = {
            NetraxTopBar("NETRAX hub", actions = {
                IconButton(onClick = { go("log") }) { Icon(Icons.AutoMirrored.Filled.List, "Activity log") }
                IconButton(onClick = { go("settings") }) { Icon(Icons.Default.Settings, "Settings") }
            })
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { go("camera/new") }, icon = { Icon(Icons.Default.Add, null) }, text = { Text("Add camera") })
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!exempt) item {
                Banner("Android may stop recording to save battery. Let NETRAX run in the background.", NetraxColors.warn, "Allow") {
                    ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${ctx.packageName}".toUri()))
                    batteryExempt++
                }
            }
            if (config.cameras.isEmpty()) item {
                Banner("Add your Tapo cameras to start recording. In the Tapo app, create a Camera Account first (camera, gear icon, Advanced Settings, Camera Account).", NetraxColors.ok)
            }
            item { HubCard(hub, config.cameras.isNotEmpty(), now, onStart = { HubService.start(ctx, "user") }, onStop = { HubService.stop(ctx) }) }
            if (config.cameras.isNotEmpty()) item {
                OutlinedButton(onClick = { go("live") }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Videocam, null); HGap(); Text("Live view, all cameras")
                }
            }
            items(config.cameras.withIndex().toList(), key = { it.value.id }) { (i, cam) ->
                CameraCard(i + 1, cam, hub.cameras[cam.id], hub, now, go)
            }
            item { Gap(80) }
        }
    }
}

@Composable
private fun HubCard(hub: HubSnapshot, hasCameras: Boolean, now: Long, onStart: () -> Unit, onStop: () -> Unit) {
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(if (hub.running) NetraxColors.ok else NetraxColors.bad)
            HGap()
            Text(if (hub.running) "Hub running" else "Hub stopped", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (hub.running) OutlinedButton(onClick = onStop) { Text("Stop") }
            else Button(onClick = onStart, enabled = hasCameras) { Text("Start recording") }
        }
        if (hub.running) LabelValue("Running since", Fmt.ago(hub.startedAtMs, now))
        Gap(8)
        val h = hub.health
        if (h != null && h.storageTotalBytes > 0) {
            val used = 1f - h.storageFreeBytes.toFloat() / h.storageTotalBytes
            Text("${hub.storageLabel ?: "Storage"}: ${Fmt.bytes(h.storageTotalBytes - h.storageFreeBytes)} of ${Fmt.bytes(h.storageTotalBytes)} used",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Gap(4)
            Meter(used, if (hub.storageStillShort) NetraxColors.bad else if (used > 0.9f) NetraxColors.warn else NetraxColors.ok)
            Gap(4)
            hub.daysCapacity?.let { LabelValue("Card holds about", "%.1f days of footage".format(it)) }
            if (hub.bytesPerDay > 0) LabelValue("Recording rate", "${Fmt.bytes(hub.bytesPerDay)} per day")
            if (hub.lastRetentionMs > 0) LabelValue("Last cleanup", "${Fmt.ago(hub.lastRetentionMs, now)}, ${hub.lastRetentionDeleted} files removed")
        } else if (hub.running && hub.storagePath == null) {
            Text("No storage found. Insert a memory card.", color = NetraxColors.bad)
        }
        if (h != null) {
            Gap(8)
            val temp = h.batteryTempC
            LabelValue("Phone battery", "${h.batteryPercent}%" + if (h.pluggedIn) ", on charger" else ", NOT charging",
                if (h.pluggedIn) MaterialTheme.colorScheme.onSurface else NetraxColors.bad)
            LabelValue("Phone temperature", "%.0f°C".format(temp), if (temp >= 45) NetraxColors.bad else if (temp >= 40) NetraxColors.warn else MaterialTheme.colorScheme.onSurface)
        }
        if (hub.running) {
            Gap(8)
            val alertsLine = when {
                hub.alertsError != null -> "Not reaching ntfy: ${hub.alertsError}"
                hub.heartbeatOkMs > 0 -> "Working, last check-in ${Fmt.ago(hub.heartbeatOkMs, now)}"
                else -> "Starting"
            }
            LabelValue("Family alerts", alertsLine, if (hub.alertsError != null) NetraxColors.warn else MaterialTheme.colorScheme.onSurface)
            if (hub.alertsPending > 0) LabelValue("Waiting to send", "${hub.alertsPending}")
            for (a in hub.activeAlerts) { Gap(4); Banner(a.title.removePrefix("NETRAX: "), NetraxColors.bad) }
        }
    }
}

@Composable
private fun CameraCard(number: Int, cam: CameraConfig, st: CameraStatus?, hub: HubSnapshot, now: Long, go: (String) -> Unit) {
    SectionCard {
        val state = st?.state
        val fresh = st != null && now - st.lastFrameAtMs < 15_000
        val (color, label) = when {
            !cam.enabled -> NetraxColors.muted to "Paused"
            !hub.running -> NetraxColors.muted to "Hub stopped"
            state == RecorderState.RECORDING && fresh -> NetraxColors.ok to "Recording"
            st?.loginRejected == true -> NetraxColors.bad to "Login rejected"
            state == RecorderState.RETRYING -> NetraxColors.bad to "Offline, retrying"
            else -> NetraxColors.warn to "Connecting"
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(color); HGap()
            Column(Modifier.weight(1f)) {
                Text(cam.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text("Camera $number · ${cam.host} · $label", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (st != null && hub.running) {
            Gap(8)
            if (st.width > 0) LabelValue("Video", "${st.width}×${st.height}, %.0f fps, ${Fmt.bitrate(st.bitrateBps)}".format(st.fps))
            LabelValue("Last frame", Fmt.ago(st.lastFrameAtMs, now))
            if (st.reconnects > 0) LabelValue("Reconnects", "${st.reconnects}")
            if (st.lastError != null && st.state != RecorderState.RECORDING) LabelValue("Problem", st.lastError ?: "", NetraxColors.bad)
        }
        hub.coverage[cam.id]?.let { c ->
            Gap(8)
            val gaps24 = c.gaps.count { it.second > now - 86_400_000L }
            LabelValue("Footage saved", "%.1f days".format(c.daysCovered) + if (gaps24 > 0) ", $gaps24 gaps in last 24 h" else ", no gaps in last 24 h",
                if (gaps24 > 0) NetraxColors.warn else MaterialTheme.colorScheme.onSurface)
        }
        Gap(8)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { go("live/${cam.id}") }, colors = ButtonDefaults.buttonColors()) { Text("Live") }
            OutlinedButton(onClick = { go("recordings/${cam.id}") }) { Text("Recordings") }
            OutlinedButton(onClick = { go("camera/${cam.id}") }) { Text("Edit") }
        }
    }
}
