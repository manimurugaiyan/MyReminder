package com.example.myreminder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.IBinder
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.pow
import kotlin.math.sqrt

class WatchContinuousAlertService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pulseJob: Job? = null
    private var activeAlertId: String? = null
    private var sensorManager: SensorManager? = null
    private var lastShakeMs = 0L

    private val shakeListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val gForce = sqrt(
                (event.values[0] / SensorManager.GRAVITY_EARTH).pow(2) +
                    (event.values[1] / SensorManager.GRAVITY_EARTH).pow(2) +
                    (event.values[2] / SensorManager.GRAVITY_EARTH).pow(2)
            )
            val now = SystemClock.elapsedRealtime()
            if (gForce > 2.7f && now - lastShakeMs > 1_200L) {
                lastShakeMs = now
                dismissAlert()
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                activeAlertId = intent.getStringExtra(WearAlertProtocol.KEY_ALERT_ID)
                val title = intent.getStringExtra(WearAlertProtocol.KEY_TITLE) ?: "Reminder"
                val repeatMs = intent.getLongExtra(WearAlertProtocol.KEY_REPEAT_MS, 15_000L).coerceAtLeast(3_000L)
                startForeground(NOTIFICATION_ID, buildNotification(title))
                registerShakeDismiss()
                startVibrationLoop(repeatMs)
            }
            ACTION_STOP -> stopAlert()
        }
        return START_NOT_STICKY
    }

    private fun startVibrationLoop(repeatMs: Long) {
        pulseJob?.cancel()
        val vibrator = getSystemService(Vibrator::class.java)
        pulseJob = scope.launch {
            while (isActive) {
                vibrator?.vibrate(
                    VibrationEffect.createWaveform(longArrayOf(0, 450, 250, 450), -1)
                )
                delay(repeatMs)
            }
        }
    }

    private fun registerShakeDismiss() {
        sensorManager = getSystemService(SensorManager::class.java).also { sm ->
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { accel ->
                sm.registerListener(shakeListener, accel, SensorManager.SENSOR_DELAY_UI)
            }
        }
    }

    private fun dismissAlert() {
        val alertId = activeAlertId ?: return
        Wearable.getNodeClient(this).connectedNodes.addOnSuccessListener { nodes ->
            val bytes = alertId.toByteArray(Charsets.UTF_8)
            nodes.forEach { node ->
                Wearable.getMessageClient(this)
                    .sendMessage(node.id, WearAlertProtocol.PATH_ALERT_DISMISS, bytes)
            }
        }
        stopAlert()
    }

    private fun stopAlert() {
        pulseJob?.cancel()
        sensorManager?.unregisterListener(shakeListener)
        activeAlertId = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(title: String): Notification {
        val channelId = "watch_alert_channel"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(channelId, "Watch Alerts", NotificationManager.IMPORTANCE_HIGH)
        )
        val dismissIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, WatchContinuousAlertService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .addAction(0, "Dismiss", dismissIntent)
            .build()
    }

    override fun onDestroy() {
        stopAlert()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.example.myreminder.ACTION_START_WATCH_ALERT"
        const val ACTION_STOP = "com.example.myreminder.ACTION_STOP_WATCH_ALERT"
        const val NOTIFICATION_ID = 9001
    }
}
