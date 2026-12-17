package dev.soulshale.controller

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class ServerService : Service() {
    companion object {
        const val ACTION_START = "dev.soulshale.controller.action.START"
        const val ACTION_STOP = "dev.soulshale.controller.action.STOP"
        private const val CHANNEL_ID = "server_status"
        private const val NOTIFICATION_ID = 1001
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collector: Job? = null
    private var started = false
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        AppPrefs.init(applicationContext)
        ServerEngine.init(applicationContext)
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                startForegroundWithNotification()
                if (!started) {
                    started = true
                    acquireLocks()
                    if (!ServerEngine.isRunning() && ServerEngine.state.value.phase != EnginePhase.STARTING) {
                        ServerEngine.startServer()
                    }
                    observeState()
                } else if (!ServerEngine.isRunning() && ServerEngine.state.value.phase != EnginePhase.STARTING) {
                    ServerEngine.startServer()
                }
            }
            ACTION_STOP -> {
                if (!started) {
                    ServerEngine.forceStop()
                    stopSelf()
                } else {
                    startForegroundWithNotification()
                    scope.launch { ServerEngine.stopServer() }
                }
            }
            else -> {
                // Restarted without action: stop.
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun observeState() {
        collector?.cancel()
        collector = scope.launch {
            ServerEngine.state.collect { st ->
                if (!started) return@collect
                val nm = getSystemService(NotificationManager::class.java)
                nm.notify(NOTIFICATION_ID, buildNotification(st))
                if (st.phase == EnginePhase.STOPPED || st.phase == EnginePhase.ERROR) {
                    if (!ServerEngine.isRunning()) {
                        releaseLocks()
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    }
                }
            }
        }
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL_ID, "Состояние сервера", NotificationManager.IMPORTANCE_LOW)
        channel.description = "Уведомление о работе локального сервера Soulshale"
        channel.setShowBadge(false)
        nm.createNotificationChannel(channel)
    }

    private fun startForegroundWithNotification() {
        val notification = buildNotification(ServerEngine.state.value)
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun statusText(st: EngineState): String = when (st.phase) {
        EnginePhase.STARTING -> "Запуск сервера…"
        EnginePhase.RUNNING -> "Работает · игроков: ${st.players}/${st.maxPlayers}"
        EnginePhase.SLEEPING -> "Спящий режим"
        EnginePhase.STOPPING -> "Остановка…"
        EnginePhase.ERROR -> st.error ?: "Ошибка запуска"
        EnginePhase.STOPPED -> "Остановлен"
    }

    private fun buildNotification(st: EngineState): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_server)
            .setContentTitle("Soulshale")
            .setContentText(statusText(st))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(openIntent)
            .addAction(0, "Остановить", stopIntent)
            .build()
    }

    private fun acquireLocks() {
        try {
            val pm = getSystemService(PowerManager::class.java)
            if (wakeLock == null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Soulshale:server").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wm != null && wifiLock == null) {
                @Suppress("DEPRECATION")
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Soulshale:wifi").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseLocks() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        wakeLock = null
        try {
            wifiLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        wifiLock = null
    }

    override fun onDestroy() {
        releaseLocks()
        collector?.cancel()
        scope.cancel()
        if (started && ServerEngine.isRunning()) {
            ServerEngine.forceStop()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
