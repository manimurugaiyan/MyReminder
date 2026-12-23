package com.example.myreminder

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.gms.wearable.Wearable

class WatchAlertActivity : Activity() {
    private var alertId: String? = null
    private var actionHandled = false
    private var receiverRegistered = false

    private val closeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_CLOSE_ALERT) {
                closeScreen()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == ACTION_CLOSE_ALERT) {
            closeScreen()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.decorView.setBackgroundColor(Color.parseColor("#0B0F17"))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        alertId = intent.getStringExtra(WearAlertProtocol.KEY_ALERT_ID)
        val title = intent.getStringExtra(WearAlertProtocol.KEY_TITLE) ?: "Reminder"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0B0F17"))
            setPadding(36, 36, 36, 36)
        }

        val titleView = TextView(this).apply {
            text = title
            textSize = 18f
            setTextColor(Color.parseColor("#F8FAFC"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 24)
        }

        val snoozeBtn = makeActionButton("Snooze 10m", "#1E293B", "#E2E8F0").apply {
            setOnClickListener {
                sendWearMessage(WearAlertProtocol.PATH_ALERT_SNOOZE)
                stopAlertService()
                closeScreen()
            }
        }

        val completeBtn = makeActionButton("Complete", "#14532D", "#DCFCE7").apply {
            setOnClickListener {
                sendWearMessage(WearAlertProtocol.PATH_ALERT_DISMISS)
                stopAlertService()
                closeScreen()
            }
        }

        val dismissBtn = makeActionButton("Dismiss", "#7F1D1D", "#FEE2E2").apply {
            setOnClickListener {
                sendWearMessage(WearAlertProtocol.PATH_ALERT_DISMISS)
                stopAlertService()
                closeScreen()
            }
        }

        root.addView(titleView)
        root.addView(snoozeBtn)
        root.addView(completeBtn)
        root.addView(dismissBtn)
        setContentView(root)

        val filter = IntentFilter(ACTION_CLOSE_ALERT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            applicationContext.registerReceiver(closeReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            applicationContext.registerReceiver(closeReceiver, filter)
        }
        receiverRegistered = true
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent?.action == ACTION_CLOSE_ALERT) {
            closeScreen()
        }
    }

    private fun closeScreen() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setTurnScreenOn(false)
        }
        try {
            finishAndRemoveTask()
        } catch (_: Exception) {
            finish()
        }
        try {
            moveTaskToBack(true)
        } catch (_: Exception) {
        }
    }

    private fun makeActionButton(label: String, bgHex: String, textHex: String): Button {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 36f
            setColor(Color.parseColor(bgHex))
        }
        return Button(this).apply {
            text = label
            textSize = 14f
            isAllCaps = false
            setTextColor(Color.parseColor(textHex))
            background = bg
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = 10
            }
        }
    }

    private fun sendWearMessage(path: String) {
        actionHandled = true
        val id = alertId ?: return
        val bytes = id.toByteArray(Charsets.UTF_8)
        Wearable.getNodeClient(this).connectedNodes.addOnSuccessListener { nodes ->
            nodes.forEach { node ->
                Wearable.getMessageClient(this).sendMessage(node.id, path, bytes)
            }
        }
    }

    private fun stopAlertService() {
        try {
            startService(
                Intent(this, WatchContinuousAlertService::class.java)
                    .setAction(WatchContinuousAlertService.ACTION_STOP)
            )
        } catch (_: Exception) {
        }
    }

    override fun onStop() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onStop()
        if (!isChangingConfigurations && !actionHandled) {
            closeScreen()
        }
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            try {
                applicationContext.unregisterReceiver(closeReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_CLOSE_ALERT = "com.example.myreminder.ACTION_CLOSE_WATCH_ALERT"
    }
}
