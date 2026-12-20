package app.netrax.core.record

import app.netrax.core.h264.AccessUnit
import app.netrax.core.mp4.Mp4Writer
import java.io.File
import java.io.IOException

/**
 * Cuts a camera's frames into MP4 segments of about [segmentMs], always starting each segment on a
 * keyframe so every file plays on its own. Storage errors surface as [StorageException].
 */
class Segmenter(
    private val store: SegmentStore,
    private val cameraId: String,
    private val segmentMs: Long = 5 * 60_000L,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onClosed: (File) -> Unit = {},
) {
    private var writer: Mp4Writer? = null
    private var segStartTs = 0L
    private var lastTs = Long.MIN_VALUE
    private var sps: ByteArray? = null
    private var pps: ByteArray? = null
    private var paramsChanged = false

    val currentFile: File? get() = writer?.file
    var bytesTotal = 0L
        private set
    var framesTotal = 0L
        private set

    fun setParameterSets(newSps: ByteArray, newPps: ByteArray) {
        if (sps?.contentEquals(newSps) == true && pps?.contentEquals(newPps) == true) return
        if (sps != null) paramsChanged = true
        sps = newSps; pps = newPps
    }

    fun onFrame(au: AccessUnit) {
        val s = sps ?: return
        val p = pps ?: return
        var w = writer
        // Timestamps going backwards a lot means the camera restarted its clock: start a new file.
        val jumped = lastTs != Long.MIN_VALUE && (au.timestamp90k < lastTs || au.timestamp90k - lastTs > 90_000L * 10)
        if (w != null && (jumped || (au.isKeyframe && (paramsChanged || au.timestamp90k - segStartTs >= segmentMs * 90)))) {
            close()
            w = null
        }
        if (w == null) {
            if (!au.isKeyframe) return
            val file = store.newSegmentFile(cameraId, clock())
            w = try { Mp4Writer(file, s, p) } catch (e: IOException) { throw StorageException("Cannot create ${file.name}: ${e.message}", e) }
            writer = w
            segStartTs = au.timestamp90k
            paramsChanged = false
        }
        try {
            val data = au.toAvcc()
            w.write(data, au.timestamp90k, au.isKeyframe)
            bytesTotal += data.size
            framesTotal++
        } catch (e: IOException) {
            throw StorageException("Writing ${w.file.name} failed: ${e.message}", e)
        }
        lastTs = au.timestamp90k
    }

    /** Finishes the open segment, if any. Safe to call repeatedly. */
    fun close() {
        val w = writer ?: return
        writer = null
        lastTs = Long.MIN_VALUE
        try {
            w.close()
            if (w.sampleCount == 0) w.file.delete() else onClosed(w.file)
        } catch (e: IOException) {
            // The .idx sidecar stays, so Mp4Repair can finish this file later.
            throw StorageException("Closing ${w.file.name} failed: ${e.message}", e)
        }
    }
}
