package com.aes.gcm.service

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
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.aes.gcm.R
import com.aes.gcm.data.ReadingRepository
import com.aes.gcm.ottai.OttaiBleReader
import com.aes.gcm.ottai.OttaiRegistry
import com.aes.gcm.source.DirectSensor
import com.aes.gcm.source.SensorNotification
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

        /**
         * For every tap that starts reading: from now on this phone has a sensor, also after "I no longer use a
         * sensor". Not for a restart by the phone, which is no word from the user.
         */
        fun startByTheUser(ctx: Context) {
            OttaiRegistry.sensorStartedByTheUser(ctx)
            start(ctx)
        }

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
    private val says = SensorNotification()

    // When the sensor stops nothing arrives, so the notification has to look at the clock itself: each minute, and
    // when the screen goes on, because the minutes do not count while the phone sleeps.
    private val main = Handler(Looper.getMainLooper())
    private val eachMinute = object : Runnable {
        override fun run() {
            updateNotification()
            main.postDelayed(this, 60_000L)
        }
    }
    private val screenOn = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = updateNotification()
    }
    private var shownText: String? = null
    private var stopped = false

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
        registerReceiver(screenOn, IntentFilter(Intent.ACTION_SCREEN_ON))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = notification(says.text(System.currentTimeMillis()))
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
        if (reader == null) {
            main.removeCallbacks(eachMinute)
            main.postDelayed(eachMinute, 60_000L)
            startReader()
        }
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
                DirectSensor.store(samples, System.currentTimeMillis(), onDone = ::updateNotification)?.let(says::reading)
                updateNotification()
            },
            onStatus = ::setStatus,
        ).also { it.start() }
    }

    private fun setStatus(s: String) {
        _status.value = s
        says.status(s)
        updateNotification()
    }

    @Synchronized
    private fun updateNotification() {
        val text = says.text(System.currentTimeMillis())
        if (stopped || text == shownText) return
        shownText = text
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
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }

    override fun onDestroy() {
        synchronized(this) { stopped = true }
        main.removeCallbacks(eachMinute)
        unregisterReceiver(screenOn)
        reader?.stop()
        reader = null
        super.onDestroy()
    }
}
