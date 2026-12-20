package app.netrax.data

import android.content.Context
import app.netrax.core.alerts.NtfyClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class CameraConfig(
    val id: String = "cam-" + UUID.randomUUID().toString().take(8),
    /** Shown in the app only. Alerts use the camera number, never this name. */
    val name: String,
    val host: String,
    val port: Int = 554,
    val username: String,
    /** Encrypted with a key held in the Android Keystore; see [SecretBox]. */
    val passwordEnc: String,
    val recordPath: String = "stream1",
    val livePath: String = "stream2",
    val enabled: Boolean = true,
) {
    fun url(path: String) = "rtsp://${if (host.contains(':')) "[$host]" else host}:$port/${path.trimStart('/')}"
}

@Serializable
data class HubSettings(
    /** True once the person starts the hub; the boot receiver and watchdog only restart it when true. */
    val hubEnabled: Boolean = false,
    val segmentMinutes: Int = 5,
    val maxAgeDays: Int = 14,
    val minFreePercent: Int = 8,
    val storagePath: String? = null,
    val alertsEnabled: Boolean = true,
    val ntfyServer: String = "https://ntfy.sh",
    val ntfyTopic: String = NtfyClient.randomTopic(),
    val heartbeatEnabled: Boolean = true,
    val heartbeatMinutes: Int = 10,
    val silenceAfterMinutes: Int = 20,
)

@Serializable
data class HubConfig(
    val cameras: List<CameraConfig> = emptyList(),
    val settings: HubSettings = HubSettings(),
)

/** Loads and saves the hub's configuration as JSON in app-private storage. */
class ConfigStore private constructor(context: Context) {
    private val file = File(context.filesDir, "config.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val _config = MutableStateFlow(load())
    val config: StateFlow<HubConfig> = _config.asStateFlow()

    private fun load(): HubConfig {
        val c = runCatching { json.decodeFromString<HubConfig>(file.readText()) }.getOrNull()
        return c ?: HubConfig().also { save(it) }
    }

    @Synchronized fun update(change: (HubConfig) -> HubConfig): HubConfig {
        val next = change(_config.value)
        save(next)
        _config.value = next
        return next
    }

    private fun save(c: HubConfig) {
        val tmp = File(file.parentFile, "config.json.tmp")
        tmp.writeText(json.encodeToString(HubConfig.serializer(), c))
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    companion object {
        @Volatile private var instance: ConfigStore? = null
        fun get(context: Context): ConfigStore =
            instance ?: synchronized(this) { instance ?: ConfigStore(context.applicationContext).also { instance = it } }
    }
}
