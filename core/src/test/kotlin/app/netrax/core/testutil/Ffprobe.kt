package app.netrax.core.testutil

import java.io.File
import java.util.concurrent.TimeUnit

/** Runs ffmpeg/ffprobe when installed; tests that need them are skipped otherwise. */
object Ffprobe {
    val available: Boolean by lazy { runCatching { run("ffprobe", "-version").first == 0 }.getOrDefault(false) }

    fun run(vararg cmd: String): Pair<Int, String> {
        val p = ProcessBuilder(*cmd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(60, TimeUnit.SECONDS)
        return p.exitValue() to out
    }

    /** Number of video frames ffprobe counts by decoding. */
    fun frameCount(f: File): Int = run(
        "ffprobe", "-v", "error", "-count_frames", "-select_streams", "v:0",
        "-show_entries", "stream=nb_read_frames", "-of", "csv=p=0", f.absolutePath,
    ).second.trim().lines().last().trim().toInt()

    fun durationSec(f: File): Double = run(
        "ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", f.absolutePath,
    ).second.trim().toDouble()

    /** Decodes the whole file; returns ffmpeg's error output (empty when clean). */
    fun decodeErrors(f: File): String = run("ffmpeg", "-v", "error", "-i", f.absolutePath, "-f", "null", "-").second.trim()
}
