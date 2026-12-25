package com.example.myreminder

import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import org.json.JSONObject

class WatchMessageService : WearableListenerService() {
    override fun onMessageReceived(messageEvent: MessageEvent) {
        Log.d(TAG, "onMessageReceived path=${messageEvent.path}")
        when (messageEvent.path) {
            WearAlertProtocol.PATH_ALERT_TRIGGER -> {
                if (WristState.isOffWrist(this)) {
                    Log.d(TAG, "Watch is not on the wrist, alert skipped")
                    return
                }
                val json = JSONObject(String(messageEvent.data, Charsets.UTF_8))
                val alertId = json.optString(WearAlertProtocol.KEY_ALERT_ID, "")
                val title = json.optString(WearAlertProtocol.KEY_TITLE, "Reminder")
                val repeatMs = json.optLong(WearAlertProtocol.KEY_REPEAT_MS, 2_000L)

                val svcIntent = Intent(this, WatchContinuousAlertService::class.java).apply {
                    action = WatchContinuousAlertService.ACTION_START
                    putExtra(WearAlertProtocol.KEY_ALERT_ID, alertId)
                    putExtra(WearAlertProtocol.KEY_TITLE, title)
                    putExtra(WearAlertProtocol.KEY_REPEAT_MS, repeatMs)
                }
                try {
                    ContextCompat.startForegroundService(this, svcIntent)
                } catch (e: Exception) {
                    Log.w(TAG, "startForegroundService failed, falling back to startService", e)
                    startService(svcIntent)
                }

                val actIntent = Intent(this, WatchAlertActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    putExtra(WearAlertProtocol.KEY_ALERT_ID, alertId)
                    putExtra(WearAlertProtocol.KEY_TITLE, title)
                }
                try {
                    startActivity(actIntent)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to launch WatchAlertActivity", e)
                }
            }
            WearAlertProtocol.PATH_ALERT_DISMISS,
            WearAlertProtocol.PATH_ALERT_COMPLETE,
            WearAlertProtocol.PATH_ALERT_SNOOZE,
            WearAlertProtocol.PATH_ALERT_DELETE -> {
                val alertId = String(messageEvent.data, Charsets.UTF_8)
                val intent = Intent(this, WatchContinuousAlertService::class.java).apply {
                    action = WatchContinuousAlertService.ACTION_STOP
                    putExtra(WearAlertProtocol.KEY_ALERT_ID, alertId)
                }
                startService(intent)
                sendBroadcast(
                    Intent(WatchAlertActivity.ACTION_CLOSE_ALERT).setPackage(packageName)
                )
            }
        }
    }

    companion object {
        private const val TAG = "MyReminderWearMsg"
    }
}
