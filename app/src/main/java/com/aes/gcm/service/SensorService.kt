package com.aes.gcm.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.aes.gcm.R
import com.aes.gcm.data.Glucose
import com.aes.gcm.data.Reading
import com.aes.gcm.data.ReadingRepository
import com.aes.gcm.ottai.OttaiBleReader
import com.aes.gcm.ottai.OttaiRegistry
import com.aes.gcm.ui.MainActivity
import com.aes.gcm.util.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Foreground service that keeps the direct Ottai Bluetooth connection alive while the app is
 * closed. Shows the latest reading in its notification.
 */
class SensorService : Service() {

    companion object {
        private const val CHANNEL = "sensor"
        private const val NOTIFICATION_ID = 1
        private const val PREFS = "direct"
        private const val KEY_ENABLED = "enabled"

        private val _status = MutableStateFlow("Off")
        val status: StateFlow<String> = _status.asStateFlow()

        fun isEnabled(ctx: Context) = ctx.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

        fun start(ctx: Context) {
            ctx.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, true).apply()
            val i = Intent(ctx, SensorService::class.java)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, false).apply()
            ctx.stopService(Intent(ctx, SensorService::class.java))
            _status.value = "Off"
        }
    }

    private var reader: OttaiBleReader? = null
    private var lastText = "Starting…"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        ReadingRepository.init(this)
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Sensor connection", NotificationManager.IMPORTANCE_LOW),
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = notification("Starting…")
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
        if (reader == null) startReader()
        return START_STICKY
    }

    private fun startReader() {
        val id = OttaiRegistry.loadCurrentSensorId(this)
        val address = OttaiRegistry.loadCurrentAddress(this)
        val materials = id?.let { OttaiRegistry.loadMaterials(this, it) }
        if (id == null || address == null || (materials == null && !OttaiRegistry.isV3Pending(this, id))) {
            setStatus("No sensor set up. Sign in and tap Find my sensor.")
            stopSelf()
            return
        }
        reader = OttaiBleReader(
            this, id, address, materials,
            onSamples = { samples ->
                ReadingRepository.addAll(samples.map { Reading(it.timeMs, it.mgdl, null, "ottai-ble") })
                samples.maxByOrNull { it.timeMs }?.let {
                    lastText = "${Glucose.format(it.mgdl, Glucose.Unit.MGDL)} mg/dL"
                    updateNotification(lastText)
                }
            },
            onStatus = ::setStatus,
        ).also { it.start() }
    }

    private fun setStatus(s: String) {
        _status.value = s
        if (s != "Connected") updateNotification(s)
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this)
        return b.setSmallIcon(R.drawable.ic_stat_glucose)
            .setContentTitle("GCM Reader")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }

    override fun onDestroy() {
        reader?.stop()
        reader = null
        super.onDestroy()
    }
}
