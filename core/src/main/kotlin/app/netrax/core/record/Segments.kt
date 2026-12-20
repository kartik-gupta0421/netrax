package app.netrax.core.record

import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One recorded file on disk. Times are epoch milliseconds. */
data class Segment(
    val cameraId: String,
    val file: File,
    val startMs: Long,
    val endMs: Long,
    val sizeBytes: Long,
    val starred: Boolean,
    /** Still being written (or left by a crash and not yet repaired). Never deleted by retention. */
    val inProgress: Boolean,
) {
    val durationMs get() = (endMs - startMs).coerceAtLeast(0)
}

/**
 * Where recordings live: `<root>/<cameraId>/<yyyy-MM-dd>/<yyyyMMdd-HHmmss>.mp4`, local time.
 * A starred segment has an empty `<name>.mp4.star` file next to it.
 */
class SegmentStore(val root: File, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val dayFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val nameFmt = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")

    fun cameraDir(cameraId: String) = File(root, cameraId)

    fun newSegmentFile(cameraId: String, startMs: Long): File {
        val t = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(startMs), zone)
        val dir = File(cameraDir(cameraId), dayFmt.format(t))
        if (!dir.isDirectory && !dir.mkdirs()) throw StorageException("Cannot create folder $dir")
        var f = File(dir, nameFmt.format(t) + ".mp4")
        var n = 1
        while (f.exists()) f = File(dir, nameFmt.format(t) + "-${n++}.mp4")
        return f
    }

    fun parseStart(file: File): Long? = try {
        val stem = file.name.removeSuffix(".mp4").take(15)
        LocalDateTime.parse(stem, nameFmt).atZone(zone).toInstant().toEpochMilli()
    } catch (_: Exception) {
        null
    }

    fun cameraIds(): List<String> = root.listFiles()?.filter { it.isDirectory }?.map { it.name }?.sorted() ?: emptyList()

    /** All segments of one camera, oldest first. */
    fun list(cameraId: String): List<Segment> {
        val days = cameraDir(cameraId).listFiles()?.filter { it.isDirectory }?.sortedBy { it.name } ?: return emptyList()
        val out = ArrayList<Segment>()
        for (day in days) {
            val files = day.listFiles()?.filter { it.isFile && it.name.endsWith(".mp4") } ?: continue
            for (f in files) {
                val start = parseStart(f) ?: continue
                out.add(
                    Segment(
                        cameraId, f, start, maxOf(start, f.lastModified()), f.length(),
                        starred = File(day, f.name + ".star").exists(),
                        inProgress = File(day, f.name + ".idx").exists(),
                    )
                )
            }
        }
        out.sortBy { it.startMs }
        return out
    }

    fun listAll(): List<Segment> = cameraIds().flatMap { list(it) }.sortedBy { it.startMs }

    fun setStarred(segment: Segment, starred: Boolean) {
        val star = File(segment.file.parentFile, segment.file.name + ".star")
        if (starred) star.createNewFile() else star.delete()
    }

    /** Deletes a segment and its sidecars, then its day folder if now empty. */
    fun delete(segment: Segment): Boolean {
        val ok = segment.file.delete() || !segment.file.exists()
        File(segment.file.parentFile, segment.file.name + ".star").delete()
        val day = segment.file.parentFile
        if (day.listFiles()?.isEmpty() == true) day.delete()
        return ok
    }
}

class StorageException(message: String, cause: Throwable? = null) : java.io.IOException(message, cause)
