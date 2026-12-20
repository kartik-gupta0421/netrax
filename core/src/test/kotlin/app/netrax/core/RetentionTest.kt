package app.netrax.core

import app.netrax.core.record.Segment
import app.netrax.core.retention.CoverageCalculator
import app.netrax.core.retention.RetentionPolicy
import app.netrax.core.retention.RetentionSettings
import app.netrax.core.retention.StorageStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RetentionTest {
    private val day = 86_400_000L
    private val now = 100 * day
    private val gb = 1_000_000_000L

    private fun seg(cam: String, startDaysAgo: Double, size: Long = gb, starred: Boolean = false, inProgress: Boolean = false): Segment {
        val start = now - (startDaysAgo * day).toLong()
        return Segment(cam, File("$cam-$startDaysAgo.mp4"), start, start + 300_000, size, starred, inProgress)
    }

    @Test fun `deletes footage past the age limit even with plenty of space`() {
        val segs = listOf(seg("a", 20.0), seg("a", 15.0), seg("a", 13.0), seg("b", 16.0))
        val p = RetentionPolicy.plan(segs, StorageStats(256 * gb, 200 * gb), now, RetentionSettings(maxAgeDays = 14))
        assertEquals(setOf(20.0, 15.0, 16.0), p.deletions.map { it.file.name.substringAfter('-').removeSuffix(".mp4").toDouble() }.toSet())
        assertFalse(p.stillShort)
    }

    @Test fun `frees space oldest first across cameras until 8 percent is free`() {
        val segs = (1..10).map { seg(if (it % 2 == 0) "a" else "b", it.toDouble(), 5 * gb) }
        // 100 GB card, 2 GB free; target 8 GB free -> delete two oldest 5 GB segments.
        val p = RetentionPolicy.plan(segs, StorageStats(100 * gb, 2 * gb), now, RetentionSettings())
        assertEquals(listOf(10.0, 9.0), p.deletions.map { (now - it.startMs) / day.toDouble() })
        assertEquals(12 * gb, p.freeAfterBytes)
    }

    @Test fun `never deletes starred or in-progress segments and reports when stuck`() {
        val segs = listOf(seg("a", 30.0, starred = true), seg("a", 0.0, inProgress = true))
        val p = RetentionPolicy.plan(segs, StorageStats(100 * gb, 1 * gb), now, RetentionSettings())
        assertTrue(p.deletions.isEmpty())
        assertTrue(p.stillShort)
    }

    @Test fun `coverage finds gaps and estimates days of capacity`() {
        val s1 = Segment("a", File("1"), 0, 300_000, 1, false, false)
        val s2 = Segment("a", File("2"), 300_500, 600_000, 1, false, false) // 0.5 s: not a gap
        val s3 = Segment("a", File("3"), 660_000, 900_000, 1, false, false) // 60 s gap
        val c = CoverageCalculator.forCamera("a", listOf(s3, s1, s2))
        assertEquals(listOf(600_000L to 660_000L), c.gaps)
        // 28 GB/day, 256 GB card with 100 GB of recordings and 150 GB free.
        val days = CoverageCalculator.daysCapacity(100 * gb, StorageStats(256 * gb, 150 * gb), RetentionSettings(maxAgeDays = 30), 28 * gb)!!
        assertEquals((100 + 150 - 20.48) / 28, days, 0.01)
    }
}
