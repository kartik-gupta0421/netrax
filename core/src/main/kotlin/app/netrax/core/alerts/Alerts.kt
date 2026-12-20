package app.netrax.core.alerts

import app.netrax.core.health.HealthHistory
import app.netrax.core.record.CameraStatus

enum class AlertPriority(val ntfy: Int) { LOW(2), DEFAULT(3), HIGH(4), URGENT(5) }

/**
 * A message for the family. Per the plan, alerts carry no names, faces or pictures: only what
 * happened and which camera number, so nothing private passes through the public ntfy server.
 */
data class Alert(
    /** Stable key of the condition, e.g. "camera-offline:cam1". */
    val key: String,
    val title: String,
    val message: String,
    val priority: AlertPriority,
    val tags: List<String>,
    val resolved: Boolean = false,
)

data class AlertInputs(
    val nowMs: Long,
    /** Camera id to its number shown to the family ("Camera 1"), in setup order. */
    val cameraNumbers: Map<String, Int>,
    val cameras: List<CameraStatus>,
    val health: HealthHistory,
    /** From the last retention run: free space still under the target after cleanup. */
    val storageStillShort: Boolean,
)

data class AlertRules(
    val cameraOfflineMs: Long = 2 * 60_000L,
    val storageErrorMs: Long = 60_000L,
)

/**
 * Turns the hub's state into alerts. Each condition alerts once when it starts and once when it
 * clears, so a camera that is down all night sends two messages, not hundreds.
 */
class AlertEngine(private val rules: AlertRules = AlertRules()) {
    private val active = LinkedHashMap<String, Alert>()

    val activeAlerts: Collection<Alert> get() = active.values

    fun evaluate(i: AlertInputs): List<Alert> {
        val firing = LinkedHashMap<String, Alert>()

        for (c in i.cameras) {
            val n = i.cameraNumbers[c.cameraId] ?: continue
            val lastSeen = maxOf(c.lastFrameAtMs, c.startedAtMs)
            val downMs = i.nowMs - lastSeen
            if (downMs >= rules.cameraOfflineMs) {
                val why = if (c.loginRejected) "The camera refused the login. Check the camera account in the Tapo app." else "No video for ${downMs / 60_000} min. Recording will resume by itself when it is back."
                firing["camera-offline:${c.cameraId}"] = Alert(
                    "camera-offline:${c.cameraId}", "NETRAX: Camera $n offline", "$why Open the NETRAX app for details.",
                    AlertPriority.HIGH, listOf("warning", "video_camera"),
                )
            }
            if (c.storageErrorSinceMs > 0 && i.nowMs - c.storageErrorSinceMs >= rules.storageErrorMs) {
                firing["recording-failed"] = Alert(
                    "recording-failed", "NETRAX: recording stopped",
                    "The hub cannot save video (storage problem). Check the memory card. Open the NETRAX app.",
                    AlertPriority.URGENT, listOf("rotating_light"),
                )
            }
        }

        val h = i.health.latest
        if (h != null) {
            if (!h.storageAvailable) firing["storage-missing"] = Alert(
                "storage-missing", "NETRAX: memory card missing",
                "The hub cannot find its recording storage. Recording is stopped. Open the NETRAX app.",
                AlertPriority.URGENT, listOf("rotating_light"),
            )
            if (i.health.isHot()) firing["hub-hot"] = Alert(
                "hub-hot", "NETRAX: hub phone overheating",
                "Battery at ${h.batteryTempC.toInt()}°C. Move it out of the sun, take off its case, or improve airflow.",
                AlertPriority.HIGH, listOf("fire"),
            )
            i.health.unpluggedSince()?.let { since ->
                firing["hub-unplugged"] = Alert(
                    "hub-unplugged", "NETRAX: hub phone unplugged",
                    "Running on battery (${h.batteryPercent}%) for ${(i.nowMs - since) / 60_000} min. Plug the charger back in.",
                    AlertPriority.HIGH, listOf("electric_plug"),
                )
            }
            if (i.health.drainingWhilePlugged()) firing["hub-draining"] = Alert(
                "hub-draining", "NETRAX: hub battery falling on charger",
                "Battery is dropping (${h.batteryPercent}%) even though it is plugged in. Try a stronger charger or cable.",
                AlertPriority.DEFAULT, listOf("battery"),
            )
        }
        if (i.storageStillShort) firing["storage-full"] = Alert(
            "storage-full", "NETRAX: storage full",
            "Cleanup cannot free enough space (starred clips or other files fill the card). Open the NETRAX app.",
            AlertPriority.HIGH, listOf("floppy_disk"),
        )

        val out = ArrayList<Alert>()
        for ((k, a) in firing) if (k !in active) { active[k] = a; out.add(a) }
        val cleared = active.keys.filter { it !in firing }
        for (k in cleared) {
            val a = active.remove(k)!!
            // A camera that was removed or paused is not "back online": drop its alert quietly.
            if (k.startsWith("camera-offline:") && k.substringAfter(':') !in i.cameraNumbers) continue
            out.add(a.copy(title = resolvedTitle(a), message = "Back to normal.", priority = AlertPriority.LOW, tags = listOf("white_check_mark"), resolved = true))
        }
        return out
    }

    private fun resolvedTitle(a: Alert): String = when {
        a.key.startsWith("camera-offline") -> a.title.replace("offline", "back online")
        a.key == "recording-failed" -> "NETRAX: recording resumed"
        a.key == "storage-missing" -> "NETRAX: memory card found"
        a.key == "hub-hot" -> "NETRAX: hub phone cooled down"
        a.key == "hub-unplugged" -> "NETRAX: hub phone charging again"
        a.key == "hub-draining" -> "NETRAX: hub battery steady"
        else -> a.title + " (resolved)"
    }
}
