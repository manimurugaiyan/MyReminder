package com.example.myreminder

import android.content.Context
import com.google.android.gms.wearable.Wearable
import org.json.JSONObject

class PhoneWearBridge(private val context: Context) {
    private val messageClient by lazy { Wearable.getMessageClient(context) }

    fun sendAlertToWatch(alertId: String, title: String, repeatMs: Long = 15_000L) {
        val payload = JSONObject()
            .put(WearAlertProtocol.KEY_ALERT_ID, alertId)
            .put(WearAlertProtocol.KEY_TITLE, title)
            .put(WearAlertProtocol.KEY_REPEAT_MS, repeatMs)
            .toString()
            .toByteArray(Charsets.UTF_8)

        Wearable.getNodeClient(context).connectedNodes.addOnSuccessListener { nodes ->
            nodes.forEach { node ->
                messageClient.sendMessage(node.id, WearAlertProtocol.PATH_ALERT_TRIGGER, payload)
            }
        }
    }

    fun sendDismissToWatch(alertId: String) {
        val payload = alertId.toByteArray(Charsets.UTF_8)
        Wearable.getNodeClient(context).connectedNodes.addOnSuccessListener { nodes ->
            nodes.forEach { node ->
                messageClient.sendMessage(node.id, WearAlertProtocol.PATH_ALERT_DISMISS, payload)
            }
        }
    }
}
