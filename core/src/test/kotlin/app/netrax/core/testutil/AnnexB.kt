package app.netrax.core.testutil

/** Test helper: splits an Annex-B H.264 stream into frames (lists of NALs), one slice per frame. */
object AnnexB {
    fun nals(data: ByteArray): List<ByteArray> {
        val starts = ArrayList<Pair<Int, Int>>() // (start of code, start of NAL)
        var i = 0
        while (i + 3 <= data.size) {
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0) {
                if (data[i + 2].toInt() == 1) { starts.add(i to i + 3); i += 3; continue }
                if (i + 4 <= data.size && data[i + 2].toInt() == 0 && data[i + 3].toInt() == 1) { starts.add(i to i + 4); i += 4; continue }
            }
            i++
        }
        return starts.mapIndexed { k, (_, nalStart) ->
            val end = if (k + 1 < starts.size) starts[k + 1].first else data.size
            data.copyOfRange(nalStart, end)
        }
    }

    /** Groups NALs into frames: parameter sets and SEI travel with the next slice. */
    fun frames(data: ByteArray): List<List<ByteArray>> {
        val out = ArrayList<List<ByteArray>>()
        var cur = ArrayList<ByteArray>()
        for (n in nals(data)) {
            val t = n[0].toInt() and 0x1f
            if (t == 9) continue
            cur.add(n)
            if (t == 1 || t == 5) { out.add(cur); cur = ArrayList() }
        }
        return out
    }

    fun resource(name: String): ByteArray =
        AnnexB::class.java.classLoader.getResourceAsStream(name)!!.readBytes()
}
