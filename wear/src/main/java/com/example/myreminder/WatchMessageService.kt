package com.example.myreminder

import android.content.Intent
import androidx.core.content.ContextCompat
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import org.json.JSONObject

class WatchMessageService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        when (messageEvent.path) {
            WearAlertProtocol.PATH_ALERT_TRIGGER -> {
                val json = JSONObject(String(messageEvent.data, Charsets.UTF_8))
                val intent = Intent(this, WatchContinuousAlertService::class.java).apply {
                    action = WatchContinuousAlertService.ACTION_START
                    putExtra(WearAlertProtocol.KEY_ALERT_ID, json.getString(WearAlertProtocol.KEY_ALERT_ID))
                    putExtra(WearAlertProtocol.KEY_TITLE, json.optString(WearAlertProtocol.KEY_TITLE, "Reminder"))
                    putExtra(WearAlertProtocol.KEY_REPEAT_MS, json.optLong(WearAlertProtocol.KEY_REPEAT_MS, 15_000L))
                }
                ContextCompat.startForegroundService(this, intent)
            }
            WearAlertProtocol.PATH_ALERT_DISMISS -> {
                val alertId = String(messageEvent.data, Charsets.UTF_8)
                val intent = Intent(this, WatchContinuousAlertService::class.java).apply {
                    action = WatchContinuousAlertService.ACTION_STOP
                    putExtra(WearAlertProtocol.KEY_ALERT_ID, alertId)
                }
                startService(intent)
            }
        }
    }
}
