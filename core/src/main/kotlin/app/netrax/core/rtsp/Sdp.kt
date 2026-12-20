package app.netrax.core.rtsp

import java.util.Base64

/** The parts of an SDP description NETRAX needs: the H.264 video track. */
data class SdpVideoTrack(
    val payloadType: Int,
    val codec: String,
    val clockRate: Int,
    /** Raw `a=control` value; resolve it against the content base with [RtspUrl.resolveControl]. */
    val control: String?,
    /** SPS and PPS from `sprop-parameter-sets`, without start codes. Null when the camera only sends them in-band. */
    val sps: ByteArray?,
    val pps: ByteArray?,
)

object Sdp {
    /** Returns the first video track in [sdp], or null if there is none. */
    fun parseVideoTrack(sdp: String): SdpVideoTrack? {
        var inVideo = false
        var pt = -1
        var codec = ""
        var clock = 90000
        var control: String? = null
        var sps: ByteArray? = null
        var pps: ByteArray? = null
        var found = false
        for (raw in sdp.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("m=")) {
                if (found) break
                inVideo = line.startsWith("m=video")
                if (inVideo) {
                    found = true
                    pt = line.split(' ').getOrNull(3)?.toIntOrNull() ?: -1
                }
                continue
            }
            if (!inVideo) continue
            when {
                line.startsWith("a=rtpmap:") -> {
                    val (p, rest) = line.removePrefix("a=rtpmap:").split(' ', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                    if (p.toIntOrNull() == pt || pt == -1) {
                        val parts = rest.split('/')
                        codec = parts[0].uppercase()
                        clock = parts.getOrNull(1)?.toIntOrNull() ?: 90000
                    }
                }
                line.startsWith("a=fmtp:") -> {
                    val params = line.substringAfter(' ', "").split(';').map { it.trim() }
                    for (param in params) {
                        val key = param.substringBefore('=').trim().lowercase()
                        val value = param.substringAfter('=', "").trim()
                        if (key == "sprop-parameter-sets") {
                            val sets = value.split(',').mapNotNull { decode(it) }
                            sps = sets.firstOrNull { (it[0].toInt() and 0x1f) == 7 }
                            pps = sets.firstOrNull { (it[0].toInt() and 0x1f) == 8 }
                        }
                    }
                }
                line.startsWith("a=control:") -> control = line.removePrefix("a=control:").trim()
            }
        }
        if (!found) return null
        return SdpVideoTrack(pt, codec, clock, control, sps, pps)
    }

    private fun decode(b64: String): ByteArray? = try {
        Base64.getDecoder().decode(b64.trim()).takeIf { it.isNotEmpty() }
    } catch (_: IllegalArgumentException) {
        null
    }
}
