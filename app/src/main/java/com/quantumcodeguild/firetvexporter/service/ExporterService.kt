package com.quantumcodeguild.firetvexporter.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.quantumcodeguild.firetvexporter.R
import com.quantumcodeguild.firetvexporter.collector.CollectorRegistry
import com.quantumcodeguild.firetvexporter.config.ExporterConfig
import com.quantumcodeguild.firetvexporter.discovery.MdnsAdvertiser
import com.quantumcodeguild.firetvexporter.server.MetricsServer
import com.quantumcodeguild.firetvexporter.util.AppLog
import com.quantumcodeguild.firetvexporter.util.NetworkUtils

class ExporterService : Service() {

    companion object {
        const val ACTION_START = "com.quantumcodeguild.firetvexporter.action.START"
        const val ACTION_STOP = "com.quantumcodeguild.firetvexporter.action.STOP"
        const val ACTION_RESTART = "com.quantumcodeguild.firetvexporter.action.RESTART"

        const val CHANNEL_ID = "firetv_exporter"
        private const val NOTIFICATION_ID = 1001
    }

    private var server: MetricsServer? = null
    private var mdnsAdvertiser: MdnsAdvertiser? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private val registry: CollectorRegistry = CollectorRegistry.createDefault()

    @Volatile
    private var explicitStop: Boolean = false

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                AppLog.i("ExporterService received ACTION_STOP")
                explicitStop = true
                ServiceWatchdog.setExplicitlyStopped(applicationContext, true)
                ServiceWatchdog.cancelRestartAlarm(applicationContext)
                ServiceWatchdog.cancelPeriodicJob(applicationContext)
                stopExporterComponents()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(true)
                }
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RESTART -> {
                AppLog.i("ExporterService received ACTION_RESTART")
                explicitStop = false
                ServiceWatchdog.setExplicitlyStopped(applicationContext, false)
                ServiceWatchdog.cancelRestartAlarm(applicationContext)
                ServiceWatchdog.ensurePeriodicJob(applicationContext)
                stopExporterComponents()
                startExporterComponents()
                return START_STICKY
            }
            else -> {
                explicitStop = false
                ServiceWatchdog.setExplicitlyStopped(applicationContext, false)
                ServiceWatchdog.cancelRestartAlarm(applicationContext)
                ServiceWatchdog.ensurePeriodicJob(applicationContext)
                startExporterComponents()
                return START_STICKY
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!explicitStop) {
            AppLog.w("ExporterService onTaskRemoved; scheduling watchdog restart")
            ServiceWatchdog.scheduleRestartAlarm(applicationContext, 2_000L)
        }
    }

    override fun onDestroy() {
        stopExporterComponents()
        if (!explicitStop) {
            AppLog.w("ExporterService destroyed unexpectedly; scheduling watchdog restart")
            ServiceWatchdog.scheduleRestartAlarm(applicationContext, 3_000L)
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startExporterComponents() {
        val config = ExporterConfig.load(this)
        val lanIp = NetworkUtils.getLanIpAddress()

        val initialNotif = buildNotification(lanIp, config.port, null)
        startForegroundCompat(initialNotif)

        acquireLocks(config)

        if (server?.isRunning() == true) {
            ExporterState.update(
                ExporterStatusSnapshot(
                    isRunning = true,
                    lanIp = lanIp,
                    port = server?.actualPort ?: config.port,
                    lastScrapeTimeMillis = registry.stats.lastScrapeTimeMillis,
                    lastError = registry.stats.lastErrorMessage
                )
            )
            return
        }

        val metricsServer = MetricsServer(
            appContext = applicationContext,
            config = config,
            registry = registry,
            onBindError = { err ->
                ExporterState.update(
                    ExporterStatusSnapshot(
                        isRunning = false,
                        lanIp = lanIp,
                        port = config.port,
                        lastScrapeTimeMillis = registry.stats.lastScrapeTimeMillis,
                        lastError = err
                    )
                )
                updateNotification(lanIp, config.port, err)
            }
        )
        server = metricsServer

        val started = metricsServer.start()
        if (started) {
            val activePort = metricsServer.actualPort
            val mdns = MdnsAdvertiser(applicationContext)
            mdnsAdvertiser = mdns
            mdns.start(config, activePort)

            ExporterState.update(
                ExporterStatusSnapshot(
                    isRunning = true,
                    lanIp = lanIp,
                    port = activePort,
                    lastScrapeTimeMillis = registry.stats.lastScrapeTimeMillis,
                    lastError = registry.stats.lastErrorMessage
                )
            )
            updateNotification(lanIp, activePort, null)
        } else {
            ExporterState.update(
                ExporterStatusSnapshot(
                    isRunning = false,
                    lanIp = lanIp,
                    port = config.port,
                    lastScrapeTimeMillis = registry.stats.lastScrapeTimeMillis,
                    lastError = metricsServer.lastBindError
                )
            )
            if (!explicitStop) {
                ServiceWatchdog.scheduleRestartAlarm(applicationContext, 5_000L)
            }
        }
    }

    private fun stopExporterComponents() {
        try {
            mdnsAdvertiser?.stop()
        } catch (_: Throwable) {
        }
        mdnsAdvertiser = null

        try {
            server?.stop()
        } catch (_: Throwable) {
        }
        server = null

        releaseLocks()

        val current = ExporterState.snapshot
        ExporterState.update(
            current.copy(
                isRunning = false,
                lanIp = NetworkUtils.getLanIpAddress()
            )
        )
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks(config: ExporterConfig) {
        if (config.holdWakeLock && wakeLock == null) {
            try {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                if (pm != null) {
                    val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FireTvExporter:WakeLock")
                    wl.setReferenceCounted(false)
                    wl.acquire()
                    wakeLock = wl
                }
            } catch (t: Throwable) {
                AppLog.w("Failed to acquire WakeLock: ${t.message}")
            }
        }

        if (wifiLock == null) {
            try {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                if (wm != null) {
                    val mode = WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    val wfl = wm.createWifiLock(mode, "FireTvExporter:WifiLock")
                    wfl.setReferenceCounted(false)
                    wfl.acquire()
                    wifiLock = wfl
                }
            } catch (t: Throwable) {
                AppLog.w("Failed to acquire WifiLock: ${t.message}")
            }
        }
    }

    private fun releaseLocks() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Throwable) {
        }
        wakeLock = null

        try {
            if (wifiLock?.isHeld == true) {
                wifiLock?.release()
            }
        } catch (_: Throwable) {
        }
        wifiLock = null
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notification_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = getString(R.string.notification_channel_description)
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    @SuppressLint("NotificationPermission", "MissingPermission")
    private fun updateNotification(lanIp: String, port: Int, error: String?) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(NOTIFICATION_ID, buildNotification(lanIp, port, error))
        } catch (_: Throwable) {
        }
    }

    private fun buildNotification(lanIp: String, port: Int, error: String?): Notification {
        val restartIntent = Intent(this, ExporterService::class.java).apply {
            action = ACTION_RESTART
        }
        val restartPending = PendingIntent.getService(
            this,
            0,
            restartIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ExporterService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val contentText = if (error != null) {
            getString(R.string.notification_error_text, error)
        } else {
            getString(R.string.notification_running_text, lanIp, port)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_exporter)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, getString(R.string.action_restart), restartPending)
            .addAction(0, getString(R.string.action_stop), stopPending)
            .build()
    }
}
