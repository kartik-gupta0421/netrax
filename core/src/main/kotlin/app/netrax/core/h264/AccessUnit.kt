package app.netrax.core.h264

/**
 * One video frame: its NAL units (no start codes, no length prefixes), the RTP timestamp in
 * 90 kHz units extended past 32-bit wraparound, and whether it starts a GOP (contains an IDR slice).
 */
class AccessUnit(
    val nals: List<ByteArray>,
    val timestamp90k: Long,
    val isKeyframe: Boolean,
) {
    val size: Int get() = nals.sumOf { it.size }

    /** The frame as an MP4 sample: each NAL prefixed by its 4-byte big-endian length. */
    fun toAvcc(): ByteArray {
        val out = ByteArray(nals.sumOf { it.size + 4 })
        var p = 0
        for (n in nals) {
            out[p] = (n.size ushr 24).toByte(); out[p + 1] = (n.size ushr 16).toByte()
            out[p + 2] = (n.size ushr 8).toByte(); out[p + 3] = n.size.toByte()
            System.arraycopy(n, 0, out, p + 4, n.size)
            p += 4 + n.size
        }
        return out
    }

    companion object {
        const val NAL_SLICE = 1
        const val NAL_IDR = 5
        const val NAL_SEI = 6
        const val NAL_SPS = 7
        const val NAL_PPS = 8
        const val NAL_AUD = 9
        fun type(nal: ByteArray) = nal[0].toInt() and 0x1f
    }
}
