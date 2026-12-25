package com.example.myreminder

import android.app.Activity
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            @Suppress("DEPRECATION")
            setTaskDescription(
                ActivityManager.TaskDescription(
                    "Reminder",
                    null,
                    Color.parseColor("#0B0F17")
                )
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        alertId = intent.getStringExtra(WearAlertProtocol.KEY_ALERT_ID)
        val title = intent.getStringExtra(WearAlertProtocol.KEY_TITLE) ?: "Reminder"

        val density = resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(26), dp(24), dp(26))
        }

        val badge = TextView(this).apply {
            text = "REMIND"
            textSize = 10f
            letterSpacing = 0.16f
            setTextColor(Color.parseColor("#93C5FD"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(4))
        }

        val titleView = TextView(this).apply {
            text = title
            textSize = 18f
            setTextColor(Color.parseColor("#F8FAFC"))
            gravity = Gravity.CENTER
            setPadding(dp(6), 0, dp(6), dp(14))
        }

        val snoozeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44)
            ).apply {
                leftMargin = dp(10)
                rightMargin = dp(10)
                bottomMargin = dp(12)
            }
        }

        val snoozeBtn = Button(this).apply {
            text = "Snooze"
            textSize = 14f
            isAllCaps = false
            setTextColor(Color.parseColor("#EFF6FF"))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(22).toFloat()
                setColor(Color.parseColor("#1D4ED8"))
            }
            layoutParams = LinearLayout.LayoutParams(
                0,
                dp(44),
                0.7f
            ).apply {
                marginEnd = dp(8)
            }
            setOnClickListener {
                sendWearMessage(WearAlertProtocol.PATH_ALERT_SNOOZE)
                stopAlertService()
                closeScreen()
            }
        }

        val deleteBtn = makeTrashAction(
            contentDesc = "Delete to Recycle",
            bgHex = "#7F1D1D",
            tintHex = "#FEE2E2",
            widthPx = dp(44),
            heightPx = dp(44),
            cornerRadiusPx = dp(22).toFloat()
        ).apply {
            layoutParams = LinearLayout.LayoutParams(
                0,
                dp(44),
                0.3f
            )
            setOnClickListener {
                sendWearMessage(WearAlertProtocol.PATH_ALERT_DELETE)
                stopAlertService()
                closeScreen()
            }
        }

        snoozeRow.addView(snoozeBtn)
        snoozeRow.addView(deleteBtn)

        val dualRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val completeBtn = makeCircularAction(
            contentDesc = "Complete",
            bgHex = "#15803D",
            tintHex = "#DCFCE7",
            sizePx = dp(56),
            glyph = "✓"
        ).apply {
            setOnClickListener {
                sendWearMessage(WearAlertProtocol.PATH_ALERT_COMPLETE)
                stopAlertService()
                closeScreen()
            }
        }

        val dismissBtn = makeCircularAction(
            contentDesc = "Dismiss",
            bgHex = "#BE123C",
            tintHex = "#FFE4E6",
            sizePx = dp(56),
            glyph = "✕"
        ).apply {
            setOnClickListener {
                sendWearMessage(WearAlertProtocol.PATH_ALERT_DISMISS)
                stopAlertService()
                closeScreen()
            }
            setOnLongClickListener {
                sendWearMessage(WearAlertProtocol.PATH_ALERT_DISMISS)
                stopAlertService()
                closeScreen()
                true
            }
        }

        val completeCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(completeBtn)
            addView(makeCaption("Done", dp(4)))
        }

        val dismissCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(dismissBtn)
            addView(makeCaption("Dismiss", dp(4)))
        }

        dualRow.addView(completeCol)
        dualRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(24), 1)
        })
        dualRow.addView(dismissCol)

        content.addView(badge)
        content.addView(titleView)
        content.addView(snoozeRow)
        content.addView(dualRow)

        val scrollView = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            isFocusable = true
            isFocusableInTouchMode = true
            setBackgroundColor(Color.parseColor("#0B0F17"))
            setOnGenericMotionListener { v, event ->
                if (event.action == MotionEvent.ACTION_SCROLL &&
                    event.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)
                ) {
                    val delta = -event.getAxisValue(MotionEvent.AXIS_SCROLL) *
                        ViewConfiguration.get(context).scaledVerticalScrollFactor
                    (v as ScrollView).smoothScrollBy(0, delta.toInt())
                    true
                } else {
                    false
                }
            }
            addView(
                content,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
        }
        setContentView(scrollView)
        scrollView.post { scrollView.requestFocus() }

        val filter = IntentFilter(ACTION_CLOSE_ALERT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            applicationContext.registerReceiver(closeReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            applicationContext.registerReceiver(closeReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun makeCaption(label: String, topMargin: Int): TextView = TextView(this).apply {
        text = label
        textSize = 11f
        setTextColor(Color.parseColor("#CBD5E1"))
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            this.topMargin = topMargin
        }
    }

    private fun makeTrashAction(
        contentDesc: String,
        bgHex: String,
        tintHex: String,
        widthPx: Int,
        heightPx: Int,
        cornerRadiusPx: Float
    ): ImageButton {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusPx
            setColor(Color.parseColor(bgHex))
        }
        val size = minOf(widthPx, heightPx).coerceAtLeast(24)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(tintHex)
            style = Paint.Style.STROKE
            strokeWidth = (size * 0.08f).coerceAtLeast(2f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val pad = size * 0.24f
        // Lid & handle
        canvas.drawLine(pad - size * 0.04f, pad + size * 0.05f, size - pad + size * 0.04f, pad + size * 0.05f, paint)
        canvas.drawLine(size * 0.40f, pad - size * 0.03f, size * 0.60f, pad - size * 0.03f, paint)
        // Bin body
        val top = pad + size * 0.12f
        val bottom = size - pad + size * 0.04f
        canvas.drawRect(pad, top, size - pad, bottom, paint)
        // Vertical slats
        canvas.drawLine(size * 0.42f, top + size * 0.09f, size * 0.42f, bottom - size * 0.09f, paint)
        canvas.drawLine(size * 0.58f, top + size * 0.09f, size * 0.58f, bottom - size * 0.09f, paint)

        return ImageButton(this).apply {
            contentDescription = contentDesc
            background = bg
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(4, 4, 4, 4)
        }
    }

    private fun makeCircularAction(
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
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(tintHex)
            textAlign = Paint.Align.CENTER
            textSize = sizePx * 0.44f
            typeface = Typeface.DEFAULT_BOLD
        }
        val yOffset = sizePx / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(glyph, sizePx / 2f, yOffset, paint)

        return ImageButton(this).apply {
            contentDescription = contentDesc
            background = bg
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent?.action == ACTION_CLOSE_ALERT) {
            closeScreen()
        }
    }

    private fun closeScreen() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.setBackgroundColor(Color.BLACK)
        try {
            finishAndRemoveTask()
        } catch (_: Exception) {
            try {
                finish()
            } catch (_: Exception) {
            }
        }
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            try {
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            } catch (_: Exception) {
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
