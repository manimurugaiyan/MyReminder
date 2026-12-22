package com.example.myreminder

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.gms.wearable.Wearable

class WatchAlertActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val alertId = intent.getStringExtra(WearAlertProtocol.KEY_ALERT_ID)
        val title = intent.getStringExtra(WearAlertProtocol.KEY_TITLE) ?: "Reminder"

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(24, 24, 24, 24)
        }
        val titleView = TextView(this).apply {
            text = title
            textSize = 18f
            gravity = Gravity.CENTER
        }
        val dismissBtn = Button(this).apply {
            text = "Dismiss"
            setOnClickListener {
                alertId?.let { id ->
                    Wearable.getNodeClient(this@WatchAlertActivity).connectedNodes
                        .addOnSuccessListener { nodes ->
                            val bytes = id.toByteArray(Charsets.UTF_8)
                            nodes.forEach { node ->
                                Wearable.getMessageClient(this@WatchAlertActivity)
                                    .sendMessage(node.id, WearAlertProtocol.PATH_ALERT_DISMISS, bytes)
                            }
                        }
                }
                startService(
                    Intent(this@WatchAlertActivity, WatchContinuousAlertService::class.java)
                        .setAction(WatchContinuousAlertService.ACTION_STOP)
                )
                finish()
            }
        }
        layout.addView(titleView)
        layout.addView(dismissBtn)
        setContentView(layout)
    }
}
