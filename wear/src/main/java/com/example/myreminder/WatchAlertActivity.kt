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
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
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

        val density = resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(14), dp(20), dp(14), dp(24))
        }

        val badge = TextView(this).apply {
            text = "REMIND"
            textSize = 10f
            letterSpacing = 0.14f
            setTextColor(Color.parseColor("#93C5FD"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(4))
        }

        val titleView = TextView(this).apply {
            text = title
            textSize = 19f
            setTextColor(Color.parseColor("#F8FAFC"))
            gravity = Gravity.CENTER
            setPadding(dp(6), 0, dp(6), dp(14))
        }

        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val snoozeBtn = makeActionIconButton(
            contentDesc = "Snooze",
            bgHex = "#1D4ED8",
            tintHex = "#EFF6FF",
            sizePx = dp(58),
            glyph = "Z"
        ).apply {
            setOnClickListener {
                sendWearMessage(WearAlertProtocol.PATH_ALERT_SNOOZE)
                stopAlertService()
                closeScreen()
            }
        }

        val completeBtn = makeActionIconButton(
            contentDesc = "Complete",
            bgHex = "#15803D",
            tintHex = "#DCFCE7",
            sizePx = dp(58),
            glyph = "✓"
        ).apply {
            setOnClickListener {
                sendWearMessage(WearAlertProtocol.PATH_ALERT_COMPLETE)
                stopAlertService()
                closeScreen()
            }
        }

        val dismissBtn = makeActionIconButton(
            contentDesc = "Dismiss",
            bgHex = "#BE123C",
            tintHex = "#FFE4E6",
            sizePx = dp(58),
            glyph = "✕"
        ).apply {
            setOnClickListener {
                sendWearMessage(WearAlertProtocol.PATH_ALERT_DISMISS)
                stopAlertService()
                closeScreen()
            }
        }

        val spacing = dp(18)
        actionsRow.addView(snoozeBtn)
        actionsRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(spacing, 1) })
        actionsRow.addView(completeBtn)
        actionsRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(spacing, 1) })
        actionsRow.addView(dismissBtn)

        content.addView(badge)
        content.addView(titleView)
        content.addView(actionsRow)

        val scrollView = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            setBackgroundColor(Color.parseColor("#0B0F17"))
            addView(
                content,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        setContentView(scrollView)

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

    private fun makeActionIconButton(
        contentDesc: String,
        bgHex: String,
        tintHex: String,
        sizePx: Int,
        glyph: String
    ): ImageButton {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(bgHex))
        }
        val glyphBitmap = android.graphics.Bitmap.createBitmap(sizePx, sizePx, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(glyphBitmap)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(tintHex)
            textAlign = android.graphics.Paint.Align.CENTER
            textSize = sizePx * 0.44f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val yOffset = sizePx / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(glyph, sizePx / 2f, yOffset, paint)

        return ImageButton(this).apply {
            contentDescription = contentDesc
            background = bg
            setImageBitmap(glyphBitmap)
            scaleType = android.widget.ImageView.ScaleType.CENTER
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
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
