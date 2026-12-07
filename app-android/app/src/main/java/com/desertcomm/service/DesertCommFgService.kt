package com.desertcomm.service

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import com.desertcomm.MainActivity
import com.desertcomm.core.ChatRepository
import com.desertcomm.core.NativeBridgeV3
import com.desertcomm.p2p.OnlineBlindRelay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class DesertCommFgService : Service() {
    companion object {
        const val EXTRA_TACTICAL_MODE = "tactical_mode"
        const val EXTRA_CALL_MIC = "call_mic_active"
        @Volatile
        private var callMicActive: Boolean = false
        fun updateCallMicMode(context: Context, active: Boolean) {
            callMicActive = active
            runCatching {
                val i =
                    Intent(context.applicationContext, DesertCommFgService::class.java).putExtra(
                        EXTRA_CALL_MIC,
                        active
                    )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.applicationContext.startForegroundService(
                    i
                ) else context.applicationContext.startService(i)
            }
        }

        private const val CHANNEL_ID = "desertcomm_bg_silent_v2"
        private const val NOTIF_ID = 3101

        private val _stratum = MutableStateFlow(4)
        val stratum: StateFlow<Int> = _stratum.asStateFlow()

        private val _tacticalMode = MutableStateFlow(false)
        val tacticalMode: StateFlow<Boolean> = _tacticalMode.asStateFlow()
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private val handler = Handler(Looper.getMainLooper())
    private var lastDriftGapMs: Long? = null
    private var lastSubUtcDay: Long = System.currentTimeMillis() / 86_400_000L
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val tickRunnable = object : Runnable {
        override fun run() {
            val uptime = SystemClock.uptimeMillis()
            val boottime = SystemClock.elapsedRealtime()
            val gap = boottime - uptime
            val sleepDetected = lastDriftGapMs?.let { kotlin.math.abs(gap - it) > 2_000L } ?: false
            lastDriftGapMs = gap

            NativeBridgeV3.safeTickClock(uptime, sleepDetected).onSuccess { s ->
                _stratum.value = s
            }
            val curUtcDay = System.currentTimeMillis() / 86_400_000L
            if (curUtcDay != lastSubUtcDay) {
                lastSubUtcDay = curUtcDay
                ChatRepository.refreshOnlineSubscriptions(applicationContext)
            } else if (ChatRepository.onlineEnabled.value) {
                OnlineBlindRelay.ensureConnected()
            }
            handler.postDelayed(this, 180_000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val isTactical = intent?.getBooleanExtra(EXTRA_TACTICAL_MODE, false) ?: _tacticalMode.value
        _tacticalMode.value = isTactical
        ChatRepository.startEngine(applicationContext)

        createNotificationChannel()
        val notif = buildNotification(isTactical)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (intent?.hasExtra(EXTRA_CALL_MIC) == true) {
                callMicActive = intent.getBooleanExtra(EXTRA_CALL_MIC, false)
            }
            val hasMicPerm = androidx.core.content.ContextCompat.checkSelfPermission(
                this,
                android.Manifest.permission.RECORD_AUDIO
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            var fgType =
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            if (callMicActive && hasMicPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fgType = fgType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            runCatching { startForeground(NOTIF_ID, notif, fgType) }
                .onFailure {
                    runCatching {
                        startForeground(
                            NOTIF_ID,
                            notif,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                        )
                    }.onFailure { runCatching { startForeground(NOTIF_ID, notif) } }
                }
        } else {
            startForeground(NOTIF_ID, notif)
        }

        if (isTactical) {
            acquireWakeLock()
        } else {
            releaseWakeLock()
        }

        if (intent?.action == "com.desertcomm.DOZE_WAKE") {
            runCatching {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                // Doze-friendly wake without holding WakeLock
            }
        }
        registerNetworkWatcher()
        OnlineBlindRelay.ensureConnected()
        scheduleDozeWakeAlarm()

        handler.removeCallbacks(tickRunnable)
        handler.post(tickRunnable)
        return START_STICKY
    }

    private fun scheduleDozeWakeAlarm() {
        runCatching {
            val am = getSystemService(Context.ALARM_SERVICE) as? android.app.AlarmManager ?: return
            val i = Intent(this, DesertCommFgService::class.java).apply {
                action = "com.desertcomm.DOZE_WAKE"
            }
            val pi = PendingIntent.getService(
                this,
                3109,
                i,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            am.setAndAllowWhileIdle(
                android.app.AlarmManager.ELAPSED_REALTIME_WAKEUP,
                android.os.SystemClock.elapsedRealtime() + 300_000L,
                pi
            )
        }
    }

    private fun registerNetworkWatcher() {
        if (networkCallback != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val req = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                val stillHasNet = cm.activeNetwork != null
                if (!stillHasNet) OnlineBlindRelay.onNetworkLost()
            }

            override fun onAvailable(network: Network) {
                handler.postDelayed({ OnlineBlindRelay.onNetworkAvailable() }, 1_000L)
            }
        }
        runCatching {
            cm.registerNetworkCallback(req, cb)
            networkCallback = cb
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // إعادة تشغيل الخدمة تلقائياً إذا تم مسح التطبيق من القائمة الأخيرة
        val restartIntent = Intent(applicationContext, DesertCommFgService::class.java).apply {
            putExtra(EXTRA_TACTICAL_MODE, _tacticalMode.value)
        }
        val pi =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) PendingIntent.getForegroundService(
                applicationContext,
                3110,
                restartIntent,
                PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
            ) else PendingIntent.getService(
                applicationContext,
                3110,
                restartIntent,
                PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
            )
        val am = getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        am?.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + 2_000L, pi)
        super.onTaskRemoved(rootIntent)
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DesertComm::BackgroundRelayLock")
            .apply {
                acquire(24 * 60 * 60 * 1000L)
            }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Farlo Radio Core",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    @Suppress("DEPRECATION")
    private fun buildNotification(isTactical: Boolean): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPi = PendingIntent.getActivity(
            this,
            3102,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val modeLabel =
            if (isTactical) "الطور التكتيكي (WakeLock + CRV)" else "متصل بالخلفية لاستقبال الرسائل الفورية"
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Farlo")
            .setContentText(modeLabel)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(openPi)
            .setOngoing(false).setPriority(Notification.PRIORITY_MIN).setShowWhen(false)
            .build()
    }

    override fun onDestroy() {
        runCatching { com.desertcomm.core.ChatRepository.flushDedupNow(applicationContext) }
        handler.removeCallbacks(tickRunnable)
        networkCallback?.let { cb ->
            runCatching {
                val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                cm?.unregisterNetworkCallback(cb)
            }
        }
        networkCallback = null
        releaseWakeLock()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
