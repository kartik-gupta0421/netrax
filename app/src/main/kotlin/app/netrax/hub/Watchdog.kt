package app.netrax.hub

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Every 15 minutes, checks that the hub is alive and restarts it if Android or the phone
 * maker's battery saver killed it. Works because NETRAX is exempt from battery optimisation,
 * which lets it start a foreground service from the background.
 */
class WatchdogWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (!HubService.shouldRun(ctx)) return Result.success()
        val stale = System.currentTimeMillis() - HubState.lastTickMs > 3 * 60_000L
        if (!HubState.state.value.running || stale) {
            runCatching { HubService.start(ctx, "watchdog") }
        }
        return Result.success()
    }
}

object Watchdog {
    fun schedule(context: Context) {
        val req = PeriodicWorkRequestBuilder<WatchdogWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("netrax-watchdog", ExistingPeriodicWorkPolicy.KEEP, req)
    }
}
