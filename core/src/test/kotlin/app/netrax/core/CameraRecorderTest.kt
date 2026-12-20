package app.netrax.core

import app.netrax.core.record.CameraRecorder
import app.netrax.core.record.CameraSource
import app.netrax.core.record.RecorderEvent
import app.netrax.core.record.RecorderState
import app.netrax.core.record.SegmentStore
import app.netrax.core.testutil.AnnexB
import app.netrax.core.testutil.FakeRtspCamera
import app.netrax.core.testutil.Ffprobe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Collections

/** Records from a simulated Tapo camera in real time, with drops and an outage. Takes about 25 s. */
class CameraRecorderTest {
    @get:Rule val tmp = TemporaryFolder()
    private val frames = AnnexB.frames(AnnexB.resource("test360p15.h264"))

    @Test fun `records continuously, reconnects fast after drops, and every segment plays`() = runBlocking {
        assumeTrue(Ffprobe.available)
        FakeRtspCamera(frames, fps = 15).use { cam ->
            val store = SegmentStore(tmp.root)
            val events = Collections.synchronizedList(ArrayList<RecorderEvent>())
            val rec = CameraRecorder(
                CameraSource("cam1", cam.url, "tapo", "secret"), store,
                segmentMs = 4_000, onEvent = { events.add(it) },
            )
            val job = launch(Dispatchers.Default) { rec.run() }
            delay(7_000)
            assertEquals(RecorderState.RECORDING, rec.status.value.state)
            assertEquals(640, rec.status.value.width)

            // Wi-Fi blip: connection cut. Recorder must be back within a few seconds.
            val dropAt = System.currentTimeMillis()
            cam.dropClients()
            delay(500)
            waitUntil(10_000) { rec.status.value.state == RecorderState.RECORDING && cam.sessionsStarted.get() >= 2 }
            val reconnectMs = System.currentTimeMillis() - dropAt
            assertTrue("reconnect took $reconnectMs ms", reconnectMs < 5_000)

            // Camera offline for 6 s (unplugged), then back.
            cam.setOnline(false)
            delay(6_000)
            assertEquals(RecorderState.RETRYING, rec.status.value.state)
            val lastFrameBefore = rec.status.value.lastFrameAtMs
            assertTrue(System.currentTimeMillis() - lastFrameBefore > 4_000)
            cam.setOnline(true)
            waitUntil(12_000) { rec.status.value.state == RecorderState.RECORDING && rec.status.value.lastFrameAtMs > lastFrameBefore }
            delay(4_000)
            job.cancelAndJoin()

            val segs = store.list("cam1")
            assertTrue("expected several segments, got ${segs.size}", segs.size >= 4)
            for (s in segs) {
                assertTrue("${s.file.name} still open", !s.inProgress)
                assertEquals("decode errors in ${s.file.name}", "", Ffprobe.decodeErrors(s.file))
                assertTrue(Ffprobe.durationSec(s.file) <= 4.0 + 2.5) // cut on the first keyframe after 4 s (GOP 2 s)
            }
            assertTrue(events.any { it.kind == "disconnected" })
        }
    }

    @Test fun `wrong password is reported as a login problem`() = runBlocking {
        FakeRtspCamera(frames).use { cam ->
            val rec = CameraRecorder(CameraSource("cam1", cam.url, "tapo", "wrong"), SegmentStore(tmp.root))
            val job = launch(Dispatchers.Default) { rec.run() }
            waitUntil(5_000) { rec.status.value.loginRejected }
            job.cancelAndJoin()
            assertTrue(rec.status.value.lastError!!.contains("password"))
        }
    }

    @Test fun `camera that sends parameter sets only in-band still records`() = runBlocking {
        assumeTrue(Ffprobe.available)
        FakeRtspCamera(frames, sendSpropInSdp = false).use { cam ->
            val store = SegmentStore(tmp.root)
            val rec = CameraRecorder(CameraSource("cam2", cam.url, "tapo", "secret"), store, segmentMs = 60_000)
            val job = launch(Dispatchers.Default) { rec.run() }
            delay(4_000)
            job.cancelAndJoin()
            val segs = store.list("cam2")
            assertEquals(1, segs.size)
            assertEquals("", Ffprobe.decodeErrors(segs[0].file))
        }
    }

    private suspend fun waitUntil(timeoutMs: Long, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > end) throw AssertionError("condition not met in $timeoutMs ms")
            delay(100)
        }
    }
}
