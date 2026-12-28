package com.example.myreminder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps the watch alerting while an alert is unanswered.
 *
 * Handlers and alarms are paused by Android as soon as the phone's screen is off, which is why repeats used to
 * stop after one or two buzzes. A foreground service with a short-lived wake lock keeps the repeat timer running
 * until the alert is dismissed, snoozed, completed, or the time limit set in Settings is reached.
 */
class WatchAlertService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loopJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val reminderId = intent?.getLongExtra(AlarmScheduler.EXTRA_REMINDER_ID, -1L) ?: -1L
        startAsForeground()
        if (reminderId <= 0L) {
            stopSelf()
            return START_NOT_STICKY
        }
        loopJob?.cancel()
        acquireWakeLock()
        loopJob = scope.launch { repeatLoop(reminderId) }
        return START_NOT_STICKY
    }

    private fun startAsForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Watch alerting", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while MyReminder keeps alerting your watch"
                    setSound(null, null)
                    enableVibration(false)
                }
            )
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Alerting your watch")
            .setContentText("Dismiss the reminder to stop")
            .setOngoing(true)
            .setSilent(true)
            .setLocalOnly(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun acquireWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MyReminder:WatchAlert").apply {
                setReferenceCounted(false)
                // Safety cap so a stuck alert can never keep the phone awake for more than an hour.
                acquire(MAX_RUN_MS)
            }
        } catch (_: Exception) {
        }
    }

    private suspend fun repeatLoop(reminderId: Long) {
        val ctx = applicationContext
        val started = System.currentTimeMillis()
        while (scope.isActive && System.currentTimeMillis() - started < MAX_RUN_MS) {
            delay(AlertPreferences.getWatchPulseIntervalSec(ctx) * 1000L)
            if (!AlarmScheduler.shouldContinueWatchPulse(ctx, reminderId, recheckDelayMs = 1500L)) break
            try {
                val dao = ReminderDatabase.getInstance(ctx).reminderDao()
                val reminder = dao.getReminderById(reminderId)
                if (reminder == null || reminder.isCompleted || reminder.isDeleted) {
                    AlarmScheduler.stopAllWatchPulses(ctx, "the reminder was completed or deleted")
                    break
                }
                AlarmScheduler.triggerWatchPulseVibration(ctx, reminder.bypassDnd)
                AlarmScheduler.postReminderNotification(ctx, reminder, isPulseRepost = true)
            } catch (_: Exception) {
                // Keep trying on the next cycle.
            }
        }
        stopSelf()
    }

    override fun onDestroy() {
        loopJob?.cancel()
        scope.cancel()
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "watch_alert_service"
        private const val NOTIFICATION_ID = 424242
        private const val MAX_RUN_MS = 60 * 60 * 1000L

        /** Starts the repeat loop. Returns false if Android refused to start the service. */
        fun start(context: Context, reminderId: Long): Boolean {
            return try {
                val intent = Intent(context, WatchAlertService::class.java)
                    .putExtra(AlarmScheduler.EXTRA_REMINDER_ID, reminderId)
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (_: Exception) {
                false
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, WatchAlertService::class.java))
            } catch (_: Exception) {
            }
        }
    }
}
