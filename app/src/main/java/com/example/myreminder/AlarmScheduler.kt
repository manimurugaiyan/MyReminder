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
    private const val KEY_LOG_RETENTION_DAYS = "log_retention_days"
    private const val KEY_WATCH_PULSE_INTERVAL_SEC = "watch_pulse_interval_sec"
    private const val KEY_WATCH_PULSE_DURATION_SEC = "watch_pulse_duration_sec"
    private const val KEY_SWIPE_DELETE_PERCENT = "swipe_delete_percent"
    private const val KEY_GROUP_MODE = "reminder_group_mode"
    private const val KEY_SNOOZE_MINUTES = "snooze_minutes"
    private const val KEY_ESCALATION_MINUTES = "escalation_minutes"
    private const val KEY_DISMISS_STOPS_ALL = "dismiss_stops_all_watch"
    private const val KEY_FOLLOW_DND = "follow_dnd"
    private const val KEY_DEFAULT_LEAD_MINUTES = "default_lead_minutes"
    private const val KEY_DEFAULT_LEADS = "default_leads"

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

    /** Seconds between repeated watch alerts (user configurable, 3-300). */
    fun getWatchPulseIntervalSec(context: Context): Int =
        prefs(context).getInt(KEY_WATCH_PULSE_INTERVAL_SEC, 8).coerceIn(3, 300)

    fun setWatchPulseIntervalSec(context: Context, seconds: Int) {
        prefs(context).edit().putInt(KEY_WATCH_PULSE_INTERVAL_SEC, seconds.coerceIn(3, 300)).apply()
    }

    /** How long the watch keeps being re-alerted, in seconds. 0 = until dismissed. */
    fun getWatchPulseDurationSec(context: Context): Int =
        prefs(context).getInt(KEY_WATCH_PULSE_DURATION_SEC, 60).coerceIn(0, 3600)

    fun setWatchPulseDurationSec(context: Context, seconds: Int) {
        prefs(context).edit().putInt(KEY_WATCH_PULSE_DURATION_SEC, seconds.coerceIn(0, 3600)).apply()
    }

    /** Category the home screen opens with; null means "All reminders". */
    fun getDefaultCategoryId(context: Context): Long? =
        prefs(context).getLong("home_default_category", 0L).takeIf { it != 0L }

    fun setDefaultCategoryId(context: Context, id: Long?) {
        prefs(context).edit().putLong("home_default_category", id ?: 0L).apply()
    }

    /** Percent of the card width that must be swiped left to move a reminder to Recycle. */
    fun getSwipeDeletePercent(context: Context): Int =
        prefs(context).getInt(KEY_SWIPE_DELETE_PERCENT, 60).coerceIn(20, 90)

    fun setSwipeDeletePercent(context: Context, percent: Int) {
        prefs(context).edit().putInt(KEY_SWIPE_DELETE_PERCENT, percent.coerceIn(20, 90)).apply()
    }

    /** Minutes used by the Snooze button on alerts (5-240, default 10). */
    fun getSnoozeMinutes(context: Context): Int =
        prefs(context).getInt(KEY_SNOOZE_MINUTES, 10).coerceIn(5, 240)

    fun setSnoozeMinutes(context: Context, minutes: Int) {
        prefs(context).edit().putInt(KEY_SNOOZE_MINUTES, minutes.coerceIn(5, 240)).apply()
    }

    /** Global heads-up alerts, minutes before a reminder is due (empty = only alert at the due time). */
    fun getDefaultLeads(context: Context): List<Int> {
        val p = prefs(context)
        val csv = p.getString(KEY_DEFAULT_LEADS, null)
        if (csv != null) return LeadTime.parse(csv) ?: emptyList()
        val legacy = p.getInt(KEY_DEFAULT_LEAD_MINUTES, 0)
        return if (legacy > 0) listOf(legacy) else emptyList()
    }

    fun setDefaultLeads(context: Context, leads: List<Int>) {
        prefs(context).edit().putString(KEY_DEFAULT_LEADS, LeadTime.format(leads)).apply()
    }

    /** When true (default) the app is silent while Do Not Disturb is on. When false it ignores Do Not Disturb. */
    fun isFollowDnd(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FOLLOW_DND, true)

    fun setFollowDnd(context: Context, follow: Boolean) {
        prefs(context).edit().putBoolean(KEY_FOLLOW_DND, follow).apply()
    }

    /** When true, dismissing, snoozing or completing one alert stops the watch repeats of every alert. */
    fun isDismissStopsAllWatchRepeats(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DISMISS_STOPS_ALL, true)

    fun setDismissStopsAllWatchRepeats(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DISMISS_STOPS_ALL, enabled).apply()
    }

    /** Minutes of no response before an alert is repeated as a Strong alert. 0 = off. */
    fun getEscalationMinutes(context: Context): Int =
        prefs(context).getInt(KEY_ESCALATION_MINUTES, 0).coerceIn(0, 120)

    fun setEscalationMinutes(context: Context, minutes: Int) {
        prefs(context).edit().putInt(KEY_ESCALATION_MINUTES, minutes.coerceIn(0, 120)).apply()
    }

    /** How the home list is grouped: NONE, DAY, WEEK, MONTH or YEAR (stored by name). */
    fun getGroupModeName(context: Context): String =
        prefs(context).getString(KEY_GROUP_MODE, "DAY") ?: "DAY"

    fun setGroupModeName(context: Context, name: String) {
        prefs(context).edit().putString(KEY_GROUP_MODE, name).apply()
    }

    fun getLogRetentionDays(context: Context): Int =
        prefs(context).getInt(KEY_LOG_RETENTION_DAYS, 30)

    fun setLogRetentionDays(context: Context, days: Int) {
        prefs(context).edit().putInt(KEY_LOG_RETENTION_DAYS, days).apply()
    }

    /**
     * Android notification channels are immutable once created, so a changed ringtone or
     * vibration pattern never reaches an existing channel. The channel ids include this
     * signature so every change of ringtone/vibration creates a fresh channel.
     */
    fun getChannelSignature(context: Context): String {
        val rawRingtone = prefs(context).getString(KEY_RINGTONE_URI, null) ?: "default"
        return Integer.toHexString("$rawRingtone|${getVibrationIndex(context)}|${isWatchPulseEnabled(context)}|${isFollowDnd(context)}".hashCode())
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
            put(KEY_LOG_RETENTION_DAYS, getLogRetentionDays(context))
            put(KEY_WATCH_PULSE_INTERVAL_SEC, getWatchPulseIntervalSec(context))
            put(KEY_WATCH_PULSE_DURATION_SEC, getWatchPulseDurationSec(context))
            put(KEY_SWIPE_DELETE_PERCENT, getSwipeDeletePercent(context))
            put(KEY_SNOOZE_MINUTES, getSnoozeMinutes(context))
            put(KEY_ESCALATION_MINUTES, getEscalationMinutes(context))
            put(KEY_DISMISS_STOPS_ALL, isDismissStopsAllWatchRepeats(context))
            put(KEY_FOLLOW_DND, isFollowDnd(context))
            put(KEY_DEFAULT_LEADS, LeadTime.format(getDefaultLeads(context)))
            put(KEY_GROUP_MODE, getGroupModeName(context))
            put(KEY_DEFAULT_LEAD_MINUTES, prefs(context).getInt(KEY_DEFAULT_LEAD_MINUTES, 0))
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
        if (obj.has(KEY_WATCH_PULSE_INTERVAL_SEC)) {
            editor.putInt(KEY_WATCH_PULSE_INTERVAL_SEC, obj.optInt(KEY_WATCH_PULSE_INTERVAL_SEC, 8).coerceIn(3, 300))
        }
        if (obj.has(KEY_WATCH_PULSE_DURATION_SEC)) {
            editor.putInt(KEY_WATCH_PULSE_DURATION_SEC, obj.optInt(KEY_WATCH_PULSE_DURATION_SEC, 60).coerceIn(0, 3600))
        }
        if (obj.has(KEY_SNOOZE_MINUTES)) {
            editor.putInt(KEY_SNOOZE_MINUTES, obj.optInt(KEY_SNOOZE_MINUTES, 10).coerceIn(5, 240))
        }
        if (obj.has(KEY_DEFAULT_LEADS)) {
            editor.putString(KEY_DEFAULT_LEADS, obj.optString(KEY_DEFAULT_LEADS, "0"))
        } else if (obj.has(KEY_DEFAULT_LEAD_MINUTES)) {
            editor.putString(KEY_DEFAULT_LEADS, LeadTime.format(listOf(obj.optInt(KEY_DEFAULT_LEAD_MINUTES, 0))))
        }
        if (obj.has(KEY_FOLLOW_DND)) {
            editor.putBoolean(KEY_FOLLOW_DND, obj.optBoolean(KEY_FOLLOW_DND, true))
        }
        if (obj.has(KEY_DISMISS_STOPS_ALL)) {
            editor.putBoolean(KEY_DISMISS_STOPS_ALL, obj.optBoolean(KEY_DISMISS_STOPS_ALL, true))
        }
        if (obj.has(KEY_ESCALATION_MINUTES)) {
            editor.putInt(KEY_ESCALATION_MINUTES, obj.optInt(KEY_ESCALATION_MINUTES, 0).coerceIn(0, 120))
        }
        if (obj.has(KEY_SWIPE_DELETE_PERCENT)) {
            editor.putInt(KEY_SWIPE_DELETE_PERCENT, obj.optInt(KEY_SWIPE_DELETE_PERCENT, 60).coerceIn(20, 90))
        }
        if (obj.has(KEY_LOG_RETENTION_DAYS)) {
            editor.putInt(KEY_LOG_RETENTION_DAYS, obj.optInt(KEY_LOG_RETENTION_DAYS, 30))
        }
        if (obj.has(KEY_GROUP_MODE)) {
            editor.putString(KEY_GROUP_MODE, obj.optString(KEY_GROUP_MODE, "NONE"))
        }
        if (obj.has(KEY_DEFAULT_LEAD_MINUTES)) {
            editor.putInt(KEY_DEFAULT_LEAD_MINUTES, obj.optInt(KEY_DEFAULT_LEAD_MINUTES, 0))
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
    const val CHANNEL_LIGHT = "reminder_light"
    const val CHANNEL_MEDIUM = "reminder_medium"
    const val CHANNEL_STRONG = "reminder_strong"
    const val CHANNEL_WATCH_PULSE = "reminder_watch_pulse"
    const val CHANNEL_ALARM_BYPASS_DND = "reminder_alarm_bypass_dnd"
    const val CHANNEL_ID_SILENT = "reminder_snooze_silent"

    fun bypassChannelId(context: Context): String {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val suffix = if (nm.isNotificationPolicyAccessGranted) "_dnd" else ""
        return channelIdFor(context, CHANNEL_ALARM_BYPASS_DND) + suffix
    }

    fun channelIdFor(context: Context, base: String): String =
        "${base}_${AlertPreferences.getChannelSignature(context)}"

    const val ACTION_FIRE_REMINDER = "com.example.myreminder.ACTION_FIRE_REMINDER"
    const val ACTION_SNOOZE_STATE_CHANGED = "com.example.myreminder.ACTION_SNOOZE_STATE_CHANGED"
    const val ACTION_SNOOZE = "com.example.myreminder.ACTION_SNOOZE"
    const val ACTION_DISMISS = "com.example.myreminder.ACTION_DISMISS"
    const val ACTION_WATCH_PULSE = "com.example.myreminder.ACTION_WATCH_PULSE"
    const val ACTION_COMPLETE = "com.example.myreminder.ACTION_COMPLETE"
    /** A snoozed alert ringing again. Kept separate so it never moves the repeat schedule. */
    const val ACTION_SNOOZE_FIRE = "com.example.myreminder.ACTION_SNOOZE_FIRE"
    const val ACTION_ESCALATE = "com.example.myreminder.ACTION_ESCALATE"
    const val ACTION_HEADS_UP = "com.example.myreminder.ACTION_HEADS_UP"
    const val EXTRA_HEADS_UP_SLOT = "extra_heads_up_slot"
    private const val HEADS_UP_ID_OFFSET = 0x20000000
    private const val HEADS_UP_SLOT_STEP = 0x00100000
    const val EXTRA_ESCALATION_COUNT = "extra_escalation_count"
    const val EXTRA_DISMISS_SOURCE = "extra_dismiss_source"

    /** Watch repeats alternate between two notification ids so the watch sees each one as a new notification. */
    const val ALT_NOTIFICATION_OFFSET = 0x40000000

    fun reminderIdFromNotificationId(notificationId: Int): Long =
        (if (notificationId >= ALT_NOTIFICATION_OFFSET) notificationId - ALT_NOTIFICATION_OFFSET else notificationId).toLong()
    private const val MAX_ESCALATIONS = 3
    const val EXTRA_REMINDER_ID = "extra_reminder_id"

    // Limit for the phone's own sound/vibration. The watch re-alert interval and duration are user settings.
    private const val WATCH_PULSE_MAX_DURATION_MS = 60_000L

    private var activePlayer: MediaPlayer? = null
    private var activeVibrator: Vibrator? = null
    private var activeAlertReminderId: Long = -1L
    private var activePulseReminderId: Long = -1L
    private var pulseStartedAtMillis: Long = 0L
    @Volatile private var repostInProgress: Boolean = false
    private val lastPostById = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    private val watchdogHandler = Handler(Looper.getMainLooper())
    private val watchPulseHandler = Handler(Looper.getMainLooper())

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val followDnd = AlertPreferences.isFollowDnd(context)
        val ringtoneUri = AlertPreferences.getRingtoneUri(context)
        val vibPattern = AlertPreferences.getVibrationPattern(context)
        val alarmAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val notifAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        // With "No Vibration" the phone must stay quiet, but a notification only reaches the watch as an
        // alert if it counts as alerting. A 1 ms vibration is imperceptible on the phone and keeps the watch alerts working.
        val alertPattern: LongArray? = vibPattern
            ?: if (AlertPreferences.isWatchPulseEnabled(context)) longArrayOf(0, 1) else null

        val lightId = channelIdFor(context, CHANNEL_LIGHT)
        val mediumId = channelIdFor(context, CHANNEL_MEDIUM)
        val strongId = channelIdFor(context, CHANNEL_STRONG)
        val pulseId = channelIdFor(context, CHANNEL_WATCH_PULSE)
        val bypassId = bypassChannelId(context)

        val light = NotificationChannel(
            lightId,
            "Light Reminders",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Gentle reminder notifications"
            setBypassDnd(!followDnd)
            if (vibPattern != null) {
                enableVibration(true)
                this.vibrationPattern = longArrayOf(0, 200)
            } else {
                enableVibration(false)
            }
            if (ringtoneUri != null) setSound(ringtoneUri, notifAttrs) else setSound(null, null)
        }

        val medium = NotificationChannel(
            mediumId,
            "Medium Reminders",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Standard reminder notifications"
            setBypassDnd(!followDnd)
            if (alertPattern != null) {
                enableVibration(true)
                this.vibrationPattern = alertPattern
            } else {
                enableVibration(false)
            }
            if (ringtoneUri != null) setSound(ringtoneUri, notifAttrs) else setSound(null, null)
        }

        val strong = NotificationChannel(
            strongId,
            "Strong Reminders",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "High-priority persistent reminder alerts"
            setBypassDnd(!followDnd)
            if (alertPattern != null) {
                enableVibration(true)
                this.vibrationPattern = alertPattern
            } else {
                enableVibration(false)
            }
            if (ringtoneUri != null) setSound(ringtoneUri, alarmAttrs) else setSound(null, null)
        }

        val watchPulse = NotificationChannel(
            pulseId,
            "Watch 8s Alert Pulse",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Repeats watch alert pulse every 8 seconds while active"
            setBypassDnd(!followDnd)
            // "No Vibration" means the phone stays quiet; the repeated re-post is what alerts the watch.
            if (alertPattern != null) {
                enableVibration(true)
                this.vibrationPattern = alertPattern
            } else {
                enableVibration(false)
            }
            setSound(null, null)
        }

        nm.createNotificationChannel(light)
        nm.createNotificationChannel(medium)
        nm.createNotificationChannel(strong)
        nm.createNotificationChannel(watchPulse)

        val bypassDnd = NotificationChannel(
            bypassId,
            "Alarm Reminders (Bypass DND)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Reminders marked to ring/vibrate even during Do Not Disturb"
            setBypassDnd(true)
            if (alertPattern != null) {
                enableVibration(true)
                this.vibrationPattern = alertPattern
            } else {
                enableVibration(false)
            }
            if (ringtoneUri != null) setSound(ringtoneUri, alarmAttrs) else setSound(null, null)
        }

        nm.createNotificationChannel(bypassDnd)

        // Remove channels left over from earlier ringtone/vibration settings (and old v8 ids).
        val currentIds = setOf(lightId, mediumId, strongId, pulseId, bypassId)
        val bases = listOf(CHANNEL_LIGHT, CHANNEL_MEDIUM, CHANNEL_STRONG, CHANNEL_WATCH_PULSE, CHANNEL_ALARM_BYPASS_DND)
        try {
            nm.notificationChannels
                .filter { ch -> ch.id !in currentIds && bases.any { base -> ch.id.startsWith("${base}_") } }
                .forEach { ch -> nm.deleteNotificationChannel(ch.id) }
        } catch (_: Exception) {
        }
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID_SILENT, "Snoozed reminders", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Silent status notification showing when a snoozed reminder will fire next"
                setSound(null, null)
                enableVibration(false)
            }
        )
    }

    /**
     * True while the alert notification is on screen. Also true for a moment after we post or
     * re-post it, because the pulse re-post cancels and re-notifies and activeNotifications can
     * briefly miss it; treating that gap as "dismissed" used to kill the alert on its own.
     */
    fun isReminderNotificationPosted(context: Context, reminderId: Long): Boolean {
        if (repostInProgress) return true
        if (System.currentTimeMillis() - (lastPostById[reminderId] ?: 0L) < 2_500L) return true
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val baseId = reminderId.toInt()
        return nm?.activeNotifications?.any { it.id == baseId || it.id == baseId + ALT_NOTIFICATION_OFFSET } == true
    }

    /** True when the user has allowed MyReminder to override Do Not Disturb (needed for "ignore Do Not Disturb"). */
    fun hasDndAccess(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return nm.isNotificationPolicyAccessGranted
    }

    private fun bypassPrefs(context: Context) =
        context.getSharedPreferences("dnd_bypass", Context.MODE_PRIVATE)

    fun isBypassReminder(context: Context, reminderId: Long): Boolean =
        bypassPrefs(context).getBoolean("id_$reminderId", false)

    /** Do Not Disturb as far as this app is concerned: always false when the user chose to ignore it. */
    fun isDoNotDisturbActive(context: Context): Boolean {
        if (!AlertPreferences.isFollowDnd(context)) return false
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
        if (triggerAt < now) {
            cancelReminder(context, reminder.id)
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
        scheduleHeadsUp(context, reminder, triggerAt, now)
    }

    /** The heads-up alerts that apply to this reminder: its own list, otherwise the global default. */
    fun effectiveLeads(context: Context, reminder: ReminderEntity): List<Int> =
        (LeadTime.parse(reminder.alertLeadsCsv) ?: AlertPreferences.getDefaultLeads(context))
            .filter { it > 0 }.distinct().sortedDescending().take(LeadTime.MAX_HEADS_UP)

    private fun headsUpPending(context: Context, reminderId: Long, slot: Int, lead: Int): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = ACTION_HEADS_UP
            putExtra(EXTRA_REMINDER_ID, reminderId)
            putExtra(EXTRA_HEADS_UP_SLOT, slot)
            putExtra(EXTRA_ESCALATION_COUNT, lead)
        }
        return PendingIntent.getBroadcast(
            context,
            ((reminderId * 8L + slot) xor 0x5A5A0000L).toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancelHeadsUpAlarms(context: Context, reminderId: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        for (slot in 0 until LeadTime.MAX_HEADS_UP) alarmManager.cancel(headsUpPending(context, reminderId, slot, 0))
    }

    private fun cancelHeadsUpNotifications(context: Context, reminderId: Long) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        for (slot in 0 until LeadTime.MAX_HEADS_UP) {
            nm.cancel(reminderId.toInt() + HEADS_UP_ID_OFFSET + slot * HEADS_UP_SLOT_STEP)
        }
    }

    private fun scheduleHeadsUp(context: Context, reminder: ReminderEntity, triggerAt: Long, now: Long) {
        cancelHeadsUpAlarms(context, reminder.id)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        effectiveLeads(context, reminder).forEachIndexed { slot, lead ->
            val headsUpAt = triggerAt - lead * 60_000L
            if (headsUpAt <= now + 5_000L) return@forEachIndexed
            val pending = headsUpPending(context, reminder.id, slot, lead)
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, headsUpAt, pending)
            } catch (_: SecurityException) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, headsUpAt, pending)
            }
        }
    }

    /** One early "coming up" notification (one per heads-up). It sounds once; it does not repeat or escalate. */
    fun postHeadsUp(context: Context, reminder: ReminderEntity, slot: Int) {
        val rawTrigger = reminder.triggerTimeMillis ?: return
        val dueAt = if (reminder.isAllDay) AlertPreferences.applyAllDayTime(context, rawTrigger) else rawTrigger
        val minutesLeft = ((dueAt - System.currentTimeMillis()) / 60_000L).toInt().coerceAtLeast(1)
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val strength = alertStrengthFromString(reminder.alertStrength)
        val channel = if (strength == AlertStrength.LIGHT) CHANNEL_LIGHT else CHANNEL_MEDIUM
        val dueText = java.text.SimpleDateFormat("EEE, MMM d, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(dueAt))
        val openIntent = PendingIntent.getActivity(
            context,
            (reminder.id * 10 + 7).toInt(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(ReminderWidgetProvider.EXTRA_WIDGET_ACTION, ReminderWidgetProvider.ACTION_OPEN_DETAIL)
                putExtra(ReminderWidgetProvider.EXTRA_REMINDER_ID, reminder.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(context, channelIdFor(context, channel))
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Coming up: ${reminder.title.ifBlank { "Reminder" }}")
            .setContentText("Due $dueText (${LeadTime.inWords(minutesLeft)})")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
        if (isDoNotDisturbActive(context)) builder.setSilent(true)
        nm.notify(reminder.id.toInt() + HEADS_UP_ID_OFFSET + slot * HEADS_UP_SLOT_STEP, builder.build())
    }

    /** Snoozes for [minutes], or for the user's configured snooze time when [minutes] is 0 or less. */
    private const val SNOOZE_STATUS_ID_OFFSET = 900_000

    fun getSnoozedUntil(context: Context, reminderId: Long): Long? {
        val p = context.applicationContext.getSharedPreferences("myreminder_snooze_state", Context.MODE_PRIVATE)
        val v = p.getLong("snooze_$reminderId", 0L)
        return if (v > System.currentTimeMillis()) v else null
    }

    fun setSnoozedUntil(context: Context, reminderId: Long, triggerAtMillis: Long) {
        context.applicationContext.getSharedPreferences("myreminder_snooze_state", Context.MODE_PRIVATE)
            .edit().putLong("snooze_$reminderId", triggerAtMillis).apply()
    }

    fun clearSnoozedUntil(context: Context, reminderId: Long) {
        context.applicationContext.getSharedPreferences("myreminder_snooze_state", Context.MODE_PRIVATE)
            .edit().remove("snooze_$reminderId").apply()
    }

    fun showSnoozedNotification(context: Context, reminderId: Long, triggerAtMillis: Long) {
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val title = ReminderLog.getAll(context).firstOrNull { it.reminderId == reminderId }?.title
            ?.ifBlank { "Reminder" } ?: "Reminder"
        val timeText = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
            .format(java.util.Date(triggerAtMillis))
        val openIntent = PendingIntent.getActivity(
            context,
            (reminderId * 10 + 9).toInt(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(ReminderWidgetProvider.EXTRA_WIDGET_ACTION, ReminderWidgetProvider.ACTION_OPEN_DETAIL)
                putExtra(ReminderWidgetProvider.EXTRA_REMINDER_ID, reminderId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, channelIdFor(context, CHANNEL_LIGHT))
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Snoozed until $timeText")
            .setContentText(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setLocalOnly(true)
            .setContentIntent(openIntent)
            .build()
        nm.notify(reminderId.toInt() + SNOOZE_STATUS_ID_OFFSET, notification)
    }

    fun cancelSnoozedNotification(context: Context, reminderId: Long) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(reminderId.toInt() + SNOOZE_STATUS_ID_OFFSET)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(buildTriggerPendingIntent(context, reminderId, ACTION_SNOOZE_FIRE))
        clearSnoozedUntil(context, reminderId)
    

}

    /** Snoozes for [minutes], or for the user's configured snooze time when [minutes] is 0 or less. */
    fun snoozeReminder(context: Context, reminderId: Long, minutes: Int = 0) {
        val snoozeMinutes = if (minutes > 0) minutes else AlertPreferences.getSnoozeMinutes(context)
        ReminderLog.markResolved(context, reminderId, ReminderLog.SNOOZED)
        stopAlertEffects(context, reminderId)
        scheduleSnooze(context, reminderId, System.currentTimeMillis() + snoozeMinutes * 60_000L)
    }

    /** Rings this reminder once more at [triggerAt] without changing its own date or repeat. */
    fun scheduleSnooze(context: Context, reminderId: Long, triggerAt: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        setSnoozedUntil(context, reminderId, triggerAt)
        val pending = buildTriggerPendingIntent(context, reminderId, ACTION_SNOOZE_FIRE)
        try {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        } catch (_: Exception) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        }
        showSnoozedNotification(context, reminderId, triggerAt)
        ReminderWidgetProvider.notifyAllWidgets(context)
        runCatching {
            context.sendBroadcast(Intent(AlarmScheduler.ACTION_SNOOZE_STATE_CHANGED).setPackage(context.packageName))
        }
    }

    fun cancelSnooze(context: Context, reminderId: Long) {
        // Only the snooze is cancelled; the next repeat stays scheduled.
        cancelSnoozedNotification(context, reminderId)
        stopAlertEffects(context, reminderId)
        ReminderWidgetProvider.notifyAllWidgets(context)
        runCatching {
            context.sendBroadcast(Intent(AlarmScheduler.ACTION_SNOOZE_STATE_CHANGED).setPackage(context.packageName))
        }
    }

    fun cancelReminder(context: Context, reminderId: Long) {
        stopAlertEffects(context, reminderId)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(buildTriggerPendingIntent(context, reminderId, ACTION_FIRE_REMINDER))
        alarmManager.cancel(buildTriggerPendingIntent(context, reminderId, ACTION_WATCH_PULSE))
        cancelHeadsUpAlarms(context, reminderId)
        cancelHeadsUpNotifications(context, reminderId)
        cancelEscalation(context, reminderId)
        cancelSnoozedNotification(context, reminderId)
    }

    /**
     * Called when one of our reminder notifications is removed by the user, by "Clear all", or by another
     * app such as the watch bridge. Stops the sound, vibration, watch repeats and escalation, and logs why.
     */
    fun handleAlertRemoved(context: Context, reminderId: Long, reason: Int) {
        if (!ReminderLog.hasPending(context, reminderId)) return
        val note = when (reason) {
            2 -> "Swiped away on the phone"
            3 -> "Cleared with Clear all"
            10 -> "Removed by another app (for example the watch) - reason 10"
            11 -> "Removed by another app (Clear all, for example the watch) - reason 11"
            else -> "Removed from the notification shade - reason $reason"
        }
        ReminderLog.markResolved(context, reminderId, ReminderLog.DISMISSED, note)
        stopAlertEffects(context, reminderId)
    }

    /** Schedules a stronger repeat of an alert that nobody has answered. [alreadyEscalated] counts earlier repeats. */
    fun scheduleEscalation(context: Context, reminderId: Long, alreadyEscalated: Int) {
        val minutes = AlertPreferences.getEscalationMinutes(context)
        if (minutes <= 0 || alreadyEscalated >= MAX_ESCALATIONS) return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = ACTION_ESCALATE
            putExtra(EXTRA_REMINDER_ID, reminderId)
            putExtra(EXTRA_ESCALATION_COUNT, alreadyEscalated)
        }
        val pending = PendingIntent.getBroadcast(
            context,
            ((reminderId * 31L) + ACTION_ESCALATE.hashCode()).toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val triggerAt = System.currentTimeMillis() + minutes * 60_000L
        try {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        } catch (_: Exception) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        }
    }

    fun cancelEscalation(context: Context, reminderId: Long) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        alarmManager.cancel(buildTriggerPendingIntent(context, reminderId, ACTION_ESCALATE))
    }

    /** Re-posts the alert as a Strong alert (sound, vibration, full screen) because nobody responded. */
    fun escalateReminder(context: Context, reminder: ReminderEntity, escalationNumber: Int) {
        val strong = reminder.copy(
            title = "Still pending: ${reminder.title.ifBlank { "Reminder" }}",
            alertStrength = AlertStrength.STRONG.name
        )
        postReminderNotification(context, strong, isPulseRepost = false)
        scheduleEscalation(context, reminder.id, escalationNumber)
    }

    /**
     * Completes a reminder from the alert's Complete button. A repeating reminder has already been moved to
     * its next time when it fired, so only this alert is closed; a one-time reminder is marked completed.
     */
    suspend fun completeReminderFromAlert(context: Context, reminderId: Long) {
        ReminderLog.markResolved(context, reminderId, ReminderLog.COMPLETED)
        try {
            val dao = ReminderDatabase.getInstance(context).reminderDao()
            val reminder = dao.getReminderById(reminderId)
            val now = System.currentTimeMillis()
            if (reminder != null && !reminder.isDeleted && !reminder.isCompleted) {
                val rule = Converters().jsonToRepeatRule(reminder.repeatRuleJson)
                val trigger = reminder.triggerTimeMillis
                val nextOccurrenceScheduled =
                    rule.enabled && rule.unit != RepeatUnit.NONE && trigger != null && trigger > now
                if (!nextOccurrenceScheduled) {
                    dao.updateReminder(
                        reminder.copy(isCompleted = true, completedAtMillis = now, lastModifiedMillis = now)
                    )
                    cancelReminder(context, reminderId)
                } else {
                    stopAlertEffects(context, reminderId)
                }
            } else {
                stopAlertEffects(context, reminderId)
            }
        } catch (_: Exception) {
            stopAlertEffects(context, reminderId)
        }
        ReminderWidgetProvider.notifyAllWidgets(context)
        runCatching {
            context.sendBroadcast(Intent(AlarmScheduler.ACTION_SNOOZE_STATE_CHANGED).setPackage(context.packageName))
        }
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
        bypassPrefs(context).edit().putBoolean("id_${reminder.id}", reminder.bypassDnd).apply()
        val dndActive = isDoNotDisturbActive(context)
        val suppressForDnd = dndActive && !reminder.bypassDnd

        if (suppressForDnd && isPulseRepost) {
            stopWatchPulse(context, reminder.id, "Do Not Disturb is on")
            return
        }
        if (suppressForDnd && !isPulseRepost) {
            stopAlertEffects(context, reminder.id, cancelNotification = false, stopPulse = false)
        }

        val strength = AlertStrength.fromName(reminder.alertStrength)
        val channelId = if (isPulseRepost) {
            channelIdFor(context, CHANNEL_WATCH_PULSE)
        } else if (reminder.bypassDnd) {
            bypassChannelId(context)
        } else {
            when (strength) {
                AlertStrength.LIGHT -> channelIdFor(context, CHANNEL_LIGHT)
                AlertStrength.MEDIUM -> channelIdFor(context, CHANNEL_MEDIUM)
                AlertStrength.STRONG -> channelIdFor(context, CHANNEL_STRONG)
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
                putExtra(EXTRA_DISMISS_SOURCE, "button")
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val completeIntent = PendingIntent.getBroadcast(
            context,
            (reminder.id * 10 + 6).toInt(),
            Intent(context, AlarmReceiver::class.java).apply {
                action = ACTION_COMPLETE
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
                putExtra(EXTRA_DISMISS_SOURCE, "swipe")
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
            .setCategory(if (reminder.bypassDnd || !AlertPreferences.isFollowDnd(context)) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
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
            .addAction(android.R.drawable.checkbox_on_background, "Complete", completeIntent)
            .addAction(android.R.drawable.ic_media_pause, "Snooze ${AlertPreferences.getSnoozeMinutes(context)}m", snoozeIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Dismiss", dismissIntent)

        if (strength == AlertStrength.STRONG && !isPulseRepost && !suppressForDnd) {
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

        if (suppressForDnd) {
            builder.setSilent(true)
        } else if (isPulseRepost && AlertPreferences.getRingtoneUri(context) != null) {
            builder.setSilent(true)
        }

        val baseId = reminder.id.toInt()
        val altId = baseId + ALT_NOTIFICATION_OFFSET
        val shownIds = try {
            nm.activeNotifications.map { it.id }.toSet()
        } catch (_: Exception) {
            setOf(baseId)
        }
        val notifId: Int
        val previousId: Int
        if (isPulseRepost) {
            // A repeat alert must never resurrect a notification the user already removed
            // (for example by dismissing it on the watch while this repeat was being prepared).
            if (baseId !in shownIds && altId !in shownIds) {
                stopWatchPulse(context, reminder.id, "the notification was removed (for example dismissed on the watch)")
                return
            }
            // Each repeat uses the other id, so the watch treats it as a brand new notification.
            notifId = if (baseId in shownIds) altId else baseId
            previousId = if (baseId in shownIds) baseId else altId
        } else {
            notifId = baseId
            previousId = altId
            cancelHeadsUpNotifications(context, reminder.id)
        }
        repostInProgress = true
        try {
            nm.notify(notifId, builder.build())
            nm.cancel(previousId)
        } finally {
            lastPostById[reminder.id] = System.currentTimeMillis()
            repostInProgress = false
        }

        if (!suppressForDnd && (strength == AlertStrength.STRONG || reminder.bypassDnd) && !isPulseRepost) {
            startAlertEffects(context, reminder.id, reminder.bypassDnd)
        }
        // Do Not Disturb is respected: no watch repeats are started while it is on.
        if (!suppressForDnd && !isPulseRepost) {
            PhoneWearBridge(context.applicationContext).sendAlertToWatch(
                alertId = reminder.id.toString(),
                title = reminder.title,
                repeatMs = 2_000L
            )
        }
        if (AlertPreferences.isWatchPulseEnabled(context) && !suppressForDnd) {
            val appContext = context.applicationContext
            if (!isPulseRepost) {
                beginPulseSession(appContext, reminder.id)
                if (!WatchAlertService.start(appContext, reminder.id)) {
                    // Android refused the service: fall back to the in-app timer and alarm.
                    activePulseReminderId = reminder.id
                    pulseStartedAtMillis = System.currentTimeMillis()
                    scheduleWatchPulseHandlerTick(appContext, reminder.id)
                    scheduleNextWatchPulseAlarm(appContext, reminder.id)
                }
            } else {
                countPulseSent(appContext, reminder.id)
                if (activePulseReminderId == reminder.id) scheduleNextWatchPulseAlarm(appContext, reminder.id)
            }
        }
    }

    private fun scheduleWatchPulseHandlerTick(appContext: Context, reminderId: Long) {
        watchPulseHandler.removeCallbacksAndMessages(null)
        val firstDelayMs = AlertPreferences.getWatchPulseIntervalSec(appContext) * 1000L
        watchPulseHandler.postDelayed(object : Runnable {
            override fun run() {
                if (activePulseReminderId != reminderId) return
                if (!shouldContinueWatchPulse(appContext, reminderId)) return
                triggerWatchPulseVibration(appContext, isBypassReminder(appContext, reminderId))
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val rem = ReminderDatabase.getInstance(appContext).reminderDao().getReminderById(reminderId)
                        if (rem != null && !rem.isCompleted && !rem.isDeleted) {
                            postReminderNotification(appContext, rem, isPulseRepost = true)
                        }
                    } catch (_: Exception) {
                    }
                }
                scheduleNextWatchPulseAlarm(appContext, reminderId)
                watchPulseHandler.postDelayed(this, AlertPreferences.getWatchPulseIntervalSec(appContext) * 1000L)
            }
        }, firstDelayMs)
    }

    fun triggerWatchPulseVibration(context: Context, bypassDnd: Boolean = false) {
        if (!bypassDnd && isDoNotDisturbActive(context)) return
        // No Vibration selected: do not buzz the phone. The watch is alerted by the re-posted notification.
        val pattern = AlertPreferences.getVibrationPattern(context) ?: return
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
        if ((!isBypassReminder(context, reminderId) && isDoNotDisturbActive(context)) || !AlertPreferences.isWatchPulseEnabled(context)) return
        if (pulsePrefs(context).getLong("start_$reminderId", 0L) == 0L) return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val nextPulseAt = System.currentTimeMillis() + AlertPreferences.getWatchPulseIntervalSec(context) * 1000L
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

    // ---- Watch repeat sessions: saved on disk so every repeat (even after the app process restarts)
    // ---- obeys the time limit and stops when the alert is gone.

    private fun pulsePrefs(context: Context) =
        context.applicationContext.getSharedPreferences("myreminder_watch_pulse_state", Context.MODE_PRIVATE)

    private fun pulseIds(context: Context): MutableSet<Long> =
        (pulsePrefs(context).getString("ids", "") ?: "")
            .split(',').mapNotNull { it.toLongOrNull() }.toMutableSet()

    private fun savePulseIds(context: Context, ids: Set<Long>) {
        pulsePrefs(context).edit().putString("ids", ids.joinToString(",")).apply()
    }

    /** Starts the one active repeat session for [reminderId] and ends any other. */
    private fun beginPulseSession(context: Context, reminderId: Long) {
        stopAllWatchPulses(context, "a newer alert took over", stopService = false)
        pulsePrefs(context).edit()
            .putLong("start_$reminderId", System.currentTimeMillis())
            .putInt("count_$reminderId", 0)
            .apply()
        savePulseIds(context, setOf(reminderId))
    }

    private fun countPulseSent(context: Context, reminderId: Long) {
        val prefs = pulsePrefs(context)
        prefs.edit().putInt("count_$reminderId", prefs.getInt("count_$reminderId", 0) + 1).apply()
    }

    /** Ends every watch repeat session and cancels their alarms. */
    fun stopAllWatchPulses(context: Context, reason: String, stopService: Boolean = true) {
        watchPulseHandler.removeCallbacksAndMessages(null)
        activePulseReminderId = -1L
        pulseStartedAtMillis = 0L
        pulseIds(context).forEach { id -> stopWatchPulse(context, id, reason) }
        pulsePrefs(context).edit().clear().apply()
        if (stopService) WatchAlertService.stop(context)
        PhoneWearBridge(context.applicationContext).sendDismissToWatch("")
    }

    /**
     * Used by every repeat (the in-app timer and the alarm chain). Returns false, and ends the session,
     * when the repeats must stop: turned off, Do Not Disturb, time limit reached, or the alert is gone.
     */
    fun shouldContinueWatchPulse(context: Context, reminderId: Long, recheckDelayMs: Long = 0L, bypassDnd: Boolean = false): Boolean {
        if (!AlertPreferences.isWatchPulseEnabled(context)) {
            stopWatchPulse(context, reminderId, "watch repeats are turned off")
            return false
        }
        if (!bypassDnd && !isBypassReminder(context, reminderId) && isDoNotDisturbActive(context)) {
            stopWatchPulse(context, reminderId, "Do Not Disturb is on")
            return false
        }
        val start = pulsePrefs(context).getLong("start_$reminderId", 0L)
        if (start == 0L) {
            stopWatchPulse(context, reminderId, "session already ended")
            return false
        }
        val durationSec = AlertPreferences.getWatchPulseDurationSec(context)
        if (durationSec > 0 && System.currentTimeMillis() - start >= durationSec * 1000L) {
            stopWatchPulse(context, reminderId, "time limit reached")
            return false
        }
        var posted = isReminderNotificationPosted(context, reminderId)
        if (!posted && recheckDelayMs > 0L) {
            // The list of shown notifications can briefly lag right after a repost; look again before giving up.
            try {
                Thread.sleep(recheckDelayMs)
            } catch (_: InterruptedException) {
            }
            posted = isReminderNotificationPosted(context, reminderId)
        }
        if (!posted) {
            stopWatchPulse(context, reminderId, "the notification is no longer shown")
            return false
        }
        return true
    }

    private fun stopWatchPulse(context: Context, reminderId: Long, reason: String = "alert closed") {
        if (reminderId <= 0L || activePulseReminderId == reminderId) {
            watchPulseHandler.removeCallbacksAndMessages(null)
            activePulseReminderId = -1L
            pulseStartedAtMillis = 0L
        }
        if (reminderId > 0L) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            am?.cancel(buildTriggerPendingIntent(context, reminderId, ACTION_WATCH_PULSE))
            val prefs = pulsePrefs(context)
            val sent = prefs.getInt("count_$reminderId", 0)
            val ids = pulseIds(context)
            val hadSession = ids.remove(reminderId) || prefs.getLong("start_$reminderId", 0L) != 0L
            if (ids.size != pulseIds(context).size) savePulseIds(context, ids)
            prefs.edit().remove("start_$reminderId").remove("count_$reminderId").apply()
            if (hadSession && sent > 0) {
                ReminderLog.appendNote(context, reminderId, "Watch repeats: $sent sent, stopped because $reason")
            }
            if (ids.isEmpty()) WatchAlertService.stop(context)
            PhoneWearBridge(context.applicationContext).sendDismissToWatch(reminderId.toString())
        }
    }

    fun startAlertEffects(context: Context, reminderId: Long = -1L, bypassDnd: Boolean = false) {
        if (!bypassDnd && isDoNotDisturbActive(context)) {
            stopAlertEffects(context, reminderId, cancelNotification = false, stopPulse = false)
            return
        }
        stopAlertEffects(context, -1L)
        activeAlertReminderId = reminderId

        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val ringerMode = am?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL

        if (bypassDnd || ringerMode == AudioManager.RINGER_MODE_NORMAL) {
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

        if (bypassDnd || ringerMode != AudioManager.RINGER_MODE_SILENT) {
            val pattern = AlertPreferences.getVibrationPattern(context)
            if (pattern != null) {
                val vib = AlertPreferences.getVibrator(context)
                activeVibrator = vib
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val effect = VibrationEffect.createWaveform(pattern, 0)
                    if (bypassDnd) {
                        @Suppress("DEPRECATION")
                        vib?.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                    } else {
                        vib?.vibrate(effect)
                    }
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
                if (!isBypassReminder(appContext, reminderId) && isDoNotDisturbActive(appContext)) {
                    stopAlertEffects(appContext, reminderId, cancelNotification = false, stopPulse = false)
                    return
                }
                val elapsed = System.currentTimeMillis() - startedAt
                if (elapsed >= WATCH_PULSE_MAX_DURATION_MS) {
                    // Sound/vibration time out, but the notification and the watch re-alerts continue.
                    stopAlertEffects(appContext, reminderId, cancelNotification = false, stopPulse = false)
                    return
                }
                if (!isReminderNotificationPosted(appContext, reminderId)) {
                    stopAlertEffects(appContext, reminderId, cancelNotification = false, stopPulse = false)
                    return
                }
                watchdogHandler.postDelayed(this, 2_000L)
            }
        }, 2_000L)
    }

    fun stopAlertEffects(
        context: Context,
        reminderId: Long = -1L,
        cancelNotification: Boolean = true,
        stopPulse: Boolean = true
    ) {
        watchdogHandler.removeCallbacksAndMessages(null)
        activeAlertReminderId = -1L
        if (stopPulse) {
            val userClosedAlert = cancelNotification && reminderId > 0L
            if (userClosedAlert && AlertPreferences.isDismissStopsAllWatchRepeats(context)) {
                stopAllWatchPulses(context, "an alert was dismissed, snoozed or completed")
            } else {
                stopWatchPulse(context, reminderId, if (userClosedAlert) "the alert was dismissed, snoozed or completed" else "alert effects ended")
            }
        }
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

        if (cancelNotification && reminderId > 0L) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(reminderId.toInt())
            nm?.cancel(reminderId.toInt() + ALT_NOTIFICATION_OFFSET)
            cancelEscalation(context, reminderId)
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
                val note = when (intent.getStringExtra(AlarmScheduler.EXTRA_DISMISS_SOURCE)) {
                    "swipe" -> "Swiped away (on the phone, or on the watch if it syncs)"
                    "button" -> "Dismiss button on the notification"
                    else -> ""
                }
                ReminderLog.markResolved(context, reminderId, ReminderLog.DISMISSED, note)
                AlarmScheduler.stopAlertEffects(context, reminderId)
                return
            }
            AlarmScheduler.ACTION_SNOOZE -> {
                AlarmScheduler.snoozeReminder(context, reminderId)
                return
            }
            AlarmScheduler.ACTION_HEADS_UP -> {
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val dao = ReminderDatabase.getInstance(context).reminderDao()
                        val reminder = dao.getReminderById(reminderId)
                        if (reminder != null && !reminder.isCompleted && !reminder.isDeleted) {
                            AlarmScheduler.postHeadsUp(
                                context,
                                reminder,
                                intent.getIntExtra(AlarmScheduler.EXTRA_HEADS_UP_SLOT, 0)
                            )
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }
            AlarmScheduler.ACTION_COMPLETE -> {
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        AlarmScheduler.completeReminderFromAlert(context, reminderId)
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }
            AlarmScheduler.ACTION_ESCALATE -> {
                val escalated = intent.getIntExtra(AlarmScheduler.EXTRA_ESCALATION_COUNT, 0)
                // Only escalate while the alert is still on screen, meaning nobody has responded.
                if (!AlarmScheduler.isReminderNotificationPosted(context, reminderId)) return
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val dao = ReminderDatabase.getInstance(context).reminderDao()
                        val reminder = dao.getReminderById(reminderId)
                        if (reminder != null && !reminder.isCompleted && !reminder.isDeleted) {
                            AlarmScheduler.escalateReminder(context, reminder, escalated + 1)
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }
            AlarmScheduler.ACTION_WATCH_PULSE -> {
                if (!AlarmScheduler.shouldContinueWatchPulse(context, reminderId)) return

                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val dao = ReminderDatabase.getInstance(context).reminderDao()
                        val reminder = dao.getReminderById(reminderId)
                        if (reminder != null && !reminder.isCompleted && !reminder.isDeleted &&
                            (reminder.bypassDnd || !AlarmScheduler.isDoNotDisturbActive(context))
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

                // Whether this is the snooze or the next repeat, no snooze is pending any more.
                AlarmScheduler.cancelSnoozedNotification(context, reminder.id)
                AlarmScheduler.postReminderNotification(context, reminder, isPulseRepost = false)
                ReminderLog.recordTriggered(context, reminder.id, reminder.title)
                AlarmScheduler.scheduleEscalation(context, reminder.id, 0)
                AutoBackup.runIfDue(context)

                if (intent.action == AlarmScheduler.ACTION_SNOOZE_FIRE) {
                    // The repeat was already moved on when the alert first rang.
                    ReminderWidgetProvider.notifyAllWidgets(context)
                    context.sendBroadcast(Intent(AlarmScheduler.ACTION_SNOOZE_STATE_CHANGED).setPackage(context.packageName))
                    return@launch
                }

                val converters = Converters()
                val rule = converters.jsonToRepeatRule(reminder.repeatRuleJson)
                val baseTrigger = reminder.triggerTimeMillis ?: System.currentTimeMillis()
                var nextTrigger = AlarmScheduler.computeNextTriggerMillis(baseTrigger, rule)
                var repeatJsonToSave = reminder.repeatRuleJson
                if (nextTrigger != null && rule.durationType == RepeatDurationType.COUNT) {
                    // "Ends after N times": this alert was one of them.
                    val remaining = rule.durationCount - 1
                    if (remaining <= 0) {
                        nextTrigger = null
                    } else {
                        repeatJsonToSave = converters.repeatRuleToJson(rule.copy(durationCount = remaining))
                    }
                }
                if (nextTrigger != null) {
                    val updated = reminder.copy(
                        triggerTimeMillis = nextTrigger,
                        repeatRuleJson = repeatJsonToSave,
                        lastModifiedMillis = System.currentTimeMillis()
                    )
                    dao.updateReminder(updated)
                    AlarmScheduler.scheduleReminder(context, updated)
                }
                ReminderWidgetProvider.notifyAllWidgets(context)
        runCatching {
            context.sendBroadcast(Intent(AlarmScheduler.ACTION_SNOOZE_STATE_CHANGED).setPackage(context.packageName))
        }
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
                    val snoozed = AlarmScheduler.getSnoozedUntil(context, reminder.id)
                    if (snoozed != null && !reminder.isCompleted && !reminder.isDeleted) {
                        AlarmScheduler.scheduleSnooze(context, reminder.id, snoozed)
                    }
                    if (!reminder.isCompleted && !reminder.isDeleted && trig > now) {
                        AlarmScheduler.scheduleReminder(context, reminder)
                    }
                }
                ReminderWidgetProvider.notifyAllWidgets(context)
        runCatching {
            context.sendBroadcast(Intent(AlarmScheduler.ACTION_SNOOZE_STATE_CHANGED).setPackage(context.packageName))
        }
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

                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            onClick = {
                                if (reminderId > 0L) {
                                    val appContext = applicationContext
                                    CoroutineScope(Dispatchers.IO).launch {
                                        AlarmScheduler.completeReminderFromAlert(appContext, reminderId)
                                    }
                                } else {
                                    AlarmScheduler.stopAlertEffects(this@FullScreenAlertActivity, -1L)
                                }
                                finish()
                            },
                            shape = RoundedCornerShape(24.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp)
                        ) {
                            Text("Complete", color = Color.White, fontSize = 16.sp)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    if (reminderId > 0L) {
                                        AlarmScheduler.snoozeReminder(this@FullScreenAlertActivity, reminderId)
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
                                Text("Snooze ${AlertPreferences.getSnoozeMinutes(this@FullScreenAlertActivity)}m", color = Color.White, fontSize = 16.sp)
                            }
                            Button(
                                onClick = {
                                    ReminderLog.markResolved(this@FullScreenAlertActivity, reminderId, ReminderLog.DISMISSED, "Dismiss button on the full-screen alert")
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
    }

    override fun onDestroy() {
        super.onDestroy()
        // Only stop sound/vibration when the screen is really closing. Never remove the
        // notification here: the alert must stay until the user dismisses or snoozes it.
        if (isFinishing) {
            val reminderId = intent.getLongExtra(AlarmScheduler.EXTRA_REMINDER_ID, -1L)
            AlarmScheduler.stopAlertEffects(this, reminderId, cancelNotification = false, stopPulse = false)
        }
    }
}


/**
 * Simple on-device log of when each reminder fired and what happened to it.
 * Stored as JSON in the app's private files folder (no database change needed).
 */
object ReminderLog {
    const val PENDING = "PENDING"
    const val COMPLETED = "COMPLETED"
    const val DISMISSED = "DISMISSED"
    const val SNOOZED = "SNOOZED"

    data class Entry(
        val reminderId: Long,
        val title: String,
        val triggeredAtMillis: Long,
        val outcome: String,
        val outcomeAtMillis: Long?,
        val note: String = ""
    )

    private const val FILE_NAME = "reminder_log.json"
    private const val MAX_ENTRIES = 1000
    private val lock = Any()

    fun outcomeLabel(outcome: String): String = when (outcome) {
        COMPLETED -> "Completed"
        DISMISSED -> "Dismissed manually"
        SNOOZED -> "Snoozed"
        else -> "No action taken"
    }

    private fun file(context: Context) =
        java.io.File(context.applicationContext.filesDir, FILE_NAME)

    private fun readAll(context: Context): MutableList<Entry> {
        val f = file(context)
        if (!f.exists()) return mutableListOf()
        return try {
            val arr = org.json.JSONArray(f.readText())
            val out = mutableListOf<Entry>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    Entry(
                        reminderId = o.optLong("rid"),
                        title = o.optString("title", ""),
                        triggeredAtMillis = o.optLong("trig"),
                        outcome = o.optString("outcome", PENDING),
                        outcomeAtMillis = if (o.has("outAt") && !o.isNull("outAt")) o.optLong("outAt") else null,
                        note = o.optString("note", "")
                    )
                )
            }
            out
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    private fun writeAll(context: Context, list: List<Entry>) {
        try {
            val arr = org.json.JSONArray()
            list.forEach { e ->
                val o = JSONObject()
                o.put("rid", e.reminderId)
                o.put("title", e.title)
                o.put("trig", e.triggeredAtMillis)
                o.put("outcome", e.outcome)
                e.outcomeAtMillis?.let { o.put("outAt", it) }
                if (e.note.isNotEmpty()) o.put("note", e.note)
                arr.put(o)
            }
            file(context).writeText(arr.toString())
        } catch (_: Exception) {
        }
    }

    private fun applyRetention(context: Context, list: MutableList<Entry>) {
        val days = AlertPreferences.getLogRetentionDays(context)
        if (days > 0) {
            val cutoff = System.currentTimeMillis() - days * 86_400_000L
            list.removeAll { it.triggeredAtMillis < cutoff }
        }
        while (list.size > MAX_ENTRIES) list.removeAt(0)
    }

    fun recordTriggered(context: Context, reminderId: Long, title: String) {
        synchronized(lock) {
            val list = readAll(context)
            list.add(
                Entry(
                    reminderId = reminderId,
                    title = title.ifBlank { "Reminder" },
                    triggeredAtMillis = System.currentTimeMillis(),
                    outcome = PENDING,
                    outcomeAtMillis = null
                )
            )
            applyRetention(context, list)
            writeAll(context, list)
        }
    }

    /** Sets the outcome on the most recent trigger of this reminder that has no outcome yet. */
    fun markResolved(context: Context, reminderId: Long, outcome: String, note: String = "") {
        synchronized(lock) {
            val list = readAll(context)
            val idx = list.indexOfLast { it.reminderId == reminderId && it.outcome == PENDING }
            if (idx < 0) return
            list[idx] = list[idx].copy(
                outcome = outcome,
                outcomeAtMillis = System.currentTimeMillis(),
                note = note
            )
            writeAll(context, list)
        }
    }

    /** Adds a line to the note of this reminder's latest log entry (whatever its outcome). */
    fun appendNote(context: Context, reminderId: Long, text: String) {
        synchronized(lock) {
            val list = readAll(context)
            val idx = list.indexOfLast { it.reminderId == reminderId }
            if (idx < 0) return
            val old = list[idx].note
            list[idx] = list[idx].copy(note = if (old.isBlank()) text else "$old; $text")
            writeAll(context, list)
        }
    }

    /** True while the latest trigger of this reminder has had no response yet. */
    fun hasPending(context: Context, reminderId: Long): Boolean = synchronized(lock) {
        readAll(context).any { it.reminderId == reminderId && it.outcome == PENDING }
    }

    /** Newest first. */
    fun getAll(context: Context): List<Entry> = synchronized(lock) {
        readAll(context).sortedByDescending { it.triggeredAtMillis }
    }

    fun purgeOld(context: Context) {
        synchronized(lock) {
            val list = readAll(context)
            val before = list.size
            applyRetention(context, list)
            if (list.size != before) writeAll(context, list)
        }
    }

    fun exportJsonArray(context: Context): org.json.JSONArray {
        synchronized(lock) {
            val f = file(context)
            if (!f.exists()) return org.json.JSONArray()
            return runCatching { org.json.JSONArray(f.readText()) }.getOrElse { org.json.JSONArray() }
        }
    }

    fun importJsonArray(context: Context, arr: org.json.JSONArray?) {
        if (arr == null || arr.length() == 0) return
        synchronized(lock) {
            val existing = readAll(context).toMutableList()
            val seen = existing.map { "${it.reminderId}|${it.triggeredAtMillis}|${it.outcome}|${it.title}" }.toMutableSet()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val entry = Entry(
                    reminderId = o.optLong("rid"),
                    title = o.optString("title", ""),
                    triggeredAtMillis = o.optLong("trig"),
                    outcome = o.optString("outcome", PENDING),
                    outcomeAtMillis = if (o.has("outAt") && !o.isNull("outAt")) o.optLong("outAt") else null,
                    note = o.optString("note", "")
                )
                val key = "${entry.reminderId}|${entry.triggeredAtMillis}|${entry.outcome}|${entry.title}"
                if (seen.add(key)) {
                    existing.add(entry)
                }
            }
            val trimmed = existing.sortedByDescending { it.triggeredAtMillis }.take(MAX_ENTRIES)
            writeAll(context, trimmed)
        }
    }

    fun clear(context: Context) {
        synchronized(lock) {
            try {
                file(context).delete()
            } catch (_: Exception) {
            }
        }
    }
}