package com.example.myreminder

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.Wearable
import org.json.JSONObject

class PhoneWearBridge(private val context: Context) {
    private val messageClient by lazy { Wearable.getMessageClient(context) }

    fun sendAlertToWatch(alertId: String, title: String, repeatMs: Long = 2_000L) {
        val payload = JSONObject()
            .put(WearAlertProtocol.KEY_ALERT_ID, alertId)
            .put(WearAlertProtocol.KEY_TITLE, title)
            .put(WearAlertProtocol.KEY_REPEAT_MS, repeatMs)
            .toString()
            .toByteArray(Charsets.UTF_8)

        Wearable.getNodeClient(context).connectedNodes
            .addOnSuccessListener { nodes ->
                if (nodes.isEmpty()) {
                    Log.w(TAG, "No connected Wear nodes for alertId=$alertId")
                    return@addOnSuccessListener
                }
                nodes.forEach { node ->
                    messageClient.sendMessage(node.id, WearAlertProtocol.PATH_ALERT_TRIGGER, payload)
                        .addOnFailureListener { e ->
                            Log.e(TAG, "Failed to send alert to node=${node.displayName}", e)
                        }
                }
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to query connected Wear nodes", e)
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

    companion object {
        private const val TAG = "PhoneWearBridge"
    }
}
