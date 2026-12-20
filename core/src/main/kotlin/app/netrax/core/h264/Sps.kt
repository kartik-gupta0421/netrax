package app.netrax.core.h264

/** The few SPS fields the MP4 writer needs. */
data class SpsInfo(val width: Int, val height: Int, val profileIdc: Int, val constraints: Int, val levelIdc: Int)

object Sps {
    fun parse(sps: ByteArray): SpsInfo {
        val rbsp = unescape(sps, 1)
        val r = BitReader(rbsp)
        val profile = r.bits(8)
        val constraints = r.bits(8)
        val level = r.bits(8)
        r.ue() // seq_parameter_set_id
        var chromaFormat = 1
        var separateColourPlane = 0
        if (profile in intArrayOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)) {
            chromaFormat = r.ue()
            if (chromaFormat == 3) separateColourPlane = r.bit()
            r.ue(); r.ue() // bit depths
            r.bit() // qpprime_y_zero_transform_bypass
            if (r.bit() == 1) { // seq_scaling_matrix_present
                val count = if (chromaFormat != 3) 8 else 12
                for (i in 0 until count) if (r.bit() == 1) skipScalingList(r, if (i < 6) 16 else 64)
            }
        }
        r.ue() // log2_max_frame_num_minus4
        when (r.ue()) { // pic_order_cnt_type
            0 -> r.ue()
            1 -> {
                r.bit(); r.se(); r.se()
                repeat(r.ue()) { r.se() }
            }
        }
        r.ue() // max_num_ref_frames
        r.bit() // gaps_in_frame_num_value_allowed
        val widthMbs = r.ue() + 1
        val heightMapUnits = r.ue() + 1
        val frameMbsOnly = r.bit()
        if (frameMbsOnly == 0) r.bit()
        r.bit() // direct_8x8_inference
        var cropL = 0; var cropR = 0; var cropT = 0; var cropB = 0
        if (r.bit() == 1) { cropL = r.ue(); cropR = r.ue(); cropT = r.ue(); cropB = r.ue() }
        val chromaArrayType = if (separateColourPlane == 1) 0 else chromaFormat
        val cropUnitX = if (chromaArrayType == 0) 1 else if (chromaFormat == 3) 1 else 2
        val cropUnitY = (if (chromaArrayType == 0) 1 else if (chromaFormat == 1) 2 else 1) * (2 - frameMbsOnly)
        val width = widthMbs * 16 - (cropL + cropR) * cropUnitX
        val height = (2 - frameMbsOnly) * heightMapUnits * 16 - (cropT + cropB) * cropUnitY
        return SpsInfo(width, height, profile, constraints, level)
    }

    private fun skipScalingList(r: BitReader, size: Int) {
        var last = 8; var next = 8
        for (j in 0 until size) {
            if (next != 0) next = (last + r.se() + 256) % 256
            last = if (next == 0) last else next
        }
    }

    /** Removes emulation-prevention bytes (00 00 03). */
    fun unescape(data: ByteArray, from: Int): ByteArray {
        val out = ByteArray(data.size)
        var n = 0
        var zeros = 0
        for (i in from until data.size) {
            val b = data[i].toInt() and 0xff
            if (zeros >= 2 && b == 3) { zeros = 0; continue }
            out[n++] = b.toByte()
            zeros = if (b == 0) zeros + 1 else 0
        }
        return out.copyOf(n)
    }

    private class BitReader(private val d: ByteArray) {
        private var pos = 0
        fun bit(): Int {
            val byte = pos ushr 3
            if (byte >= d.size) throw IllegalArgumentException("SPS too short")
            val v = (d[byte].toInt() ushr (7 - (pos and 7))) and 1
            pos++
            return v
        }
        fun bits(n: Int): Int { var v = 0; repeat(n) { v = (v shl 1) or bit() }; return v }
        fun ue(): Int {
            var zeros = 0
            while (bit() == 0) { zeros++; if (zeros > 31) throw IllegalArgumentException("Bad exp-Golomb") }
            return ((1L shl zeros) - 1 + bits(zeros)).toInt()
        }
        fun se(): Int { val k = ue(); return if (k and 1 == 1) (k + 1) / 2 else -(k / 2) }
    }
}
