package app.netrax.hub

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starts the hub after the phone reboots or NETRAX is updated. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (HubService.shouldRun(context)) {
            val reason = if (intent.action == Intent.ACTION_BOOT_COMPLETED) "phone rebooted" else "app updated"
            runCatching { HubService.start(context, reason) }
        }
        Watchdog.schedule(context)
    }
}
