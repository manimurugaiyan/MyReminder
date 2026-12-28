package com.example.myreminder

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class AlertBackgroundPreset(
    val label: String,
    val startColor: Color,
    val endColor: Color
) {
    AURORA("Aurora Dusk", Color(0xFF0D2B36), Color(0xFF8D7B47)),
    MIDNIGHT("Midnight Blue", Color(0xFF0F172A), Color(0xFF1E3A8A)),
    FOREST("Deep Forest", Color(0xFF0B291E), Color(0xFF1F6E4A)),
    CRIMSON("Warm Ember", Color(0xFF2B1117), Color(0xFF7F1D1D)),
    OBSIDIAN("Classic Dark", Color(0xFF121212), Color(0xFF262626));

    companion object {
        fun fromKey(key: String?): AlertBackgroundPreset =
            entries.firstOrNull { it.name.equals(key, ignoreCase = true) } ?: AURORA
    }
}

object AlertPreferences {
    private const val PREFS_NAME = "myreminder_alert_prefs"
    private const val KEY_RINGTONE_URI = "ringtone_uri"
    private const val KEY_VIBRATION_INDEX = "vibration_index"
    private const val KEY_WATCH_PULSE = "watch_pulse_enabled"
    private const val KEY_COMPLETED_RETENTION_DAYS = "completed_retention_days"
    private const val KEY_RECYCLE_RETENTION_DAYS = "recycle_retention_days"
    private const val KEY_WIDGET_THEME = "widget_theme_key"
    private const val KEY_DEFAULT_ALERT_STRENGTH = "default_alert_strength"
    private const val KEY_SHOW_PRESET_TIMES = "show_preset_times"
    private const val KEY_SHOW_PRESET_PLACES = "show_preset_places"
    private const val KEY_ALERT_BG_PRESET = "alert_bg_preset"
    private const val KEY_ALERT_BG_IMAGE_URI = "alert_bg_image_uri"
    private const val KEY_ALL_DAY_HOUR = "all_day_alert_hour"
    private const val KEY_ALL_DAY_MINUTE = "all_day_alert_minute"

    val VIBRATION_LABELS = listOf(
        "Standard Pulse",
        "Heartbeat",
        "Long Urgent",
        "Rapid Buzz",
        "No Vibration"
    )

    private val VIBRATION_PATTERNS: List<LongArray?> = listOf(
        longArrayOf(0, 500, 400, 500),
        longArrayOf(0, 200, 150, 200, 700),
        longArrayOf(0, 1000, 400, 1000),
        longArrayOf(0, 150, 120, 150, 120, 150, 600),
        null
    )

    private var previewPlayer: MediaPlayer? = null
    private var previewVibrator: Vibrator? = null
    private val previewHandler = Handler(Looper.getMainLooper())

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getRingtoneUri(context: Context): Uri? {
        val raw = prefs(context).getString(KEY_RINGTONE_URI, null)
        return when {
            raw == null -> RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
            raw.isEmpty() -> null
            else -> Uri.parse(raw)
        }
    }

    fun setRingtoneUri(context: Context, uri: Uri?) {
        prefs(context).edit().putString(KEY_RINGTONE_URI, uri?.toString() ?: "").apply()
    }

    fun getRingtoneTitle(context: Context): String {
        val uri = getRingtoneUri(context) ?: return "Silent"
        return try {
            val ringtone = RingtoneManager.getRingtone(context, uri)
            ringtone?.getTitle(context)?.takeIf { it.isNotBlank() } ?: "Default Alarm"
        } catch (_: Exception) {
            "Default Alarm"
        }
    }

    fun getVibrationIndex(context: Context): Int =
        prefs(context).getInt(KEY_VIBRATION_INDEX, 0).coerceIn(0, VIBRATION_LABELS.lastIndex)

    fun setVibrationIndex(context: Context, index: Int) {
        prefs(context).edit().putInt(KEY_VIBRATION_INDEX, index.coerceIn(0, VIBRATION_LABELS.lastIndex)).apply()
    }

    fun getVibrationPattern(context: Context): LongArray? =
        VIBRATION_PATTERNS.getOrNull(getVibrationIndex(context))

