package app.netrax.core

import app.netrax.core.h264.AccessUnit
import app.netrax.core.mp4.Mp4Repair
import app.netrax.core.mp4.Mp4Writer
import app.netrax.core.testutil.AnnexB
import app.netrax.core.testutil.Ffprobe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.RandomAccessFile

class Mp4WriterTest {
    @get:Rule val tmp = TemporaryFolder()

    private val frames = AnnexB.frames(AnnexB.resource("test360p15.h264"))
    private val sps = frames.flatten().first { (it[0].toInt() and 0x1f) == 7 }
    private val pps = frames.flatten().first { (it[0].toInt() and 0x1f) == 8 }

    private fun aus() = frames.mapIndexed { i, nals ->
        val slices = nals.filter { (it[0].toInt() and 0x1f) in 1..5 }
        AccessUnit(slices, 1_000_000L + i * 6000L, slices.any { (it[0].toInt() and 0x1f) == 5 })
    }

    @Test fun `writes a playable mp4 with the right frame count and duration`() {
        assumeTrue(Ffprobe.available)
        val f = tmp.newFile("a.mp4")
        val w = Mp4Writer(f, sps, pps)
        val list = aus()
        for (au in list) w.write(au.toAvcc(), au.timestamp90k, au.isKeyframe)
        w.close()
        assertFalse(Mp4Writer.indexFileFor(f).exists())
        assertEquals("", Ffprobe.decodeErrors(f))
        assertEquals(list.size, Ffprobe.frameCount(f))
        assertEquals(12.0, Ffprobe.durationSec(f), 0.2)
    }

    @Test fun `repairs a segment left open by a crash, including a torn last frame`() {
        assumeTrue(Ffprobe.available)
        val f = tmp.newFile("crash.mp4")
        val w = Mp4Writer(f, sps, pps)
        val list = aus().take(100)
        for (au in list) w.write(au.toAvcc(), au.timestamp90k, au.isKeyframe)
        w.abandon()
        // Simulate power loss mid-write: the last frame is only half on disk.
        RandomAccessFile(f, "rw").use { it.setLength(it.length() - list.last().toAvcc().size / 2) }
        assertTrue(Mp4Writer.indexFileFor(f).exists())

        val results = Mp4Repair.repairAll(tmp.root)
        assertEquals(1, results.size)
        val r = results.single() as Mp4Repair.Result.Repaired
        assertEquals(99, r.samples)
        assertFalse(Mp4Writer.indexFileFor(f).exists())
        assertEquals("", Ffprobe.decodeErrors(f))
        assertEquals(99, Ffprobe.frameCount(f))
    }

    @Test fun `a crash before any frame leaves nothing behind`() {
        val f = tmp.newFile("empty.mp4")
        Mp4Writer(f, sps, pps).abandon()
        val r = Mp4Repair.repair(f)
        assertTrue(r is Mp4Repair.Result.Deleted)
        assertFalse(f.exists())
    }
}
