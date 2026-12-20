package app.netrax.core.h264

import app.netrax.core.rtsp.RtpPacket
import java.io.ByteArrayOutputStream

/**
 * Turns H.264 RTP packets (RFC 6184: single NAL, STAP-A, FU-A) into [AccessUnit]s.
 *
 * SPS and PPS are taken out of the stream and kept in [sps]/[pps]; AUD and SEI are dropped.
 * When a packet is lost, the frame it belonged to is dropped, and so is everything after it
 * until the next keyframe, so the recording never contains a frame that references garbage.
 */
class H264Depacketizer(
    var sps: ByteArray? = null,
    var pps: ByteArray? = null,
    private val onParameterSetsChanged: (ByteArray, ByteArray) -> Unit = { _, _ -> },
) {
    private var lastSeq = -1
    private var currentTs = -1L
    private val nals = ArrayList<ByteArray>()
    private var frameBroken = false
    private var waitForKeyframe = false
    private var fu: ByteArrayOutputStream? = null

    // 32-bit RTP timestamp extension.
    private var tsHigh = 0L
    private var lastRawTs = -1L

    var lostPackets = 0L
        private set

    /** Feeds one packet; returns any frames it completed (zero, one, or rarely two). */
    fun push(pkt: RtpPacket): List<AccessUnit> {
        val out = ArrayList<AccessUnit>(1)
        if (lastSeq >= 0) {
            val expected = (lastSeq + 1) and 0xffff
            if (pkt.sequence != expected) {
                val gap = (pkt.sequence - expected) and 0xffff
                if (gap > 0x8000) return out // late or duplicate packet; ignore it
                lostPackets += gap
                frameBroken = true
                waitForKeyframe = true
                fu = null
            }
        }
        lastSeq = pkt.sequence

        val ts = extend(pkt.timestamp)
        if (currentTs >= 0 && ts != currentTs) flush(out)
        currentTs = ts

        val buf = pkt.payload
        val off = pkt.payloadOffset
        val len = pkt.payloadLength
        if (len < 1) return out
        when (val type = buf[off].toInt() and 0x1f) {
            in 1..23 -> addNal(buf.copyOfRange(off, off + len))
            24 -> { // STAP-A
                var p = off + 1
                val end = off + len
                while (p + 2 <= end) {
                    val size = ((buf[p].toInt() and 0xff) shl 8) or (buf[p + 1].toInt() and 0xff)
                    p += 2
                    if (size == 0 || p + size > end) { frameBroken = true; break }
                    addNal(buf.copyOfRange(p, p + size))
                    p += size
                }
            }
            28 -> { // FU-A
                if (len < 2) return out
                val indicator = buf[off].toInt() and 0xff
                val header = buf[off + 1].toInt() and 0xff
                val start = header and 0x80 != 0
                val end = header and 0x40 != 0
                if (start) {
                    fu = ByteArrayOutputStream(len * 8).also {
                        it.write((indicator and 0xe0) or (header and 0x1f))
                        it.write(buf, off + 2, len - 2)
                    }
                } else {
                    val f = fu
                    if (f == null) {
                        frameBroken = true
                    } else {
                        f.write(buf, off + 2, len - 2)
                        if (end) { addNal(f.toByteArray()); fu = null }
                    }
                }
            }
            else -> { /* STAP-B, MTAP, FU-B: not used by IP cameras */ if (type == 0) frameBroken = true }
        }
        if (pkt.marker) flush(out)
        return out
    }

    private fun addNal(nal: ByteArray) {
        if (nal.isEmpty()) return
        when (AccessUnit.type(nal)) {
            AccessUnit.NAL_SPS -> {
                if (sps == null || !sps.contentEquals(nal)) { sps = nal; notifyParams() }
            }
            AccessUnit.NAL_PPS -> {
                if (pps == null || !pps.contentEquals(nal)) { pps = nal; notifyParams() }
            }
            AccessUnit.NAL_AUD, AccessUnit.NAL_SEI -> Unit
            else -> nals.add(nal)
        }
    }

    private fun notifyParams() {
        val s = sps; val p = pps
        if (s != null && p != null) onParameterSetsChanged(s, p)
    }

    private fun flush(out: MutableList<AccessUnit>) {
        if (nals.isNotEmpty()) {
            val key = nals.any { AccessUnit.type(it) == AccessUnit.NAL_IDR }
            if (frameBroken) {
                // Drop this frame. Following frames reference it, so wait for a keyframe.
                waitForKeyframe = true
            } else if (!waitForKeyframe || key) {
                waitForKeyframe = false
                out.add(AccessUnit(ArrayList(nals), currentTs, key))
            }
        }
        nals.clear()
        frameBroken = false
        fu = null
    }

    private fun extend(raw: Long): Long {
        if (lastRawTs >= 0) {
            if (raw < lastRawTs && lastRawTs - raw > 0x80000000L) tsHigh += 0x100000000L
            else if (raw > lastRawTs && raw - lastRawTs > 0x80000000L) return tsHigh - 0x100000000L + raw // late packet before wrap
        }
        lastRawTs = raw
        return tsHigh + raw
    }
}