    fun isWatchPulseEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_WATCH_PULSE, true)

    fun setWatchPulseEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_WATCH_PULSE, enabled).apply()
    }

    fun getCompletedRetentionDays(context: Context): Int =
        prefs(context).getInt(KEY_COMPLETED_RETENTION_DAYS, 30)

    fun setCompletedRetentionDays(context: Context, days: Int) {
        prefs(context).edit().putInt(KEY_COMPLETED_RETENTION_DAYS, days).apply()
    }

    fun getRecycleRetentionDays(context: Context): Int =
        prefs(context).getInt(KEY_RECYCLE_RETENTION_DAYS, 30)

    fun setRecycleRetentionDays(context: Context, days: Int) {
        prefs(context).edit().putInt(KEY_RECYCLE_RETENTION_DAYS, days).apply()
    }

    fun getWidgetThemeKey(context: Context): String =
        prefs(context).getString(KEY_WIDGET_THEME, "BLUE") ?: "BLUE"

    fun setWidgetThemeKey(context: Context, key: String) {
        prefs(context).edit().putString(KEY_WIDGET_THEME, key).apply()
    }

    fun getDefaultAlertStrength(context: Context): AlertStrength {
        val raw = prefs(context).getString(KEY_DEFAULT_ALERT_STRENGTH, null)
        return AlertStrength.fromName(raw ?: AlertStrength.STRONG.name)
    }

    fun setDefaultAlertStrength(context: Context, strength: AlertStrength) {
        prefs(context).edit().putString(KEY_DEFAULT_ALERT_STRENGTH, strength.name).apply()
    }

    fun isShowPresetTimes(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHOW_PRESET_TIMES, true)

    fun setShowPresetTimes(context: Context, show: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_PRESET_TIMES, show).apply()
    }

    fun isShowPresetPlaces(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHOW_PRESET_PLACES, true)

    fun setShowPresetPlaces(context: Context, show: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_PRESET_PLACES, show).apply()
    }

    fun getAlertBackgroundPreset(context: Context): AlertBackgroundPreset =
        AlertBackgroundPreset.fromKey(prefs(context).getString(KEY_ALERT_BG_PRESET, null))

    fun setAlertBackgroundPreset(context: Context, preset: AlertBackgroundPreset) {
        prefs(context).edit()
            .putString(KEY_ALERT_BG_PRESET, preset.name)
            .remove(KEY_ALERT_BG_IMAGE_URI)
            .apply()
    }

    fun getAlertBackgroundImageUri(context: Context): String? =
        prefs(context).getString(KEY_ALERT_BG_IMAGE_URI, null)?.takeIf { it.isNotBlank() }

    fun setAlertBackgroundImageUri(context: Context, uri: String?) {
        prefs(context).edit().putString(KEY_ALERT_BG_IMAGE_URI, uri ?: "").apply()
    }

    fun getAllDayAlertHour(context: Context): Int =
        prefs(context).getInt(KEY_ALL_DAY_HOUR, 9).coerceIn(0, 23)

    fun getAllDayAlertMinute(context: Context): Int =
        prefs(context).getInt(KEY_ALL_DAY_MINUTE, 0).coerceIn(0, 59)

    fun setAllDayAlertTime(context: Context, hour: Int, minute: Int) {
        prefs(context).edit()
            .putInt(KEY_ALL_DAY_HOUR, hour.coerceIn(0, 23))
            .putInt(KEY_ALL_DAY_MINUTE, minute.coerceIn(0, 59))
            .apply()
    }

    fun formatAllDayAlertTime(context: Context): String {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, getAllDayAlertHour(context))
            set(Calendar.MINUTE, getAllDayAlertMinute(context))
        }
        val timeText = SimpleDateFormat("h:mm a", Locale.getDefault()).format(cal.time)
        return "Day of reminder at $timeText"
    }

    fun applyAllDayTime(context: Context, dateMillis: Long): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = dateMillis
            set(Calendar.HOUR_OF_DAY, getAllDayAlertHour(context))
            set(Calendar.MINUTE, getAllDayAlertMinute(context))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    fun toJson(context: Context): JSONObject {
        val rawRingtone = prefs(context).getString(KEY_RINGTONE_URI, null)
        return JSONObject().apply {
            put(KEY_RINGTONE_URI, rawRingtone ?: JSONObject.NULL)
            put(KEY_VIBRATION_INDEX, getVibrationIndex(context))
            put(KEY_WATCH_PULSE, isWatchPulseEnabled(context))
            put(KEY_COMPLETED_RETENTION_DAYS, getCompletedRetentionDays(context))
            put(KEY_RECYCLE_RETENTION_DAYS, getRecycleRetentionDays(context))
            put(KEY_WIDGET_THEME, getWidgetThemeKey(context))
            put(KEY_DEFAULT_ALERT_STRENGTH, getDefaultAlertStrength(context).name)
            put(KEY_SHOW_PRESET_TIMES, isShowPresetTimes(context))
            put(KEY_SHOW_PRESET_PLACES, isShowPresetPlaces(context))
            put(KEY_ALERT_BG_PRESET, getAlertBackgroundPreset(context).name)
            put(KEY_ALERT_BG_IMAGE_URI, getAlertBackgroundImageUri(context) ?: JSONObject.NULL)
            put(KEY_ALL_DAY_HOUR, getAllDayAlertHour(context))
            put(KEY_ALL_DAY_MINUTE, getAllDayAlertMinute(context))
        }
    }

    fun fromJson(context: Context, obj: JSONObject?) {
        if (obj == null) return
        val editor = prefs(context).edit()
        if (obj.has(KEY_RINGTONE_URI)) {
            if (obj.isNull(KEY_RINGTONE_URI)) {
                editor.remove(KEY_RINGTONE_URI)
            } else {
                editor.putString(KEY_RINGTONE_URI, obj.optString(KEY_RINGTONE_URI, ""))
            }
        }
        if (obj.has(KEY_VIBRATION_INDEX)) {
            editor.putInt(KEY_VIBRATION_INDEX, obj.optInt(KEY_VIBRATION_INDEX, 0).coerceIn(0, VIBRATION_LABELS.lastIndex))
        }
        if (obj.has(KEY_WATCH_PULSE)) {
            editor.putBoolean(KEY_WATCH_PULSE, obj.optBoolean(KEY_WATCH_PULSE, true))
        }
        if (obj.has(KEY_COMPLETED_RETENTION_DAYS)) {
            editor.putInt(KEY_COMPLETED_RETENTION_DAYS, obj.optInt(KEY_COMPLETED_RETENTION_DAYS, 30))
        }
        if (obj.has(KEY_RECYCLE_RETENTION_DAYS)) {
            editor.putInt(KEY_RECYCLE_RETENTION_DAYS, obj.optInt(KEY_RECYCLE_RETENTION_DAYS, 30))
        }
        if (obj.has(KEY_WIDGET_THEME)) {
            editor.putString(KEY_WIDGET_THEME, obj.optString(KEY_WIDGET_THEME, "BLUE"))
        }
        if (obj.has(KEY_DEFAULT_ALERT_STRENGTH)) {
            val strength = AlertStrength.fromName(obj.optString(KEY_DEFAULT_ALERT_STRENGTH, AlertStrength.STRONG.name))
            editor.putString(KEY_DEFAULT_ALERT_STRENGTH, strength.name)
        }
        if (obj.has(KEY_SHOW_PRESET_TIMES)) {
            editor.putBoolean(KEY_SHOW_PRESET_TIMES, obj.optBoolean(KEY_SHOW_PRESET_TIMES, true))
        }
        if (obj.has(KEY_SHOW_PRESET_PLACES)) {
            editor.putBoolean(KEY_SHOW_PRESET_PLACES, obj.optBoolean(KEY_SHOW_PRESET_PLACES, true))
        }
        if (obj.has(KEY_ALERT_BG_PRESET)) {
            val preset = AlertBackgroundPreset.fromKey(obj.optString(KEY_ALERT_BG_PRESET, AlertBackgroundPreset.AURORA.name))
            editor.putString(KEY_ALERT_BG_PRESET, preset.name)
        }
        if (obj.has(KEY_ALERT_BG_IMAGE_URI)) {
            if (obj.isNull(KEY_ALERT_BG_IMAGE_URI)) {
                editor.remove(KEY_ALERT_BG_IMAGE_URI)
            } else {
                editor.putString(KEY_ALERT_BG_IMAGE_URI, obj.optString(KEY_ALERT_BG_IMAGE_URI, ""))
            }
        }
        if (obj.has(KEY_ALL_DAY_HOUR) || obj.has(KEY_ALL_DAY_MINUTE)) {
            val hour = obj.optInt(KEY_ALL_DAY_HOUR, getAllDayAlertHour(context)).coerceIn(0, 23)
            val minute = obj.optInt(KEY_ALL_DAY_MINUTE, getAllDayAlertMinute(context)).coerceIn(0, 59)
            editor.putInt(KEY_ALL_DAY_HOUR, hour)
            editor.putInt(KEY_ALL_DAY_MINUTE, minute)
        }
        editor.apply()
    }

    fun playTestAlert(context: Context) {
        stopTestAlert()
        if (AlarmScheduler.isDoNotDisturbActive(context)) return
        val uri = getRingtoneUri(context)
        if (uri != null) {
            try {
                previewPlayer = MediaPlayer().apply {
                    setDataSource(context, uri)
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    isLooping = true
                    prepare()
                    start()
                }
            } catch (_: Exception) {
            }
        }
        val pattern = getVibrationPattern(context)
        if (pattern != null) {
            val vib = getVibrator(context)
            previewVibrator = vib
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib?.vibrate(VibrationEffect.createWaveform(pattern, 0))
            } else {
                @Suppress("DEPRECATION")
                vib?.vibrate(pattern, 0)
            }
        }
        previewHandler.postDelayed({ stopTestAlert() }, 3000L)
    }

    fun stopTestAlert() {
        previewHandler.removeCallbacksAndMessages(null)
        try {
            previewPlayer?.stop()
            previewPlayer?.release()
        } catch (_: Exception) {
        }
        previewPlayer = null
        try {
            previewVibrator?.cancel()
        } catch (_: Exception) {
        }
        previewVibrator = null
    }

    fun getVibrator(context: Context): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }
}

