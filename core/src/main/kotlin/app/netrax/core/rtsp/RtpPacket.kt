package app.netrax.core.rtsp

/** A parsed RTP packet. [payload] is a view into the receive buffer: copy it before the buffer is reused. */
class RtpPacket(
    val payloadType: Int,
    val marker: Boolean,
    val sequence: Int,
    val timestamp: Long,
    val payload: ByteArray,
    val payloadOffset: Int,
    val payloadLength: Int,
) {
    companion object {
        fun parse(buf: ByteArray, off: Int, len: Int): RtpPacket? {
            if (len < 12) return null
            val b0 = buf[off].toInt() and 0xff
            if (b0 shr 6 != 2) return null
            val padding = b0 and 0x20 != 0
            val extension = b0 and 0x10 != 0
            val csrcCount = b0 and 0x0f
            val b1 = buf[off + 1].toInt() and 0xff
            val seq = ((buf[off + 2].toInt() and 0xff) shl 8) or (buf[off + 3].toInt() and 0xff)
            val ts = ((buf[off + 4].toLong() and 0xff) shl 24) or ((buf[off + 5].toLong() and 0xff) shl 16) or
                ((buf[off + 6].toLong() and 0xff) shl 8) or (buf[off + 7].toLong() and 0xff)
            var p = off + 12 + csrcCount * 4
            var end = off + len
            if (extension) {
                if (p + 4 > end) return null
                val extLen = ((buf[p + 2].toInt() and 0xff) shl 8) or (buf[p + 3].toInt() and 0xff)
                p += 4 + extLen * 4
            }
            if (padding && end > p) end -= buf[end - 1].toInt() and 0xff
            if (p > end) return null
            return RtpPacket(b1 and 0x7f, b1 and 0x80 != 0, seq, ts, buf, p, end - p)
        }
    }
}
