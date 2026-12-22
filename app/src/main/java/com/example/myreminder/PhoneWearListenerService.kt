package com.example.myreminder

import android.app.NotificationManager
import android.content.Intent
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService

class PhoneWearListenerService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        val alertId = String(messageEvent.data, Charsets.UTF_8)
        when (messageEvent.path) {
            WearAlertProtocol.PATH_ALERT_DISMISS,
            WearAlertProtocol.PATH_ALERT_SNOOZE -> {
                stopService(Intent(this, WatchAlertService::class.java))
                val nm = getSystemService(NotificationManager::class.java)
                alertId.toIntOrNull()?.let { id -> nm.cancel(id) }
            }
        }
    }
}
