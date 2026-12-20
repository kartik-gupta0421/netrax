package app.netrax.core.mp4

import app.netrax.core.h264.Sps
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * Writes H.264 video into a standard MP4 file without re-encoding.
 *
 * Layout is `ftyp`, `mdat`, then `moov` written at [close]. So that a crash or power cut does not
 * lose the segment, every sample's timestamp, size and keyframe flag also goes to a small sidecar
 * index (`.idx`) as it is written. [Mp4Repair] uses that index to finish any file left without a
 * `moov`. The index is deleted once the file is closed cleanly.
 *
 * Timestamps are in 90 kHz units (RTP clock). Not thread-safe.
 */
class Mp4Writer(
    val file: File,
    private val sps: ByteArray,
    private val pps: ByteArray,
    private val syncEveryMs: Long = 30_000,
) {
    private val info = Sps.parse(sps)
    private val raf = FileOutputStream(file)
    private val out = BufferedOutputStream(raf, 256 * 1024)
    private val idxFile = indexFileFor(file)
    private val idxRaw = FileOutputStream(idxFile)
    private val idx = DataOutputStream(BufferedOutputStream(idxRaw, 16 * 1024))
    private val samples = SampleTable()
    private var dataBytes = 0L
    private var lastFlushNs = System.nanoTime()
    private var lastSyncNs = System.nanoTime()
    private var closed = false

    val width get() = info.width
    val height get() = info.height
    val sampleCount get() = samples.count
    val bytesWritten get() = HEADER_SIZE + dataBytes
    /** Duration so far in 90 kHz units (first to last sample). */
    val duration90k get() = samples.span()

    init {
        out.write(ftyp())
        writeMdatHeader(out, 0)
        writeIndexHeader(idx, sps, pps)
        idx.flush()
    }

    /** Appends one frame. [avcc] is the sample in length-prefixed form. */
    fun write(avcc: ByteArray, timestamp90k: Long, keyframe: Boolean) {
        check(!closed) { "closed" }
        out.write(avcc)
        dataBytes += avcc.size
        samples.add(timestamp90k, avcc.size, keyframe)
        idx.writeLong(timestamp90k)
        idx.writeInt(avcc.size)
        idx.writeByte(if (keyframe) 1 else 0)
        val now = System.nanoTime()
        if (now - lastFlushNs > 1_000_000_000L) {
            lastFlushNs = now
            out.flush() // data before index, so the index never points past real data
            idx.flush()
            if (now - lastSyncNs > syncEveryMs * 1_000_000L) {
                lastSyncNs = now
                raf.fd.sync()
                idxRaw.fd.sync()
            }
        }
    }

    /** Writes the `moov`, patches the `mdat` size and deletes the index. */
    fun close() {
        if (closed) return
        closed = true
        try {
            out.write(moov(samples, sps, pps, info.width, info.height, HEADER_SIZE.toLong()))
            out.flush()
            raf.fd.sync()
        } finally {
            out.close()
            idx.close()
        }
        RandomAccessFile(file, "rw").use { patchMdatSize(it, dataBytes) }
        idxFile.delete()
    }

    /** Closes the files without writing a `moov` (for tests that simulate a crash). */
    internal fun abandon() {
        closed = true
        out.flush(); idx.flush()
        out.close(); idx.close()
    }

    companion object {
        private const val FTYP_SIZE = 32
        private const val MDAT_HEADER = 16
        const val HEADER_SIZE = FTYP_SIZE + MDAT_HEADER
        private const val IDX_MAGIC = 0x4e545831 // "NTX1"

        fun indexFileFor(mp4: File) = File(mp4.parentFile, mp4.name + ".idx")

        internal fun ftyp(): ByteArray = box("ftyp") {
            it.write("isom".toByteArray()); it.writeInt(512)
            for (b in listOf("isom", "iso2", "avc1", "mp41")) it.write(b.toByteArray())
        }.also { check(it.size == FTYP_SIZE) }

        internal fun writeMdatHeader(o: java.io.OutputStream, dataSize: Long) {
            val d = DataOutputStream(o)
            d.writeInt(1); d.write("mdat".toByteArray()); d.writeLong(MDAT_HEADER + dataSize)
        }

        internal fun patchMdatSize(f: RandomAccessFile, dataSize: Long) {
            f.seek(FTYP_SIZE + 8L)
            f.writeLong(MDAT_HEADER + dataSize)
        }

        internal fun writeIndexHeader(d: DataOutputStream, sps: ByteArray, pps: ByteArray) {
            d.writeInt(IDX_MAGIC)
            d.writeShort(sps.size); d.write(sps)
            d.writeShort(pps.size); d.write(pps)
        }

        internal class Index(val sps: ByteArray, val pps: ByteArray, val samples: SampleTable)

        /** Reads a sidecar index; stops quietly at a torn final record. */
        internal fun readIndex(f: File): Index? {
            DataInputStream(FileInputStream(f).buffered()).use { d ->
                try {
                    if (d.readInt() != IDX_MAGIC) return null
                    val sps = ByteArray(d.readUnsignedShort()).also { d.readFully(it) }
                    val pps = ByteArray(d.readUnsignedShort()).also { d.readFully(it) }
                    val t = SampleTable()
                    while (true) {
                        val ts = try { d.readLong() } catch (_: EOFException) { break }
                        val size = try { d.readInt() } catch (_: EOFException) { break }
                        val key = try { d.readByte().toInt() == 1 } catch (_: EOFException) { break }
                        t.add(ts, size, key)
                    }
                    return Index(sps, pps, t)
                } catch (_: EOFException) {
                    return null
                }
            }
        }

        // ---- box building ----

        internal fun box(type: String, body: (DataOutputStream) -> Unit): ByteArray {
            val bos = ByteArrayOutputStream()
            val d = DataOutputStream(bos)
            body(d)
            d.flush()
            val content = bos.toByteArray()
            val outer = ByteArrayOutputStream(content.size + 8)
            val od = DataOutputStream(outer)
            od.writeInt(content.size + 8)
            od.write(type.toByteArray(Charsets.ISO_8859_1))
            od.write(content)
            return outer.toByteArray()
        }

        private fun fullBox(type: String, version: Int, flags: Int, body: (DataOutputStream) -> Unit) = box(type) {
            it.writeInt((version shl 24) or flags)
            body(it)
        }

        internal fun moov(t: SampleTable, sps: ByteArray, pps: ByteArray, width: Int, height: Int, dataStart: Long): ByteArray {
            val timescale = 90_000
            val deltas = t.deltas()
            val mediaDuration = deltas.sumOf { it.toLong() }
            val movieDuration = mediaDuration * 1000 / timescale
            return box("moov") { m ->
                m.write(fullBox("mvhd", 1, 0) {
                    it.writeLong(0); it.writeLong(0); it.writeInt(1000); it.writeLong(movieDuration)
                    it.writeInt(0x00010000); it.writeShort(0x0100); it.writeShort(0); it.writeLong(0)
                    writeMatrix(it); repeat(6) { _ -> it.writeInt(0) }; it.writeInt(2)
                })
                m.write(box("trak") { tr ->
                    tr.write(fullBox("tkhd", 1, 3) {
                        it.writeLong(0); it.writeLong(0); it.writeInt(1); it.writeInt(0); it.writeLong(movieDuration)
                        it.writeLong(0); it.writeShort(0); it.writeShort(0); it.writeShort(0); it.writeShort(0)
                        writeMatrix(it); it.writeInt(width shl 16); it.writeInt(height shl 16)
                    })
                    tr.write(box("mdia") { md ->
                        md.write(fullBox("mdhd", 1, 0) {
                            it.writeLong(0); it.writeLong(0); it.writeInt(timescale); it.writeLong(mediaDuration)
                            it.writeShort(0x55c4); it.writeShort(0) // language "und"
                        })
                        md.write(fullBox("hdlr", 0, 0) {
                            it.writeInt(0); it.write("vide".toByteArray()); repeat(3) { _ -> it.writeInt(0) }
                            it.write("NETRAX video\u0000".toByteArray())
                        })
                        md.write(box("minf") { mi ->
                            mi.write(fullBox("vmhd", 0, 1) { it.writeLong(0) })
                            mi.write(box("dinf") { di ->
                                di.write(fullBox("dref", 0, 0) { it.writeInt(1); it.write(fullBox("url ", 0, 1) {}) })
                            })
                            mi.write(box("stbl") { st ->
                                st.write(stsd(sps, pps, width, height))
                                st.write(fullBox("stts", 0, 0) { b ->
                                    val runs = runLength(deltas)
                                    b.writeInt(runs.size)
                                    for ((count, delta) in runs) { b.writeInt(count); b.writeInt(delta) }
                                })
                                val keys = (0 until t.count).filter { t.key(it) }
                                if (keys.size < t.count) st.write(fullBox("stss", 0, 0) { b ->
                                    b.writeInt(keys.size); for (k in keys) b.writeInt(k + 1)
                                })
                                st.write(fullBox("stsz", 0, 0) { b ->
                                    b.writeInt(0); b.writeInt(t.count); for (i in 0 until t.count) b.writeInt(t.size(i))
                                })
                                st.write(fullBox("stsc", 0, 0) { b -> b.writeInt(1); b.writeInt(1); b.writeInt(t.count.coerceAtLeast(1)); b.writeInt(1) })
                                st.write(fullBox("co64", 0, 0) { b -> b.writeInt(1); b.writeLong(dataStart) })
                            })
                        })
                    })
                })
            }
        }

        private fun stsd(sps: ByteArray, pps: ByteArray, width: Int, height: Int) = fullBox("stsd", 0, 0) { sd ->
            sd.writeInt(1)
            sd.write(box("avc1") { a ->
                repeat(6) { _ -> a.writeByte(0) }; a.writeShort(1)
                repeat(4) { _ -> a.writeInt(0) }
                a.writeShort(width); a.writeShort(height)
                a.writeInt(0x00480000); a.writeInt(0x00480000); a.writeInt(0); a.writeShort(1)
                val name = "NETRAX".toByteArray()
                a.writeByte(name.size); a.write(name); repeat(31 - name.size) { _ -> a.writeByte(0) }
                a.writeShort(0x0018); a.writeShort(-1)
                a.write(box("avcC") { c ->
                    c.writeByte(1); c.writeByte(sps[1].toInt()); c.writeByte(sps[2].toInt()); c.writeByte(sps[3].toInt())
                    c.writeByte(0xff); c.writeByte(0xe1); c.writeShort(sps.size); c.write(sps)
                    c.writeByte(1); c.writeShort(pps.size); c.write(pps)
                })
            })
        }

        private fun writeMatrix(d: DataOutputStream) {
            for (v in intArrayOf(0x00010000, 0, 0, 0, 0x00010000, 0, 0, 0, 0x40000000)) d.writeInt(v)
        }

        private fun runLength(d: IntArray): List<Pair<Int, Int>> {
            val out = ArrayList<Pair<Int, Int>>()
            var i = 0
            while (i < d.size) {
                var j = i
                while (j < d.size && d[j] == d[i]) j++
                out.add((j - i) to d[i]); i = j
            }
            return out
        }
    }
}

