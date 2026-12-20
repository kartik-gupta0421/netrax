package app.netrax.hub

import android.content.Context
import android.os.Environment
import android.os.StatFs
import app.netrax.core.retention.StorageStats
import java.io.File

/** A place the hub can record to: internal storage or a memory card. */
data class StorageVolume(val dir: File, val removable: Boolean, val totalBytes: Long, val freeBytes: Long) {
    val label: String get() = if (removable) "Memory card" else "Phone storage"
}

/**
 * Finds recording storage. Uses the app's own folder on each volume (no storage permission
 * needed on any Android version). Note: Android deletes these folders if NETRAX is uninstalled.
 */
object StorageLocator {
    fun volumes(context: Context): List<StorageVolume> =
        context.getExternalFilesDirs(null).filterNotNull().filter {
            Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED
        }.map { dir ->
            val st = StatFs(dir.path)
            StorageVolume(dir, Environment.isExternalStorageRemovable(dir), st.totalBytes, st.availableBytes)
        }

    /** The chosen volume, else the memory card with the most space, else phone storage. */
    fun pick(context: Context, preferredPath: String?): StorageVolume? {
        val v = volumes(context)
        return v.firstOrNull { it.dir.path == preferredPath }
            ?: v.filter { it.removable }.maxByOrNull { it.totalBytes }
            ?: v.firstOrNull()
    }

    fun recordingsRoot(volume: StorageVolume) = File(volume.dir, "recordings")

    fun stats(dir: File): StorageStats? = runCatching {
        val st = StatFs(dir.path)
        StorageStats(st.totalBytes, st.availableBytes)
    }.getOrNull()
}