object AlarmScheduler {
    const val CHANNEL_LIGHT = "reminder_light_v8"
    const val CHANNEL_MEDIUM = "reminder_medium_v8"
    const val CHANNEL_STRONG = "reminder_strong_v8"
    const val CHANNEL_WATCH_PULSE = "reminder_watch_pulse_v1"

    const val ACTION_FIRE_REMINDER = "com.example.myreminder.ACTION_FIRE_REMINDER"
    const val ACTION_SNOOZE = "com.example.myreminder.ACTION_SNOOZE"
    const val ACTION_DISMISS = "com.example.myreminder.ACTION_DISMISS"
    const val ACTION_WATCH_PULSE = "com.example.myreminder.ACTION_WATCH_PULSE"
    const val EXTRA_REMINDER_ID = "extra_reminder_id"

    private const val WATCH_PULSE_INTERVAL_MS = 8_000L
    private const val WATCH_PULSE_MAX_DURATION_MS = 60_000L

    private var activePlayer: MediaPlayer? = null
    private var activeVibrator: Vibrator? = null
    private var activeAlertReminderId: Long = -1L
    private var activePulseReminderId: Long = -1L
    private var pulseStartedAtMillis: Long = 0L
    private val watchdogHandler = Handler(Looper.getMainLooper())
    private val watchPulseHandler = Handler(Looper.getMainLooper())

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val ringtoneUri = AlertPreferences.getRingtoneUri(context)
        val alarmAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val notifAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val effectiveChannelSound: Uri? = ringtoneUri
        val effectiveChannelAttrs = if (ringtoneUri != null) alarmAttrs else null

