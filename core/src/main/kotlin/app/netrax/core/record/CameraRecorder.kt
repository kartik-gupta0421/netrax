package app.netrax.core.record

import app.netrax.core.h264.H264Depacketizer
import app.netrax.core.rtsp.RtspClient
import app.netrax.core.rtsp.RtspException
import app.netrax.core.rtsp.RtspUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.launch
import java.io.File

/** What a camera to record looks like to the recorder. */
data class CameraSource(
    val id: String,
    /** Full rtsp:// URL without credentials, e.g. rtsp://192.168.1.20:554/stream1 */
    val url: String,
    val username: String?,
    val password: String?,
)

enum class RecorderState { STARTING, CONNECTING, RECORDING, RETRYING, STOPPED }

data class CameraStatus(
    val cameraId: String,
    val state: RecorderState = RecorderState.STARTING,
    /** When the recorder started; offline time counts from here until the first frame. */
    val startedAtMs: Long = 0,
    val lastFrameAtMs: Long = 0,
    val connectedSinceMs: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    val bitrateBps: Long = 0,
    val fps: Double = 0.0,
    val currentFile: String? = null,
    val lastError: String? = null,
    val lastErrorAtMs: Long = 0,
    /** Set while writing to storage is failing; cleared after the next successful frame. */
    val storageErrorSinceMs: Long = 0,
    val loginRejected: Boolean = false,
    val reconnects: Int = 0,
    val lostPackets: Long = 0,
)

/** One line of the per-camera recording log (connects, drops, gaps). */
data class RecorderEvent(val timeMs: Long, val cameraId: String, val kind: String, val detail: String)

/**
 * Records one camera forever: connect, write segments, and on any failure close the segment
 * cleanly, wait a short backoff (1, 2, 4, 8 s, never more than [maxBackoffMs]) and reconnect.
 * Cancel the coroutine that runs [run] to stop it.
 */
class CameraRecorder(
    private val source: CameraSource,
    private val store: SegmentStore,
    private val segmentMs: Long = 5 * 60_000L,
    private val maxBackoffMs: Long = 8_000L,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onEvent: (RecorderEvent) -> Unit = {},
) {
    private val _status = MutableStateFlow(CameraStatus(source.id, startedAtMs = clock()))
    val status: StateFlow<CameraStatus> = _status.asStateFlow()

    suspend fun run() {
        var backoff = 1_000L
        var attempt = 0
        _status.update { it.copy(state = RecorderState.STARTING, startedAtMs = clock()) }
        while (coroutineContext.isActive) {
            val url = RtspUrl.parse(source.url, source.username, source.password)
            val client = RtspClient(url)
            val segmenter = Segmenter(store, source.id, segmentMs, clock) { f ->
                onEvent(RecorderEvent(clock(), source.id, "segment", f.name))
            }
            var gotFrames = false
            _status.update { it.copy(state = RecorderState.CONNECTING) }
            try {
                coroutineScope {
                    val reader = launch(Dispatchers.IO) {
                        val info = client.start()
                        val depack = H264Depacketizer(info.track.sps, info.track.pps) { s, p -> segmenter.setParameterSets(s, p) }
                        if (info.track.sps != null && info.track.pps != null) segmenter.setParameterSets(info.track.sps, info.track.pps)
                        val now = clock()
                        _status.update { it.copy(state = RecorderState.RECORDING, connectedSinceMs = now, loginRejected = false) }
                        onEvent(RecorderEvent(now, source.id, "connected", info.server ?: ""))
                        val meter = RateMeter(clock)
                        client.readLoop { pkt ->
                            for (au in depack.push(pkt)) {
                                segmenter.onFrame(au)
                                gotFrames = true
                                val t = clock()
                                meter.add(au.size)
                                if (meter.shouldPublish(t)) {
                                    val sps = depack.sps
                                    val dims = sps?.let { runCatching { app.netrax.core.h264.Sps.parse(it) }.getOrNull() }
                                    _status.update {
                                        it.copy(
                                            lastFrameAtMs = t, bitrateBps = meter.bitrate(), fps = meter.fps(),
                                            width = dims?.width ?: it.width, height = dims?.height ?: it.height,
                                            currentFile = segmenter.currentFile?.name, storageErrorSinceMs = 0,
                                            lostPackets = depack.lostPackets,
                                        )
                                    }
                                    meter.reset(t)
                                }
                            }
                        }
                    }
                    try {
                        reader.join()
                    } finally {
                        client.close() // unblocks the reader when we are cancelled
                    }
                }
            } catch (e: CancellationException) {
                closeQuietly(segmenter)
                _status.update { it.copy(state = RecorderState.STOPPED) }
                throw e
            } catch (e: Exception) {
                val now = clock()
                val storage = e is StorageException
                val login = (e as? RtspException)?.statusCode == 401
                _status.update {
                    it.copy(
                        state = RecorderState.RETRYING, lastError = e.message ?: e.javaClass.simpleName, lastErrorAtMs = now,
                        storageErrorSinceMs = if (storage) (it.storageErrorSinceMs.takeIf { s -> s > 0 } ?: now) else it.storageErrorSinceMs,
                        loginRejected = login, reconnects = it.reconnects + 1,
                    )
                }
                onEvent(RecorderEvent(now, source.id, if (storage) "storage-error" else "disconnected", e.message ?: e.javaClass.simpleName))
            } finally {
                client.close()
            }
            closeQuietly(segmenter)
            if (gotFrames) { backoff = 1_000L; attempt = 0 }
            attempt++
            // A wrong password will not fix itself quickly; don't hammer the camera (it may lock the account).
            val wait = if (_status.value.loginRejected) 60_000L else backoff
            delay(wait)
            backoff = (backoff * 2).coerceAtMost(maxBackoffMs)
        }
    }

    private fun closeQuietly(s: Segmenter) {
        try { s.close() } catch (e: Exception) {
            onEvent(RecorderEvent(clock(), source.id, "storage-error", e.message ?: "close failed"))
        }
    }

    private class RateMeter(private val clock: () -> Long) {
        private var since = clock()
        private var bytes = 0L
        private var frames = 0
        fun add(n: Int) { bytes += n; frames++ }
        fun shouldPublish(now: Long) = now - since >= 2_000
        fun bitrate(): Long { val ms = (clock() - since).coerceAtLeast(1); return bytes * 8_000 / ms }
        fun fps(): Double { val ms = (clock() - since).coerceAtLeast(1); return frames * 1000.0 / ms }
        fun reset(now: Long) { since = now; bytes = 0; frames = 0 }
    }
}

/** Finishes any segments a crash left open. Call once before recording starts. */
fun repairInterruptedSegments(root: File) = app.netrax.core.mp4.Mp4Repair.repairAll(root)
