package app.netrax.ui

import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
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
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.PlayerView
import app.netrax.data.CameraConfig
import app.netrax.data.ConfigStore
import app.netrax.data.SecretBox
import java.net.URLEncoder

/** Live view on home Wi-Fi, straight from the camera (low-quality stream in the grid). */
@Composable
fun LiveScreen(cameraId: String?, back: () -> Unit, go: (String) -> Unit) {
    val ctx = LocalContext.current
    val config by ConfigStore.get(ctx).config.collectAsStateWithLifecycle()
    val cams = config.cameras
    Scaffold(topBar = { NetraxTopBar(if (cameraId == null) "Live" else cams.firstOrNull { it.id == cameraId }?.name ?: "Live", back) },
        containerColor = MaterialTheme.colorScheme.background) { pad ->
        if (cameraId == null) {
            LazyVerticalGrid(GridCells.Adaptive(300.dp), Modifier.fillMaxSize().padding(pad).padding(8.dp)) {
                items(cams, key = { it.id }) { cam ->
                    Column(Modifier.padding(4.dp).clickable { go("live/${cam.id}") }) {
                        RtspPlayer(cam, cam.livePath, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                        Text(cam.name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(4.dp))
                    }
                }
            }
        } else {
            val cam = cams.firstOrNull { it.id == cameraId } ?: return@Scaffold
            var hq by remember { mutableStateOf(false) }
            Column(Modifier.fillMaxSize().padding(pad)) {
                RtspPlayer(cam, if (hq) cam.recordPath else cam.livePath, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                FilterChip(hq, { hq = !hq }, label = { Text("High quality") }, modifier = Modifier.padding(12.dp))
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
fun RtspPlayer(cam: CameraConfig, path: String, modifier: Modifier) {
    val ctx = LocalContext.current
    val pass = remember(cam) { SecretBox.decrypt(cam.passwordEnc) ?: "" }
    val uri = remember(cam, path) {
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        "rtsp://${enc(cam.username)}:${enc(pass)}@${cam.host}:${cam.port}/${path.trimStart('/')}".toUri()
    }
    val player = remember(uri) {
        ExoPlayer.Builder(ctx).build().apply {
            setMediaSource(RtspMediaSource.Factory().setForceUseRtpTcp(true).createMediaSource(MediaItem.fromUri(uri)))
            volume = 0f
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView({ PlayerView(it).apply { useController = false; this.player = player } }, Modifier.fillMaxSize())
    }
}
