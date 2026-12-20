package app.netrax

import android.app.Application
import app.netrax.hub.HubService
import app.netrax.hub.Watchdog

class NetraxApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Watchdog.schedule(this)
        // If the process was restarted (crash, or killed by the system), bring the hub back.
        if (HubService.shouldRun(this)) runCatching { HubService.start(this, "app process restarted") }
    }
}
