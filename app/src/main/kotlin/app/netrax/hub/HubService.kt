package app.netrax.hub

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import app.netrax.R
import app.netrax.core.alerts.Alert
import app.netrax.core.alerts.AlertDispatcher
import app.netrax.core.alerts.AlertEngine
import app.netrax.core.alerts.AlertInputs
import app.netrax.core.alerts.AlertPriority
import app.netrax.core.alerts.NtfyClient
import app.netrax.core.health.HealthHistory
import app.netrax.core.mp4.Mp4Repair
import app.netrax.core.record.CameraRecorder
import app.netrax.core.record.CameraSource
import app.netrax.core.record.RecorderEvent
import app.netrax.core.record.SegmentStore
import app.netrax.core.retention.CoverageCalculator
import app.netrax.core.retention.RetentionPolicy
import app.netrax.core.retention.RetentionSettings
import app.netrax.data.ConfigStore
import app.netrax.data.HubConfig
import app.netrax.data.SecretBox
import app.netrax.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The hub: a foreground service that records every camera, cleans up storage, watches the
 * phone's health, and sends alerts. Restarted by Android (START_STICKY), the boot receiver and
 * the WorkManager watchdog.
 */
class HubService : LifecycleService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var recordersJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val recorders = java.util.concurrent.ConcurrentHashMap<String, CameraRecorder>()
    private val health = HealthHistory()
    private val alertEngine = AlertEngine()
    private lateinit var dispatcher: AlertDispatcher
    private var store: SegmentStore? = null
    private var started = false

    override fun onCreate() {
        super.onCreate()
        val cfg = ConfigStore.get(this)
        dispatcher = AlertDispatcher({
            val s = cfg.config.value.settings
            if (s.alertsEnabled && s.ntfyTopic.isNotBlank()) runCatching { NtfyClient(s.ntfyServer, s.ntfyTopic) }.getOrNull() else null
        })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        startInForeground()
        when (intent?.action) {
            ACTION_STOP -> { stopHub(); return START_NOT_STICKY }
            ACTION_RELOAD -> if (started) restartRecorders()
        }
        if (!started) startHub(reason = intent?.getStringExtra(EXTRA_REASON) ?: "restart")
        return START_STICKY
    }

    override fun onBind(intent: Intent): IBinder? = super.onBind(intent)

    private fun startInForeground() {
        val n = buildNotification("Starting…")
        ServiceCompat.startForeground(
            this, NOTIF_ID, n,
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
    }

    private fun startHub(reason: String) {
        started = true
        acquireLocks()
        HubState.update { it.copy(running = true, startedAtMs = System.currentTimeMillis()) }
        HubState.lastTickMs = System.currentTimeMillis()
        restartRecorders()
        scope.launch { healthLoop() }
        scope.launch { retentionLoop() }
        scope.launch { alertLoop() }
        scope.launch { heartbeatLoop() }
        scope.launch { notificationLoop() }
        if (reason != "user") {
            dispatcher.enqueue(listOf(Alert("hub-started", "NETRAX: hub restarted", "The hub restarted ($reason) and is recording again.", AlertPriority.LOW, listOf("arrows_counterclockwise"))))
        }
        log(RecorderEvent(System.currentTimeMillis(), "hub", "started", reason))
    }

    private fun stopHub() {
        ConfigStore.get(this).update { it.copy(settings = it.settings.copy(hubEnabled = false)) }
        scope.launch(Dispatchers.IO) { dispatcher.disarm() }.invokeOnCompletion {
            recordersJob?.cancel()
            scope.cancel()
            releaseLocks()
            HubState.update { it.copy(running = false) }
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        releaseLocks()
        HubState.update { it.copy(running = false) }
        super.onDestroy()
    }

    // ---- recording ----

    private fun restartRecorders() {
        val old = recordersJob
        recordersJob = scope.launch {
            old?.cancel(); old?.join() // finish open segments before reopening
            val cfg = ConfigStore.get(this@HubService).config.value
            val volume = StorageLocator.pick(this@HubService, cfg.settings.storagePath)
            if (volume == null) {
                HubState.update { it.copy(storageLabel = null, storagePath = null) }
                return@launch
            }
            val root = StorageLocator.recordingsRoot(volume).apply { mkdirs() }
            val s = SegmentStore(root)
            store = s
            HubState.update { it.copy(storageLabel = volume.label, storagePath = root.path, cameras = emptyMap()) }
            withContext(Dispatchers.IO) {
                for (r in Mp4Repair.repairAll(root)) log(RecorderEvent(System.currentTimeMillis(), "hub", "repair", r.toString()))
            }
            recorders.clear()
            for (cam in cfg.cameras.filter { it.enabled }) {
                val rec = CameraRecorder(
                    CameraSource(cam.id, cam.url(cam.recordPath), cam.username, SecretBox.decrypt(cam.passwordEnc)),
                    s, segmentMs = cfg.settings.segmentMinutes * 60_000L, onEvent = ::log,
                )
                recorders[cam.id] = rec
                launch { rec.run() }
                launch { rec.status.collect { st -> HubState.update { it.copy(cameras = it.cameras + (cam.id to st)) } } }
            }
        }
    }

    // ---- loops ----

    private suspend fun healthLoop() {
        while (scope.isActive) {
            val sample = HealthReader.read(this, store?.root)
            health.add(sample)
            HubState.update { it.copy(health = sample) }
            HubState.lastTickMs = System.currentTimeMillis()
            delay(60_000)
        }
    }

    private suspend fun retentionLoop() {
        delay(20_000)
        while (scope.isActive) {
            runCatching { withContext(Dispatchers.IO) { runRetention() } }
                .onFailure { log(RecorderEvent(System.currentTimeMillis(), "hub", "retention-error", it.message ?: "")) }
            delay(5 * 60_000)
        }
    }

    private fun runRetention() {
        val s = store ?: return
        val cfg = ConfigStore.get(this).config.value.settings
        val settings = RetentionSettings(cfg.maxAgeDays, cfg.minFreePercent / 100.0)
        val stats = StorageLocator.stats(s.root) ?: return
        val segments = s.listAll()
        val plan = RetentionPolicy.plan(segments, stats, System.currentTimeMillis(), settings)
        var deleted = 0
        for (seg in plan.deletions) if (s.delete(seg)) deleted++
        val remaining = segments - plan.deletions.toSet()
        val now = System.currentTimeMillis()
        val lastDay = remaining.filter { it.endMs > now - 86_400_000L }
        val span = lastDay.minOfOrNull { it.startMs }?.let { now - it } ?: 0
        val bytesPerDay = if (span > 3_600_000L) lastDay.sumOf { it.sizeBytes } * 86_400_000L / span else 0
        val after = StorageLocator.stats(s.root) ?: stats
        val coverage = ConfigStore.get(this).config.value.cameras.associate { it.id to CoverageCalculator.forCamera(it.id, remaining) }
        HubState.update {
            it.copy(
                coverage = coverage, lastRetentionMs = now, lastRetentionDeleted = deleted, storageStillShort = plan.stillShort,
                bytesPerDay = bytesPerDay,
                daysCapacity = CoverageCalculator.daysCapacity(remaining.sumOf { r -> r.sizeBytes }, after, settings, bytesPerDay),
            )
        }
        if (deleted > 0) log(RecorderEvent(now, "hub", "cleanup", "deleted $deleted old segments"))
    }

    private suspend fun alertLoop() {
        delay(5_000)
        while (scope.isActive) {
            val cfg = ConfigStore.get(this).config.value
            val snap = HubState.state.value
            val numbers = cfg.cameras.filter { it.enabled }.mapIndexed { i, c -> c.id to i + 1 }.toMap()
            val fired = alertEngine.evaluate(
                AlertInputs(System.currentTimeMillis(), numbers, recorders.values.map { it.status.value }, health, snap.storageStillShort)
            )
            if (fired.isNotEmpty()) {
                dispatcher.enqueue(fired)
                fired.forEach { log(RecorderEvent(System.currentTimeMillis(), "hub", "alert", it.title)) }
            }
            withContext(Dispatchers.IO) { dispatcher.flush() }
            HubState.update {
                it.copy(activeAlerts = alertEngine.activeAlerts.toList(), alertsPending = dispatcher.pending,
                    alertsLastSentMs = dispatcher.lastSentMs, alertsError = dispatcher.lastError)
            }
            HubState.lastTickMs = System.currentTimeMillis()
            delay(15_000)
        }
    }

    private suspend fun heartbeatLoop() {
        delay(10_000)
        while (scope.isActive) {
            val s = ConfigStore.get(this).config.value.settings
            if (s.heartbeatEnabled && s.alertsEnabled) {
                val ok = withContext(Dispatchers.IO) { dispatcher.heartbeat("${s.silenceAfterMinutes}m") }
                if (ok) HubState.update { it.copy(heartbeatOkMs = System.currentTimeMillis()) }
            }
            delay(s.heartbeatMinutes.coerceAtLeast(2) * 60_000L)
        }
    }

    private suspend fun notificationLoop() {
        while (scope.isActive) {
            val snap = HubState.state.value
            val rec = snap.cameras.values.count { it.state == app.netrax.core.record.RecorderState.RECORDING }
            val total = snap.cameras.size
            val text = when {
                snap.storagePath == null -> "No storage found. Recording is stopped."
                total == 0 -> "No cameras added yet"
                rec == total -> "Recording $rec of $total cameras"
                else -> "Recording $rec of $total cameras. ${total - rec} offline."
            }
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
            delay(30_000)
        }
    }

    // ---- helpers ----

    private val logFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    private fun log(e: RecorderEvent) {
        HubState.addEvent(e)
        runCatching {
            val f = File(filesDir, "events.log")
            if (f.length() > 2_000_000) f.renameTo(File(filesDir, "events.old.log"))
            FileWriter(f, true).use { it.write("${logFormat.format(Date(e.timeMs))}\t${e.cameraId}\t${e.kind}\t${e.detail}\n") }
        }
    }

    private fun acquireLocks() {
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "netrax:hub").apply { setReferenceCounted(false); acquire() }
        val wm = applicationContext.getSystemService(WifiManager::class.java)
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifiLock = wm.createWifiLock(mode, "netrax:hub").apply { setReferenceCounted(false); acquire() }
    }

    private fun releaseLocks() {
        runCatching { wakeLock?.release() }
        runCatching { wifiLock?.release() }
    }

    private fun buildNotification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Hub status", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("NETRAX hub")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val NOTIF_ID = 1
        private const val CHANNEL = "hub"
        const val ACTION_STOP = "app.netrax.STOP"
        const val ACTION_RELOAD = "app.netrax.RELOAD"
        const val EXTRA_REASON = "reason"

        fun start(context: Context, reason: String) {
            ConfigStore.get(context).update { it.copy(settings = it.settings.copy(hubEnabled = true)) }
            ContextCompat.startForegroundService(context, Intent(context, HubService::class.java).putExtra(EXTRA_REASON, reason))
        }

        /** Applies camera or storage changes without stopping the hub. */
        fun reload(context: Context) {
            if (HubState.state.value.running) {
                ContextCompat.startForegroundService(context, Intent(context, HubService::class.java).setAction(ACTION_RELOAD))
            }
        }

        fun stop(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, HubService::class.java).setAction(ACTION_STOP))
        }

        fun shouldRun(context: Context): Boolean = ConfigStore.get(context).config.value.let { it.settings.hubEnabled && it.cameras.isNotEmpty() }

        @Suppress("unused") private fun HubConfig.enabledCount() = cameras.count { it.enabled }
    }
}
