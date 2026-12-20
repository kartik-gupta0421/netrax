package app.netrax.hub

import app.netrax.core.alerts.Alert
import app.netrax.core.health.HealthSample
import app.netrax.core.record.CameraStatus
import app.netrax.core.record.RecorderEvent
import app.netrax.core.retention.Coverage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Everything the screens show about the running hub. Updated by [HubService]. */
data class HubSnapshot(
    val running: Boolean = false,
    val startedAtMs: Long = 0,
    val storageLabel: String? = null,
    val storagePath: String? = null,
    val cameras: Map<String, CameraStatus> = emptyMap(),
    val coverage: Map<String, Coverage> = emptyMap(),
    val health: HealthSample? = null,
    val daysCapacity: Double? = null,
    val bytesPerDay: Long = 0,
    val lastRetentionMs: Long = 0,
    val lastRetentionDeleted: Int = 0,
    val storageStillShort: Boolean = false,
    val activeAlerts: List<Alert> = emptyList(),
    val alertsPending: Int = 0,
    val alertsLastSentMs: Long = 0,
    val alertsError: String? = null,
    val heartbeatOkMs: Long = 0,
    val events: List<RecorderEvent> = emptyList(),
)

object HubState {
    private val _state = MutableStateFlow(HubSnapshot())
    val state: StateFlow<HubSnapshot> = _state.asStateFlow()

    /** Wall-clock time of the service's last loop; the watchdog restarts the hub if this goes stale. */
    @Volatile var lastTickMs: Long = 0

    fun update(f: (HubSnapshot) -> HubSnapshot) = _state.update(f)

    fun addEvent(e: RecorderEvent) = _state.update { s -> s.copy(events = (s.events + e).takeLast(200)) }
}