/** Compact growable table of samples: timestamp, size, keyframe. */
class SampleTable {
    private var ts = LongArray(1024)
    private var sizes = IntArray(1024)
    private var keys = BooleanArray(1024)
    var count = 0
        private set

    fun add(t: Long, size: Int, key: Boolean) {
        if (count == ts.size) {
            ts = ts.copyOf(count * 2); sizes = sizes.copyOf(count * 2); keys = keys.copyOf(count * 2)
        }
        ts[count] = t; sizes[count] = size; keys[count] = key; count++
    }

    fun size(i: Int) = sizes[i]
    fun key(i: Int) = keys[i]
    fun timestamp(i: Int) = ts[i]
    fun totalBytes(): Long { var s = 0L; for (i in 0 until count) s += sizes[i]; return s }
    fun span(): Long = if (count < 2) 0 else ts[count - 1] - ts[0]

    /** Truncates to the first [n] samples. */
    fun truncate(n: Int) { count = n.coerceIn(0, count) }

    /** Per-sample durations; non-increasing timestamps get 1 tick, the last sample repeats the previous duration. */
    fun deltas(): IntArray {
        val d = IntArray(count)
        for (i in 0 until count - 1) d[i] = (ts[i + 1] - ts[i]).coerceIn(1, 90_000L * 10).toInt()
        if (count > 0) d[count - 1] = if (count > 1) d[count - 2] else 3600
        return d
    }
}
