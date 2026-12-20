package app.netrax.hub

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock
import app.netrax.core.health.HealthSample
import java.io.File

object HealthReader {
    fun read(context: Context, recordingsDir: File?): HealthSample {
        val b = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val temp = (b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
        val status = b?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val stats = recordingsDir?.let { StorageLocator.stats(it) }
        val available = recordingsDir != null && stats != null && (recordingsDir.isDirectory || recordingsDir.mkdirs()) && recordingsDir.canWrite()
        return HealthSample(
            timeMs = System.currentTimeMillis(),
            batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else -1,
            batteryTempC = temp,
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL,
            pluggedIn = plugged,
            storageTotalBytes = stats?.totalBytes ?: 0,
            storageFreeBytes = stats?.freeBytes ?: 0,
            storageAvailable = available,
            uptimeMs = SystemClock.elapsedRealtime(),
        )
    }
}
