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
import android.media.AudioAttributes
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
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
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastShakeMs = 0L
    private var timeoutJob: Job? = null

    /** Stops the alert if the watch is taken off while it is ringing. */
    private val wristListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (event.values[0] == 0f) stopAlert()
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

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
                val repeatMs = intent.getLongExtra(WearAlertProtocol.KEY_REPEAT_MS, 2_000L).coerceAtLeast(1_500L)
                acquireWakeLock()
                startForeground(NOTIFICATION_ID, buildNotification(title))
                registerShakeDismiss()
                startVibrationLoop(repeatMs)
                registerWristCheck()
                startTimeout()
            }
            ACTION_STOP -> stopAlert()
        }
        return START_NOT_STICKY
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(PowerManager::class.java)
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MyReminder:WearContinuousAlert").apply {
            setReferenceCounted(false)
            acquire(MAX_RUN_MS + 5_000L)
        }
    }

    private fun getVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private fun startVibrationLoop(repeatMs: Long) {
        pulseJob?.cancel()
        val vibrator = getVibrator()
        val effect = VibrationEffect.createWaveform(longArrayOf(0, 500, 200, 500), -1)

        pulseJob = scope.launch {
            while (isActive) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val attrs = VibrationAttributes.Builder()
                        .setUsage(VibrationAttributes.USAGE_ALARM)
                        .build()
                    vibrator?.vibrate(effect, attrs)
                } else {
                    @Suppress("DEPRECATION")
                    val audioAttrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(effect, audioAttrs)
                }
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

    private fun registerWristCheck() {
        val sm = sensorManager ?: return
        sm.unregisterListener(wristListener)
        WristState.sensor(sm)?.let { sm.registerListener(wristListener, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    /** Ends the watch alert after 1 minute. The reminder stays pending on the phone. */
    private fun startTimeout() {
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(MAX_RUN_MS)
            stopAlert()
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
        timeoutJob?.cancel()
        getVibrator()?.cancel()
        sensorManager?.unregisterListener(shakeListener)
        sensorManager?.unregisterListener(wristListener)
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        wakeLock = null
        activeAlertId = null
        sendBroadcast(
            Intent(WatchAlertActivity.ACTION_CLOSE_ALERT).setPackage(packageName)
        )
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(title: String): Notification {
        val channelId = "watch_alert_channel"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(channelId, "Watch Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                enableVibration(false)
            }
        )
        val dismissIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, WatchContinuousAlertService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText("Shake or tap Dismiss to stop")
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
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
        private const val MAX_RUN_MS = 60 * 1000L
    }
}
