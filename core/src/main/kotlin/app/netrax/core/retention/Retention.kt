package app.netrax.core.retention

import app.netrax.core.record.Segment

data class RetentionSettings(
    /** Continuous footage older than this is deleted even if space remains. */
    val maxAgeDays: Int = 14,
    /** Keep at least this share of the card free. */
    val minFreeFraction: Double = 0.08,
)

data class StorageStats(val totalBytes: Long, val freeBytes: Long) {
    val usedFraction: Double get() = if (totalBytes <= 0) 0.0 else 1.0 - freeBytes.toDouble() / totalBytes
}

data class RetentionPlan(
    val deletions: List<Segment>,
    val freeAfterBytes: Long,
    /** True when even after deleting everything allowed, free space is still under the target. */
    val stillShort: Boolean,
)

/**
 * Decides which recordings to delete. Pure: no file access, so it is easy to test.
 *
 * Rules from the plan: never touch a segment that is being written or is starred; delete footage
 * past the age limit; then delete the oldest footage (across all cameras) until the free-space
 * target is met.
 */
object RetentionPolicy {
    fun plan(segments: List<Segment>, storage: StorageStats, nowMs: Long, settings: RetentionSettings): RetentionPlan {
        val deletable = segments.filter { !it.inProgress && !it.starred }.sortedBy { it.startMs }
        val cutoff = nowMs - settings.maxAgeDays * 86_400_000L
        val out = ArrayList<Segment>()
        var free = storage.freeBytes
        val target = (storage.totalBytes * settings.minFreeFraction).toLong()
        for (s in deletable) {
            val tooOld = s.endMs < cutoff
            val needSpace = free < target
            if (!tooOld && !needSpace) break // sorted oldest first: nothing later qualifies
            out.add(s)
            free += s.sizeBytes
        }
        return RetentionPlan(out, free, free < target)
    }
}

/** How much footage a camera has, and the gaps in it, for the coverage bar. */
data class Coverage(
    val cameraId: String,
    val oldestMs: Long?,
    val newestMs: Long?,
    val totalBytes: Long,
    /** Gaps longer than the threshold, as (start, end) pairs, newest last. */
    val gaps: List<Pair<Long, Long>>,
) {
    val daysCovered: Double get() = if (oldestMs == null || newestMs == null) 0.0 else (newestMs - oldestMs) / 86_400_000.0
}

object CoverageCalculator {
    fun forCamera(cameraId: String, segments: List<Segment>, gapThresholdMs: Long = 15_000): Coverage {
        val s = segments.filter { it.cameraId == cameraId }.sortedBy { it.startMs }
        val gaps = ArrayList<Pair<Long, Long>>()
        for (i in 1 until s.size) {
            val prevEnd = s[i - 1].endMs
            if (s[i].startMs - prevEnd > gapThresholdMs) gaps.add(prevEnd to s[i].startMs)
        }
        return Coverage(cameraId, s.firstOrNull()?.startMs, s.lastOrNull()?.endMs, s.sumOf { it.sizeBytes }, gaps)
    }

    /**
     * Estimated days of footage the storage can hold at the current recording rate:
     * (space used by recordings + free space above the reserve) / bytes recorded per day.
     */
    fun daysCapacity(recordingBytes: Long, storage: StorageStats, settings: RetentionSettings, bytesPerDay: Long): Double? {
        if (bytesPerDay <= 0) return null
        val reserve = (storage.totalBytes * settings.minFreeFraction).toLong()
        val usable = recordingBytes + (storage.freeBytes - reserve).coerceAtLeast(0)
        return minOf(usable.toDouble() / bytesPerDay, settings.maxAgeDays.toDouble())
    }
}
