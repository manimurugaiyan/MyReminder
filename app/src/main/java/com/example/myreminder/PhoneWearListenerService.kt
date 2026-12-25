package com.example.myreminder

import android.app.NotificationManager
import android.content.Intent
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class PhoneWearListenerService : WearableListenerService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(messageEvent: MessageEvent) {
        val alertId = String(messageEvent.data, Charsets.UTF_8).trim()
        val reminderId = alertId.toLongOrNull() ?: -1L
        when (messageEvent.path) {
            WearAlertProtocol.PATH_ALERT_SNOOZE -> {
                stopService(Intent(this, WatchAlertService::class.java))
                if (reminderId > 0L) {
                    val snoozeMinutes = AlertPreferences.getSnoozeMinutes(this)
                    AlarmScheduler.snoozeReminder(this, reminderId, snoozeMinutes)
                    val nm = getSystemService(NotificationManager::class.java)
                    nm.cancel(reminderId.toInt())
                } else {
                    alertId.toIntOrNull()?.let { id ->
                        getSystemService(NotificationManager::class.java).cancel(id)
                    }
                }
            }
            WearAlertProtocol.PATH_ALERT_COMPLETE -> {
                stopService(Intent(this, WatchAlertService::class.java))
                if (reminderId > 0L) {
                    AlarmScheduler.cancelSnoozedNotification(this, reminderId)
                    AlarmScheduler.stopAlertEffects(this, reminderId)
                    ReminderLog.markResolved(this, reminderId, ReminderLog.COMPLETED, "Completed from watch")
                    val nm = getSystemService(NotificationManager::class.java)
                    nm.cancel(reminderId.toInt())
                    serviceScope.launch {
                        val db = ReminderDatabase.getInstance(applicationContext)
                        val existing = db.reminderDao().getReminderById(reminderId)
                        if (existing != null) {
                            db.reminderDao().updateReminder(
                                existing.copy(
                                    isCompleted = true,
                                    lastModifiedMillis = System.currentTimeMillis()
                                )
                            )
                        }
                    }
                } else {
                    alertId.toIntOrNull()?.let { id ->
                        getSystemService(NotificationManager::class.java).cancel(id)
                    }
                }
            }
            WearAlertProtocol.PATH_ALERT_DISMISS -> {
                stopService(Intent(this, WatchAlertService::class.java))
                if (reminderId > 0L) {
                    AlarmScheduler.cancelSnoozedNotification(this, reminderId)
                    AlarmScheduler.stopAlertEffects(this, reminderId)
                    ReminderLog.markResolved(this, reminderId, ReminderLog.DISMISSED, "Dismissed from watch")
                    val nm = getSystemService(NotificationManager::class.java)
                    nm.cancel(reminderId.toInt())
                } else {
                    alertId.toIntOrNull()?.let { id ->
                        getSystemService(NotificationManager::class.java).cancel(id)
                    }
                }
            }
            WearAlertProtocol.PATH_ALERT_DELETE -> {
                stopService(Intent(this, WatchAlertService::class.java))
                if (reminderId > 0L) {
                    AlarmScheduler.cancelReminder(applicationContext, reminderId)
                    AlarmScheduler.stopAlertEffects(applicationContext, reminderId)
                    ReminderLog.markResolved(applicationContext, reminderId, ReminderLog.DISMISSED, "Deleted to recycle from watch")
                    val nm = getSystemService(NotificationManager::class.java)
                    nm.cancel(reminderId.toInt())
                    serviceScope.launch {
                        val db = ReminderDatabase.getInstance(applicationContext)
                        val existing = db.reminderDao().getReminderById(reminderId)
                        if (existing != null) {
                            val now = System.currentTimeMillis()
                            db.reminderDao().updateReminder(
                                existing.copy(
                                    isDeleted = true,
                                    deletedAtMillis = now,
                                    lastModifiedMillis = now
                                )
                            )
                            ReminderWidgetProvider.notifyAllWidgets(applicationContext)
                        }
                    }
                } else {
                    alertId.toIntOrNull()?.let { id ->
                        getSystemService(NotificationManager::class.java).cancel(id)
                    }
                }
            }
        }
    }
}