        val light = NotificationChannel(
            CHANNEL_LIGHT,
            "Light Reminders",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Gentle reminder notifications"
            setBypassDnd(false)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 200)
            setSound(effectiveChannelSound, if (effectiveChannelSound != null) notifAttrs else null)
        }

        val medium = NotificationChannel(
            CHANNEL_MEDIUM,
            "Medium Reminders",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Standard reminder notifications"
            setBypassDnd(false)
            enableVibration(true)
            vibrationPattern = AlertPreferences.getVibrationPattern(context) ?: longArrayOf(0)
            setSound(effectiveChannelSound, if (effectiveChannelSound != null) notifAttrs else null)
        }

        val strong = NotificationChannel(
            CHANNEL_STRONG,
            "Strong Reminders",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "High-priority persistent reminder alerts"
            setBypassDnd(false)
            enableVibration(true)
            vibrationPattern = AlertPreferences.getVibrationPattern(context) ?: longArrayOf(0)
            setSound(effectiveChannelSound, effectiveChannelAttrs)
        }

        val watchPulse = NotificationChannel(
            CHANNEL_WATCH_PULSE,
            "Watch 8s Alert Pulse",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Repeats watch alert pulse every 8 seconds while active"
            setBypassDnd(false)
            enableVibration(true)
            vibrationPattern = AlertPreferences.getVibrationPattern(context) ?: longArrayOf(0, 350, 200, 350)
            setSound(null, null)
        }

        nm.createNotificationChannel(light)
        nm.createNotificationChannel(medium)
        nm.createNotificationChannel(strong)
        nm.createNotificationChannel(watchPulse)
    }

    fun isDoNotDisturbActive(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        val filter = nm.currentInterruptionFilter
        return filter != NotificationManager.INTERRUPTION_FILTER_ALL &&
            filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
    }

    fun isRingerSilentOrVibrate(context: Context): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return am.ringerMode != AudioManager.RINGER_MODE_NORMAL
    }

    fun scheduleReminder(context: Context, reminder: ReminderEntity) {
        val rawTrigger = reminder.triggerTimeMillis ?: return
        if (reminder.isCompleted || reminder.isDeleted) {
            cancelReminder(context, reminder.id)
            return
        }
        val triggerAt = if (reminder.isAllDay) {
            AlertPreferences.applyAllDayTime(context, rawTrigger)
        } else {
            rawTrigger
        }
        val now = System.currentTimeMillis()
        if (triggerAt <= now - 30_000L) {
            return
        }

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pending = buildTriggerPendingIntent(context, reminder.id, ACTION_FIRE_REMINDER)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            } else {
                val showIntent = PendingIntent.getActivity(
                    context,
                    reminder.id.toInt(),
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val info = AlarmManager.AlarmClockInfo(triggerAt, showIntent)
                alarmManager.setAlarmClock(info, pending)
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        }
    }

    fun snoozeReminder(context: Context, reminderId: Long, minutes: Int = 10) {
        stopAlertEffects(context, reminderId)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val triggerAt = System.currentTimeMillis() + minutes * 60_000L
        val pending = buildTriggerPendingIntent(context, reminderId, ACTION_FIRE_REMINDER)
        try {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        } catch (_: Exception) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        }
    }

    fun cancelReminder(context: Context, reminderId: Long) {
        stopAlertEffects(context, reminderId)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(buildTriggerPendingIntent(context, reminderId, ACTION_FIRE_REMINDER))
        alarmManager.cancel(buildTriggerPendingIntent(context, reminderId, ACTION_WATCH_PULSE))
    }

    private fun buildTriggerPendingIntent(context: Context, reminderId: Long, action: String): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            this.action = action
            putExtra(EXTRA_REMINDER_ID, reminderId)
        }
        val reqCode = ((reminderId * 31L) + action.hashCode()).toInt()
        return PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun postReminderNotification(context: Context, reminder: ReminderEntity, isPulseRepost: Boolean = false) {
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val dndActive = isDoNotDisturbActive(context)

        if (dndActive) {
            stopAlertEffects(context, reminder.id)
        }

        val strength = AlertStrength.fromName(reminder.alertStrength)
        val channelId = if (isPulseRepost) {
            CHANNEL_WATCH_PULSE
        } else {
            when (strength) {
                AlertStrength.LIGHT -> CHANNEL_LIGHT
                AlertStrength.MEDIUM -> CHANNEL_MEDIUM
                AlertStrength.STRONG -> CHANNEL_STRONG
            }
        }

        val openIntent = PendingIntent.getActivity(
            context,
            (reminder.id * 10 + 1).toInt(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(ReminderWidgetProvider.EXTRA_WIDGET_ACTION, ReminderWidgetProvider.ACTION_OPEN_DETAIL)
                putExtra(ReminderWidgetProvider.EXTRA_REMINDER_ID, reminder.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozeIntent = PendingIntent.getBroadcast(
            context,
            (reminder.id * 10 + 2).toInt(),
            Intent(context, AlarmReceiver::class.java).apply {
                action = ACTION_SNOOZE
                putExtra(EXTRA_REMINDER_ID, reminder.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = PendingIntent.getBroadcast(
            context,
            (reminder.id * 10 + 3).toInt(),
            Intent(context, AlarmReceiver::class.java).apply {
                action = ACTION_DISMISS
                putExtra(EXTRA_REMINDER_ID, reminder.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val deleteIntent = PendingIntent.getBroadcast(
            context,
            (reminder.id * 10 + 4).toInt(),
            Intent(context, AlarmReceiver::class.java).apply {
                action = ACTION_DISMISS
                putExtra(EXTRA_REMINDER_ID, reminder.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val timeText = reminder.triggerTimeMillis?.let {
            SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(it))
        } ?: ""

        val subtitle = buildString {
            if (!reminder.placeName.isNullOrBlank()) append(reminder.placeName)
            if (timeText.isNotEmpty()) {
                if (isNotEmpty()) append(" • ")
                append(timeText)
            }
            if (isEmpty()) append("Reminder alert")
        }

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(reminder.title.ifBlank { "Reminder" })
            .setContentText(subtitle)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(
                when (strength) {
                    AlertStrength.LIGHT -> NotificationCompat.PRIORITY_DEFAULT
                    AlertStrength.MEDIUM -> NotificationCompat.PRIORITY_HIGH
                    AlertStrength.STRONG -> NotificationCompat.PRIORITY_MAX
                }
            )
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .setDeleteIntent(deleteIntent)
            .addAction(android.R.drawable.ic_media_pause, "Snooze 10m", snoozeIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Dismiss", dismissIntent)

        if (strength == AlertStrength.STRONG && !isPulseRepost && !dndActive) {
            val fullScreenIntent = PendingIntent.getActivity(
                context,
                (reminder.id * 10 + 5).toInt(),
                Intent(context, FullScreenAlertActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                    putExtra(EXTRA_REMINDER_ID, reminder.id)
                    putExtra("title", reminder.title.ifBlank { "Reminder" })
                    putExtra("timeText", timeText)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.setFullScreenIntent(fullScreenIntent, true)
        }

        if (dndActive) {
            builder.setSilent(true)
        } else if (isPulseRepost && ringtoneUri != null) {
            builder.setSilent(true)
        }

        val notifId = reminder.id.toInt()
        if (isPulseRepost) {
            nm.cancel(notifId)
        }
        nm.notify(notifId, builder.build())

        if (!dndActive) {
            if (strength == AlertStrength.STRONG && !isPulseRepost) {
                startAlertEffects(context, reminder.id)
            }
            if (AlertPreferences.isWatchPulseEnabled(context)) {
                if (!isPulseRepost) {
                    activePulseReminderId = reminder.id
                    pulseStartedAtMillis = System.currentTimeMillis()
                    scheduleWatchPulseHandlerTick(context.applicationContext, reminder.id)
                }
                scheduleNextWatchPulseAlarm(context, reminder.id)
            }
        }
    }

    private fun scheduleWatchPulseHandlerTick(appContext: Context, reminderId: Long) {
        watchPulseHandler.removeCallbacksAndMessages(null)
        watchPulseHandler.postDelayed(object : Runnable {
            override fun run() {
                if (activePulseReminderId != reminderId) return
                if (!AlertPreferences.isWatchPulseEnabled(appContext) || isDoNotDisturbActive(appContext)) {
                    stopWatchPulse(appContext, reminderId)
                    return
                }
                val elapsed = System.currentTimeMillis() - pulseStartedAtMillis
                if (elapsed >= WATCH_PULSE_MAX_DURATION_MS) {
                    stopWatchPulse(appContext, reminderId)
                    return
                }
                val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                val stillActive = nm?.activeNotifications?.any { it.id == reminderId.toInt() } == true
                if (!stillActive) {
                    stopWatchPulse(appContext, reminderId)
                    return
                }
                triggerWatchPulseVibration(appContext)
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val rem = ReminderDatabase.getInstance(appContext).reminderDao().getReminderById(reminderId)
                        if (rem != null && !rem.isCompleted && !rem.isDeleted && !isDoNotDisturbActive(appContext)) {
                            postReminderNotification(appContext, rem, isPulseRepost = true)
                        }
                    } catch (_: Exception) {
                    }
                }
                scheduleNextWatchPulseAlarm(appContext, reminderId)
                watchPulseHandler.postDelayed(this, WATCH_PULSE_INTERVAL_MS)
            }
        }, WATCH_PULSE_INTERVAL_MS)
    }

    private fun triggerWatchPulseVibration(context: Context) {
        if (isDoNotDisturbActive(context)) return
        val pattern = AlertPreferences.getVibrationPattern(context) ?: longArrayOf(0, 350, 200, 350)
        val vib = AlertPreferences.getVibrator(context) ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(pattern, -1)
            }
        } catch (_: Exception) {
        }
    }

    private fun scheduleNextWatchPulseAlarm(context: Context, reminderId: Long) {
        if (isDoNotDisturbActive(context) || !AlertPreferences.isWatchPulseEnabled(context)) return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val nextPulseAt = System.currentTimeMillis() + WATCH_PULSE_INTERVAL_MS
        val pending = buildTriggerPendingIntent(context, reminderId, ACTION_WATCH_PULSE)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextPulseAt, pending)
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextPulseAt, pending)
            }
        } catch (_: Exception) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextPulseAt, pending)
        }
    }

    private fun stopWatchPulse(context: Context, reminderId: Long) {
        if (reminderId <= 0L || activePulseReminderId == reminderId) {
            watchPulseHandler.removeCallbacksAndMessages(null)
            activePulseReminderId = -1L
            pulseStartedAtMillis = 0L
        }
        if (reminderId > 0L) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            am?.cancel(buildTriggerPendingIntent(context, reminderId, ACTION_WATCH_PULSE))
        }
    }

    fun startAlertEffects(context: Context, reminderId: Long = -1L) {
        if (isDoNotDisturbActive(context)) {
            stopAlertEffects(context, reminderId)
            return
        }
        stopAlertEffects(context, -1L)
        activeAlertReminderId = reminderId

        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val ringerMode = am?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL

        if (ringerMode == AudioManager.RINGER_MODE_NORMAL) {
            val uri = AlertPreferences.getRingtoneUri(context)
            if (uri != null) {
                try {
                    val amStream = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    val streamVol = amStream?.getStreamVolume(AudioManager.STREAM_ALARM) ?: -1
                    val maxVol = amStream?.getStreamMaxVolume(AudioManager.STREAM_ALARM) ?: 1
                    val normVol = if (streamVol >= 0 && maxVol > 0) {
                        (streamVol.toFloat() / maxVol.toFloat()).coerceIn(0f, 1f)
                    } else {
                        1f
                    }
                    activePlayer = MediaPlayer().apply {
                        setDataSource(context, uri)
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ALARM)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                        setVolume(normVol, normVol)
                        isLooping = true
                        prepare()
                        start()
                    }
                } catch (_: Exception) {
                }
            }
        }

        if (ringerMode != AudioManager.RINGER_MODE_SILENT) {
            val pattern = AlertPreferences.getVibrationPattern(context)
            if (pattern != null) {
                val vib = AlertPreferences.getVibrator(context)
                activeVibrator = vib
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib?.vibrate(VibrationEffect.createWaveform(pattern, 0))
                } else {
                    @Suppress("DEPRECATION")
                    vib?.vibrate(pattern, 0)
                }
            }
        }

        if (reminderId > 0L) {
            startNotificationWatchdog(context.applicationContext, reminderId, System.currentTimeMillis())
        } else {
            watchdogHandler.postDelayed({ stopAlertEffects(context, -1L) }, WATCH_PULSE_MAX_DURATION_MS)
        }
    }

    private fun startNotificationWatchdog(appContext: Context, reminderId: Long, startedAt: Long) {
        watchdogHandler.postDelayed(object : Runnable {
            override fun run() {
                if (activeAlertReminderId != reminderId) return
                if (isDoNotDisturbActive(appContext)) {
                    stopAlertEffects(appContext, reminderId)
                    return
                }
                val elapsed = System.currentTimeMillis() - startedAt
                if (elapsed >= WATCH_PULSE_MAX_DURATION_MS) {
                    stopAlertEffects(appContext, reminderId)
                    return
                }
                val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                val stillPosted = nm?.activeNotifications?.any { it.id == reminderId.toInt() } == true
                if (!stillPosted) {
                    stopAlertEffects(appContext, reminderId)
                    return
                }
                watchdogHandler.postDelayed(this, 2_000L)
            }
        }, 2_000L)
    }

    fun stopAlertEffects(context: Context, reminderId: Long = -1L) {
        watchdogHandler.removeCallbacksAndMessages(null)
        activeAlertReminderId = -1L
        stopWatchPulse(context, reminderId)
        try {
            activePlayer?.stop()
            activePlayer?.release()
        } catch (_: Exception) {
        }
        activePlayer = null
        try {
            activeVibrator?.cancel()
        } catch (_: Exception) {
        }
        activeVibrator = null

        if (reminderId > 0L) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(reminderId.toInt())
        }
    }

    fun computeNextTriggerMillis(currentTriggerMillis: Long, rule: RepeatRule): Long? {
        if (rule.unit == RepeatUnit.NONE) return null
        val now = System.currentTimeMillis()
        val interval = rule.interval.coerceAtLeast(1)

        val cal = Calendar.getInstance().apply {
            timeInMillis = currentTriggerMillis
        }

        var safety = 0
        do {
            safety++
            when (rule.unit) {
                RepeatUnit.NONE -> return null
                RepeatUnit.MINUTE -> cal.add(Calendar.MINUTE, interval)
                RepeatUnit.HOUR -> cal.add(Calendar.HOUR_OF_DAY, interval)
                RepeatUnit.DAY -> cal.add(Calendar.DAY_OF_YEAR, interval)
                RepeatUnit.WEEK -> {
                    val days = rule.weekDays.filter { it in 1..7 }.sorted()
                    if (days.isEmpty()) {
                        cal.add(Calendar.WEEK_OF_YEAR, interval)
                    } else {
                        val currentDow = cal.get(Calendar.DAY_OF_WEEK)
                        val nextSameWeek = days.firstOrNull { it > currentDow }
                        if (nextSameWeek != null) {
                            cal.add(Calendar.DAY_OF_YEAR, nextSameWeek - currentDow)
                        } else {
                            val daysUntilNextCycle = (7 * interval) - (currentDow - days.first())
                            cal.add(Calendar.DAY_OF_YEAR, daysUntilNextCycle)
                        }
                    }
                }
                RepeatUnit.MONTH -> {
                    val origHour = cal.get(Calendar.HOUR_OF_DAY)
                    val origMin = cal.get(Calendar.MINUTE)
                    val origSec = cal.get(Calendar.SECOND)
                    when (rule.monthlyMode) {
                        MonthlyMode.DAY_OF_MONTH -> {
                            val desiredDay = cal.get(Calendar.DAY_OF_MONTH)
                            cal.set(Calendar.DAY_OF_MONTH, 1)
                            cal.add(Calendar.MONTH, interval)
                            val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
                            cal.set(Calendar.DAY_OF_MONTH, desiredDay.coerceAtMost(maxDay))
                        }
                        MonthlyMode.NTH_WEEKDAY -> {
                            val dow = cal.get(Calendar.DAY_OF_WEEK)
                            val nth = ((cal.get(Calendar.DAY_OF_MONTH) - 1) / 7) + 1
                            cal.set(Calendar.DAY_OF_MONTH, 1)
                            cal.add(Calendar.MONTH, interval)
                            setNthWeekdayOfMonth(cal, dow, nth)
                        }
                        MonthlyMode.SPECIFIC_DATES -> {
                            val dates = rule.specificMonthDates.filter { it in 1..31 }.sorted()
                            if (dates.isEmpty()) {
                                cal.add(Calendar.MONTH, interval)
                            } else {
                                val today = cal.get(Calendar.DAY_OF_MONTH)
                                val maxThisMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
                                val nextInMonth = dates.firstOrNull { it > today && it <= maxThisMonth }
                                if (nextInMonth != null) {
                                    cal.set(Calendar.DAY_OF_MONTH, nextInMonth)
                                } else {
                                    cal.set(Calendar.DAY_OF_MONTH, 1)
                                    cal.add(Calendar.MONTH, interval)
                                    val maxNext = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
                                    cal.set(Calendar.DAY_OF_MONTH, dates.first().coerceAtMost(maxNext))
                                }
                            }
                        }
                    }
                    cal.set(Calendar.HOUR_OF_DAY, origHour)
                    cal.set(Calendar.MINUTE, origMin)
                    cal.set(Calendar.SECOND, origSec)
                }
                RepeatUnit.YEAR -> {
                    val origHour = cal.get(Calendar.HOUR_OF_DAY)
                    val origMin = cal.get(Calendar.MINUTE)
                    val origSec = cal.get(Calendar.SECOND)
                    when (rule.yearlyMode) {
                        YearlyMode.DATE_OF_YEAR -> {
                            val desiredDay = cal.get(Calendar.DAY_OF_MONTH)
                            val desiredMonth = cal.get(Calendar.MONTH)
                            cal.set(Calendar.DAY_OF_MONTH, 1)
                            cal.add(Calendar.YEAR, interval)
                            cal.set(Calendar.MONTH, desiredMonth)
                            val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
                            cal.set(Calendar.DAY_OF_MONTH, desiredDay.coerceAtMost(maxDay))
                        }
                        YearlyMode.NTH_WEEKDAY_OF_MONTH -> {
                            val desiredMonth = cal.get(Calendar.MONTH)
                            val dow = cal.get(Calendar.DAY_OF_WEEK)
                            val nth = ((cal.get(Calendar.DAY_OF_MONTH) - 1) / 7) + 1
                            cal.set(Calendar.DAY_OF_MONTH, 1)
                            cal.add(Calendar.YEAR, interval)
                            cal.set(Calendar.MONTH, desiredMonth)
                            setNthWeekdayOfMonth(cal, dow, nth)
                        }
                        YearlyMode.SPECIFIC_MONTHS -> {
                            val desiredDay = cal.get(Calendar.DAY_OF_MONTH)
                            val months = rule.yearlyMonths.filter { it in 1..12 }.sorted()
                            if (months.isEmpty()) {
                                cal.add(Calendar.YEAR, interval)
                            } else {
                                val currentMonth1Based = cal.get(Calendar.MONTH) + 1
                                val nextMonth = months.firstOrNull { it > currentMonth1Based }
                                cal.set(Calendar.DAY_OF_MONTH, 1)
                                if (nextMonth != null) {
                                    cal.set(Calendar.MONTH, nextMonth - 1)
                                } else {
                                    cal.add(Calendar.YEAR, interval)
                                    cal.set(Calendar.MONTH, months.first() - 1)
                                }
                                val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
                                cal.set(Calendar.DAY_OF_MONTH, desiredDay.coerceAtMost(maxDay))
                            }
                        }
                    }
                    cal.set(Calendar.HOUR_OF_DAY, origHour)
                    cal.set(Calendar.MINUTE, origMin)
                    cal.set(Calendar.SECOND, origSec)
                }
            }
        } while (cal.timeInMillis <= now && safety < 500)

        val nextMillis = cal.timeInMillis
        if (rule.durationType == RepeatDurationType.UNTIL_DATE && rule.untilDateMillis != null) {
            if (nextMillis > rule.untilDateMillis + 86_400_000L) {
                return null
            }
        }
        return if (nextMillis > now) nextMillis else null
    }

    private fun setNthWeekdayOfMonth(cal: Calendar, dayOfWeek: Int, nth: Int) {
        cal.set(Calendar.DAY_OF_MONTH, 1)
        val firstDow = cal.get(Calendar.DAY_OF_WEEK)
        val offset = (dayOfWeek - firstDow + 7) % 7
        var targetDay = 1 + offset + (nth - 1) * 7
        val maxDay = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        while (targetDay > maxDay) {
            targetDay -= 7
        }
        cal.set(Calendar.DAY_OF_MONTH, targetDay.coerceAtLeast(1))
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reminderId = intent.getLongExtra(AlarmScheduler.EXTRA_REMINDER_ID, -1L)
        if (reminderId <= 0L) return

        when (intent.action) {
            AlarmScheduler.ACTION_DISMISS -> {
                AlarmScheduler.stopAlertEffects(context, reminderId)
                return
            }
            AlarmScheduler.ACTION_SNOOZE -> {
                AlarmScheduler.snoozeReminder(context, reminderId, 10)
                return
            }
            AlarmScheduler.ACTION_WATCH_PULSE -> {
                if (!AlertPreferences.isWatchPulseEnabled(context) || AlarmScheduler.isDoNotDisturbActive(context)) {
                    AlarmScheduler.stopAlertEffects(context, reminderId)
                    return
                }
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                val stillActive = nm?.activeNotifications?.any { it.id == reminderId.toInt() } == true
                if (!stillActive) {
                    AlarmScheduler.stopAlertEffects(context, reminderId)
                    return
                }

                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val dao = ReminderDatabase.getInstance(context).reminderDao()
                        val reminder = dao.getReminderById(reminderId)
                        if (reminder != null && !reminder.isCompleted && !reminder.isDeleted &&
                            !AlarmScheduler.isDoNotDisturbActive(context)
                        ) {
                            AlarmScheduler.postReminderNotification(context, reminder, isPulseRepost = true)
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }
        }

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = ReminderDatabase.getInstance(context).reminderDao()
                val reminder = dao.getReminderById(reminderId) ?: return@launch
                if (reminder.isCompleted || reminder.isDeleted) return@launch

                AlarmScheduler.postReminderNotification(context, reminder, isPulseRepost = false)

                val converters = Converters()
                val rule = converters.jsonToRepeatRule(reminder.repeatRuleJson)
                val baseTrigger = reminder.triggerTimeMillis ?: System.currentTimeMillis()
                val nextTrigger = AlarmScheduler.computeNextTriggerMillis(baseTrigger, rule)
                if (nextTrigger != null) {
                    val updated = reminder.copy(
                        triggerTimeMillis = nextTrigger,
                        lastModifiedMillis = System.currentTimeMillis()
                    )
                    dao.updateReminder(updated)
                    AlarmScheduler.scheduleReminder(context, updated)
                }
                ReminderWidgetProvider.notifyAllWidgets(context)
            } finally {
                pendingResult.finish()
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != "android.intent.action.QUICKBOOT_POWERON"
        ) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = ReminderDatabase.getInstance(context).reminderDao()
                val all = dao.getAllScheduledRemindersSync()
                val now = System.currentTimeMillis()
                all.forEach { reminder ->
                    val trig = reminder.triggerTimeMillis ?: return@forEach
                    if (!reminder.isCompleted && !reminder.isDeleted && trig > now) {
                        AlarmScheduler.scheduleReminder(context, reminder)
                    }
                }
                ReminderWidgetProvider.notifyAllWidgets(context)
            } finally {
                pendingResult.finish()
            }
        }
    }
}

class FullScreenAlertActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val reminderId = intent.getLongExtra(AlarmScheduler.EXTRA_REMINDER_ID, -1L)
        val title = intent.getStringExtra("title") ?: "Reminder"
        val timeText = intent.getStringExtra("timeText") ?: ""
        val bgPreset = AlertPreferences.getAlertBackgroundPreset(this)
        val bgImageUri = AlertPreferences.getAlertBackgroundImageUri(this)

        setContent {
            val customBitmap by produceState<android.graphics.Bitmap?>(initialValue = null, key1 = bgImageUri) {
                value = if (bgImageUri.isNullOrBlank()) null else {
                    withContext(Dispatchers.IO) {
                        try {
                            contentResolver.openInputStream(Uri.parse(bgImageUri))?.use { stream ->
                                BitmapFactory.decodeStream(stream)
                            }
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
            }

            MaterialTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(bgPreset.startColor, bgPreset.endColor)
                            )
                        )
                ) {
                    customBitmap?.let { bmp ->
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.45f))
                        )
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Spacer(modifier = Modifier.height(24.dp))
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Default.NotificationsActive,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(64.dp)
                            )
                            Spacer(modifier = Modifier.height(24.dp))
                            Text(
                                text = title,
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                textAlign = TextAlign.Center
                            )
                            if (timeText.isNotBlank()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = timeText,
                                    fontSize = 18.sp,
                                    color = Color.White.copy(alpha = 0.85f)
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    if (reminderId > 0L) {
                                        AlarmScheduler.snoozeReminder(this@FullScreenAlertActivity, reminderId, 10)
                                    } else {
                                        AlarmScheduler.stopAlertEffects(this@FullScreenAlertActivity, -1L)
                                    }
                                    finish()
                                },
                                shape = RoundedCornerShape(24.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(56.dp)
                            ) {
                                Text("Snooze 10m", color = Color.White, fontSize = 16.sp)
                            }
                            Button(
                                onClick = {
                                    AlarmScheduler.stopAlertEffects(this@FullScreenAlertActivity, reminderId)
                                    finish()
                                },
                                shape = RoundedCornerShape(24.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2962FF)),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(56.dp)
                            ) {
                                Text("Dismiss", color = Color.White, fontSize = 16.sp)
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        val reminderId = intent.getLongExtra(AlarmScheduler.EXTRA_REMINDER_ID, -1L)
        AlarmScheduler.stopAlertEffects(this, reminderId)
    }
}