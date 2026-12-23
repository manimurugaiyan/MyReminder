package com.example.myreminder

import android.app.NotificationManager
import android.content.Intent
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

class PhoneWearListenerService : WearableListenerService() {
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
        }
    }
}
