package com.example.myreminder

import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

class PhoneWearListenerService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        val alertId = String(messageEvent.data, Charsets.UTF_8)
        when (messageEvent.path) {
            WearAlertProtocol.PATH_ALERT_DISMISS -> {
                // Stop WatchAlertService on phone so re-alerts cease immediately
                stopService(android.content.Intent(this, WatchAlertService::class.java))
                // Hook into your AlarmScheduler / NotificationManager cancel logic here using alertId
            }
            WearAlertProtocol.PATH_ALERT_SNOOZE -> {
                stopService(android.content.Intent(this, WatchAlertService::class.java))
                // Hook into your AlarmScheduler snooze logic here using alertId
            }
        }
    }
}
