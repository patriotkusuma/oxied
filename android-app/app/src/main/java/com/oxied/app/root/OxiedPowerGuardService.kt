package com.oxied.app.root

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import com.oxied.app.MainActivity
import com.oxied.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class OxiedPowerGuardService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var deepDozeJob: Job? = null
    private var receiverRegistered = false
    private var lastChargingSuspended: Boolean? = null

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            when (action) {
                Intent.ACTION_BATTERY_CHANGED -> {
                    if (!isChargeLimit80Enabled(this@OxiedPowerGuardService)) return
                    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
                    if (level < 0 || scale <= 0) return

                    val pct = (level * 100) / scale
                    if (pct >= 80 && lastChargingSuspended != true) {
                        lastChargingSuspended = true
                        serviceScope.launch {
                            RootBridge.setChargingEnabled(false)
                        }
                    } else if (pct <= 75 && lastChargingSuspended != false) {
                        lastChargingSuspended = false
                        serviceScope.launch {
                            RootBridge.setChargingEnabled(true)
                        }
                    }
                }

                Intent.ACTION_SCREEN_OFF -> {
                    if (!isAggressiveDozeEnabled(this@OxiedPowerGuardService)) return
                    deepDozeJob?.cancel()
                    deepDozeJob = serviceScope.launch {
                        delay(DEEP_DOZE_DELAY_MS)
                        RootBridge.setDeepDoze(true)
                    }
                }

                Intent.ACTION_SCREEN_ON -> {
                    deepDozeJob?.cancel()
                    deepDozeJob = null
                    serviceScope.launch {
                        RootBridge.setDeepDoze(false)
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureReceiverRegistered()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val limit80 = isChargeLimit80Enabled(this)
        val deepDoze = isAggressiveDozeEnabled(this)
        startForegroundCompat(buildNotification(limit80, deepDoze))

        if (intent?.action == ACTION_STOP ||
            (!limit80 && !deepDoze) ||
            RootBridge.status.value != RootStatus.GRANTED
        ) {
            stopGuardAndRestore()
            return START_NOT_STICKY
        }

        ensureReceiverRegistered()

        if (!limit80 && lastChargingSuspended != false) {
            lastChargingSuspended = null
            serviceScope.launch { RootBridge.setChargingEnabled(true) }
        }
        if (!deepDoze) {
            deepDozeJob?.cancel()
            deepDozeJob = null
            serviceScope.launch { RootBridge.setDeepDoze(false) }
        }

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        deepDozeJob?.cancel()
        deepDozeJob = null
        if (receiverRegistered) {
            runCatching { unregisterReceiver(powerReceiver) }
            receiverRegistered = false
        }
        serviceScope.cancel()
        restoreNormalPowerState()
        super.onDestroy()
    }

    private fun ensureReceiverRegistered() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(powerReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(powerReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun stopGuardAndRestore() {
        deepDozeJob?.cancel()
        deepDozeJob = null
        lastChargingSuspended = null
        restoreNormalPowerState()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildNotification(limit80: Boolean, deepDoze: Boolean): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Oxied Power Guard",
                NotificationManager.IMPORTANCE_LOW
            )
            manager.createNotificationChannel(channel)
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        val activeModes = buildList {
            if (limit80) add("Batas Cas 80%")
            if (deepDoze) add("Deep Doze")
        }
        val statusText = if (activeModes.isEmpty()) {
            "Menjaga daya baterai & mode doze"
        } else {
            "Aktif: ${activeModes.joinToString(" • ")}"
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setContentTitle("Oxied Power Guard")
            .setContentText(statusText)
            .setSmallIcon(R.drawable.ic_oxied_shield)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val PREFS_NAME = "oxied_power_guard_prefs"
        const val KEY_LIMIT_80 = "limit_80"
        const val KEY_DEEP_DOZE = "deep_doze"
        const val ACTION_STOP = "com.oxied.app.STOP_POWER_GUARD"

        private const val CHANNEL_ID = "oxied_power_guard_channel"
        private const val NOTIFICATION_ID = 102
        private const val DEEP_DOZE_DELAY_MS = 45_000L

        private val restoreScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        fun isChargeLimit80Enabled(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_LIMIT_80, false)
        }

        fun setChargeLimit80Enabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_LIMIT_80, enabled)
                .apply()
            syncServiceState(context)
        }

        fun isAggressiveDozeEnabled(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_DEEP_DOZE, false)
        }

        fun setAggressiveDozeEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_DEEP_DOZE, enabled)
                .apply()
            syncServiceState(context)
        }

        fun syncServiceState(context: Context) {
            val appContext = context.applicationContext
            val limit80 = isChargeLimit80Enabled(appContext)
            val deepDoze = isAggressiveDozeEnabled(appContext)
            val rootGranted = RootBridge.status.value == RootStatus.GRANTED

            val intent = Intent(appContext, OxiedPowerGuardService::class.java)
            if ((limit80 || deepDoze) && rootGranted) {
                appContext.startForegroundService(intent)
            } else {
                appContext.stopService(intent)
                restoreNormalPowerState()
            }
        }

        private fun restoreNormalPowerState() {
            if (RootBridge.status.value == RootStatus.GRANTED) {
                restoreScope.launch {
                    RootBridge.setChargingEnabled(true)
                    RootBridge.setDeepDoze(false)
                }
            }
        }
    }
}
