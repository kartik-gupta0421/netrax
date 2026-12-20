package app.netrax.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import app.netrax.core.record.Segment
import app.netrax.core.record.SegmentStore
import app.netrax.data.ConfigStore
import app.netrax.hub.HubState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar

@Composable
fun RecordingsScreen(cameraId: String, back: () -> Unit, go: (String) -> Unit) {
    val ctx = LocalContext.current
    val config by ConfigStore.get(ctx).config.collectAsStateWithLifecycle()
    val hub by HubState.state.collectAsStateWithLifecycle()
    val cam = config.cameras.firstOrNull { it.id == cameraId }
    val root = hub.storagePath
    var segments by remember { mutableStateOf<List<Segment>>(emptyList()) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh, root) {
        segments = withContext(Dispatchers.IO) { root?.let { SegmentStore(File(it)).list(cameraId).reversed() } ?: emptyList() }
    }
    val days = segments.groupBy { dayStart(it.startMs) }.toSortedMap(compareByDescending { it })
    var day by remember(days.keys.firstOrNull()) { mutableStateOf(days.keys.firstOrNull()) }

    Scaffold(topBar = { NetraxTopBar("Recordings · ${cam?.name ?: cameraId}", back) }, containerColor = MaterialTheme.colorScheme.background) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (root == null) { Text("Start the hub to see recordings.", Modifier.padding(16.dp)); return@Column }
            if (segments.isEmpty()) { Text("No recordings yet.", Modifier.padding(16.dp)); return@Column }
            LazyRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(days.keys.toList()) { d -> FilterChip(d == day, { day = d }, label = { Text(Fmt.day(d)) }) }
            }
            val list = days[day] ?: emptyList()
            DayStrip(list, day ?: 0)
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                items(list, key = { it.file.path }) { s ->
                    Row(Modifier.fillMaxWidth().clickable(enabled = !s.inProgress) { go("play/${s.file.path}") }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${Fmt.time(s.startMs)} – ${Fmt.time(s.endMs)}", style = MaterialTheme.typography.bodyLarge)
                            Text(Fmt.duration(s.durationMs) + " · " + Fmt.bytes(s.sizeBytes) + if (s.inProgress) " · recording now" else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { SegmentStore(File(root)).setStarred(s, !s.starred); refresh++ }) {
                            Icon(if (s.starred) Icons.Default.Star else Icons.Default.StarBorder, if (s.starred) "Unstar" else "Star (keep forever)",
                                tint = if (s.starred) NetraxColors.warn else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** A 24-hour bar for the chosen day: filled where footage exists, so gaps stand out. */
@Composable
private fun DayStrip(segments: List<Segment>, dayStartMs: Long) {
    val dayMs = 86_400_000f
    Box(Modifier.fillMaxWidth().padding(12.dp).aspectRatio(40f).background(MaterialTheme.colorScheme.surfaceVariant)) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            for (s in segments) {
                val x0 = ((s.startMs - dayStartMs) / dayMs).coerceIn(0f, 1f) * size.width
                val x1 = ((s.endMs - dayStartMs) / dayMs).coerceIn(0f, 1f) * size.width
                drawRect(NetraxColors.ok, topLeft = androidx.compose.ui.geometry.Offset(x0, 0f),
                    size = androidx.compose.ui.geometry.Size((x1 - x0).coerceAtLeast(1f), size.height))
            }
        }
    }
}

private fun dayStart(ms: Long): Long = Calendar.getInstance().apply {
    timeInMillis = ms; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
}.timeInMillis

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(path: String, back: () -> Unit) {
    val ctx = LocalContext.current
    val player = remember(path) {
        ExoPlayer.Builder(ctx).build().apply { setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(File(path)))); playWhenReady = true; prepare() }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    Scaffold(topBar = { NetraxTopBar(File(path).nameWithoutExtension, back) }, containerColor = Color.Black) { pad ->
        AndroidView({ PlayerView(it).apply { this.player = player } }, Modifier.fillMaxSize().padding(pad))
    }
}
