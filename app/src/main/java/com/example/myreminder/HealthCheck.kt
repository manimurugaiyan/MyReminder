package com.example.myreminder

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

private enum class HealthStatus { OK, WARN, INFO }

private data class HealthItem(
    val title: String,
    val detail: String,
    val status: HealthStatus,
    val fixLabel: String? = null,
    val fix: (() -> Unit)? = null,
    val fix2Label: String? = null,
    val fix2: (() -> Unit)? = null
)

private fun openSettings(context: Context, intent: Intent) {
    try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (_: Exception) {
        try {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
        }
    }
}

private fun buildHealthItems(context: Context): List<HealthItem> {
    val pkg = context.packageName
    val items = mutableListOf<HealthItem>()
    val appDetails = {
        openSettings(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
    }

    // Notifications
    val notificationsOn = NotificationManagerCompat.from(context).areNotificationsEnabled()
    items.add(
        HealthItem(
            title = "Notifications",
            detail = if (notificationsOn) "Allowed." else "Blocked. Reminder alerts cannot appear.",
            status = if (notificationsOn) HealthStatus.OK else HealthStatus.WARN,
            fixLabel = if (notificationsOn) null else "Open settings",
            fix = if (notificationsOn) null else {
                {
                    openSettings(
                        context,
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                    )
                }
            }
        )
    )

    // Exact alarms
    val exactOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager)?.canScheduleExactAlarms() ?: true
    } else true
    items.add(
        HealthItem(
            title = "Exact alarms",
            detail = if (exactOk) "Allowed. Alerts fire on time." else "Not allowed. Alerts can be late.",
            status = if (exactOk) HealthStatus.OK else HealthStatus.WARN,
            fixLabel = if (exactOk) null else "Allow",
            fix = if (exactOk) null else {
                {
                    openSettings(
                        context,
                        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$pkg"))
                    )
                }
            }
        )
    )

    // Full-screen alerts (Android 14+)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val fullOk = nm?.canUseFullScreenIntent() ?: true
        items.add(
            HealthItem(
                title = "Full-screen alerts",
                detail = if (fullOk) "Allowed." else "Not allowed. Strong alerts will not take over the screen.",
                status = if (fullOk) HealthStatus.OK else HealthStatus.WARN,
                fixLabel = if (fullOk) null else "Allow",
                fix = if (fullOk) null else {
                    {
                        openSettings(
                            context,
                            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$pkg"))
                        )
                    }
                }
            )
        )
    }

    // Battery
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    val unrestricted = pm?.isIgnoringBatteryOptimizations(pkg) ?: true
    items.add(
        HealthItem(
            title = "Battery",
            detail = if (unrestricted) "Unrestricted. Alerts and rules keep working in the background."
            else "Restricted. The phone may delay alerts or stop rules. Set MyReminder to Unrestricted.",
            status = if (unrestricted) HealthStatus.OK else HealthStatus.WARN,
            fixLabel = if (unrestricted) null else "Battery settings",
            fix = if (unrestricted) null else {
                { openSettings(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            },
            fix2Label = if (unrestricted) null else "App info",
            fix2 = if (unrestricted) null else appDetails
        )
    )

    // Notification access for rules
    val hasRules = NotificationRuleStore.load(context).isNotEmpty()
    val listenerOn = NotificationManagerCompat.getEnabledListenerPackages(context).contains(pkg)
    items.add(
        HealthItem(
            title = "Notification access (rules)",
            detail = when {
                listenerOn -> "On. Notification rules can read notifications."
                hasRules -> "Off. Your notification rules cannot see any notifications. If the switch is greyed out, open App info, tap the menu, then Allow restricted settings."
                else -> "Off. Only needed if you use notification rules."
            },
            status = when {
                listenerOn -> HealthStatus.OK
                hasRules -> HealthStatus.WARN
                else -> HealthStatus.INFO
            },
            fixLabel = if (listenerOn) null else "Notification access",
            fix = if (listenerOn) null else {
                { openSettings(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            },
            fix2Label = if (listenerOn) null else "App info",
            fix2 = if (listenerOn) null else appDetails
        )
    )

    // Do Not Disturb and ringer
    val followDnd = AlertPreferences.isFollowDnd(context)
    val dnd = AlarmScheduler.isDoNotDisturbActive(context)
    val dndAccess = AlarmScheduler.hasDndAccess(context)
    items.add(
        HealthItem(
            title = "Do Not Disturb",
            detail = when {
                !followDnd && dndAccess -> "MyReminder ignores Do Not Disturb (allowed)."
                !followDnd -> "MyReminder is set to ignore Do Not Disturb but does not have access yet. Allow it so alerts break through."
                dnd -> "On right now. Alerts show silently."
                else -> "Off. MyReminder follows Do Not Disturb."
            },
            status = when {
                !followDnd && !dndAccess -> HealthStatus.WARN
                dnd && followDnd -> HealthStatus.INFO
                else -> HealthStatus.OK
            },
            fixLabel = if (!followDnd && !dndAccess) "Allow access" else null,
            fix = if (!followDnd && !dndAccess) {
                { openSettings(context, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
            } else null
        )
    )
    val ringer = (context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager)?.ringerMode
    val ringerText = when (ringer) {
        AudioManager.RINGER_MODE_SILENT -> "Phone is on silent."
        AudioManager.RINGER_MODE_VIBRATE -> "Phone is on vibrate."
        else -> "Phone is on sound."
    }
    items.add(
        HealthItem(
            title = "Sound mode",
            detail = ringerText,
            status = if (ringer == AudioManager.RINGER_MODE_NORMAL || ringer == null) HealthStatus.OK else HealthStatus.INFO
        )
    )

    // Microphone
    val micOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    items.add(
        HealthItem(
            title = "Microphone (voice input)",
            detail = if (micOk) "Allowed." else "Not allowed yet. You will be asked the first time you use voice input.",
            status = if (micOk) HealthStatus.OK else HealthStatus.INFO
        )
    )

    // Automatic backup
    val backupOk = AutoBackup.isConfigured(context)
    items.add(
        HealthItem(
            title = "Automatic backup",
            detail = if (backupOk) AutoBackup.statusText(context)
            else "Off. Turn it on in Settings & sound so your reminders survive an uninstall.",
            status = if (backupOk) HealthStatus.OK else HealthStatus.WARN
        )
    )
    return items
}

@Composable
fun HealthCheckDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var refreshTick by remember { mutableIntStateOf(0) }

    // Re-check when returning from a settings screen.
    val activity = context as? ComponentActivity
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refreshTick++
        }
        activity?.lifecycle?.addObserver(observer)
        onDispose { activity?.lifecycle?.removeObserver(observer) }
    }
    val items = remember(refreshTick) { buildHealthItems(context) }
    val warnings = items.count { it.status == HealthStatus.WARN }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardWhite,
        title = { Text("Health check", color = TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    if (warnings == 0) "Everything needed for reliable alerts looks good."
                    else "$warnings thing(s) need attention.",
                    color = if (warnings == 0) Color(0xFF2E7D32) else PastTimeOrange,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
                items.forEach { item ->
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Icon(
                            imageVector = when (item.status) {
                                HealthStatus.OK -> Icons.Default.CheckCircle
                                HealthStatus.WARN -> Icons.Default.Warning
                                HealthStatus.INFO -> Icons.Default.Info
                            },
                            contentDescription = null,
                            tint = when (item.status) {
                                HealthStatus.OK -> Color(0xFF2E7D32)
                                HealthStatus.WARN -> PastTimeOrange
                                HealthStatus.INFO -> TextSecondary
                            },
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.title, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(item.detail, color = TextSecondary, fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (item.fix != null && item.fixLabel != null) {
                                    TextButton(onClick = { item.fix.invoke() }) {
                                        Text(item.fixLabel, color = AccentBlue, fontSize = 13.sp)
                                    }
                                }
                                if (item.fix2 != null && item.fix2Label != null) {
                                    TextButton(onClick = { item.fix2.invoke() }) {
                                        Text(item.fix2Label, color = AccentBlue, fontSize = 13.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = AccentBlue, fontWeight = FontWeight.Bold)
            }
        }
    )
}
