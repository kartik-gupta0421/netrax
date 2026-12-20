package app.netrax.core.health

/** A reading of the hub phone's health, taken every minute. */
data class HealthSample(
    val timeMs: Long,
    val batteryPercent: Int,
    val batteryTempC: Double,
    val charging: Boolean,
    val pluggedIn: Boolean,
    val storageTotalBytes: Long,
    val storageFreeBytes: Long,
    val storageAvailable: Boolean,
    val uptimeMs: Long,
)

/** Thresholds for hub-health alerts. */
data class HealthLimits(
    val hotC: Double = 45.0,
    val coolC: Double = 42.0,
    val unpluggedGraceMs: Long = 5 * 60_000L,
    /** Battery dropping this many points within [drainWindowMs] while plugged in means the charger can't keep up. */
    val drainPoints: Int = 5,
    val drainWindowMs: Long = 60 * 60_000L,
)

/** Keeps recent samples and answers the questions the alert engine asks. */
class HealthHistory(private val limits: HealthLimits = HealthLimits(), private val keepMs: Long = 2 * 3_600_000L) {
    private val samples = ArrayDeque<HealthSample>()
    private var hot = false

    val latest: HealthSample? get() = samples.lastOrNull()

    fun add(s: HealthSample) {
        samples.addLast(s)
        while (samples.isNotEmpty() && s.timeMs - samples.first().timeMs > keepMs) samples.removeFirst()
        hot = if (hot) s.batteryTempC > limits.coolC else s.batteryTempC >= limits.hotC
    }

    /** Overheating, with hysteresis so the alert doesn't flap around the threshold. */
    fun isHot() = hot

    /** Unplugged for longer than the grace period. */
    fun unpluggedSince(): Long? {
        val last = samples.lastOrNull() ?: return null
        if (last.pluggedIn) return null
        val since = samples.reversed().takeWhile { !it.pluggedIn }.last().timeMs
        return if (last.timeMs - since >= limits.unpluggedGraceMs) since else null
    }

    /** Plugged in the whole window, yet the battery fell by [HealthLimits.drainPoints] or more. */
    fun drainingWhilePlugged(): Boolean {
        val last = samples.lastOrNull() ?: return false
        if (!last.pluggedIn) return false
        val window = samples.filter { last.timeMs - it.timeMs <= limits.drainWindowMs }
        if (window.any { !it.pluggedIn }) return false
        val max = window.maxOf { it.batteryPercent }
        return max - last.batteryPercent >= limits.drainPoints
    }
}
