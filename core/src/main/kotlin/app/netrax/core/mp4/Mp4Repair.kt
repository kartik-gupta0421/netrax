package app.netrax.core.mp4

import java.io.File
import java.io.RandomAccessFile

/**
 * Finishes MP4 segments that were being written when the app crashed or the phone lost power:
 * keeps every sample that is both in the sidecar index and fully on disk, appends a `moov`,
 * and deletes the index.
 */
object Mp4Repair {
    sealed class Result {
        data class Repaired(val file: File, val samples: Int) : Result()
        data class Deleted(val file: File, val reason: String) : Result()
    }

    /** Repairs every `*.mp4` under [dir] (recursively) that still has an `.idx` next to it. */
    fun repairAll(dir: File): List<Result> =
        dir.walkTopDown().filter { it.isFile && it.name.endsWith(".mp4.idx") }.map { idx ->
            repair(File(idx.parentFile, idx.name.removeSuffix(".idx")))
        }.toList()

    fun repair(mp4: File): Result {
        val idxFile = Mp4Writer.indexFileFor(mp4)
        if (!mp4.exists()) { idxFile.delete(); return Result.Deleted(mp4, "video file missing") }
        val index = Mp4Writer.readIndex(idxFile)
        if (index == null || index.samples.count == 0) {
            mp4.delete(); idxFile.delete()
            return Result.Deleted(mp4, "no frames were saved")
        }
        val t = index.samples
        val available = mp4.length() - Mp4Writer.HEADER_SIZE
        var keep = 0
        var bytes = 0L
        while (keep < t.count && bytes + t.size(keep) <= available) { bytes += t.size(keep); keep++ }
        // Drop a trailing partial GOP? No: P-frames after the last keyframe still decode.
        t.truncate(keep)
        if (keep == 0) { mp4.delete(); idxFile.delete(); return Result.Deleted(mp4, "no complete frames") }
        val info = app.netrax.core.h264.Sps.parse(index.sps)
        RandomAccessFile(mp4, "rw").use { f ->
            f.setLength(Mp4Writer.HEADER_SIZE + bytes) // cut any half-written frame
            f.seek(f.length())
            f.write(Mp4Writer.moov(t, index.sps, index.pps, info.width, info.height, Mp4Writer.HEADER_SIZE.toLong()))
            Mp4Writer.patchMdatSize(f, bytes)
            f.fd.sync()
        }
        idxFile.delete()
        return Result.Repaired(mp4, keep)
    }
}
