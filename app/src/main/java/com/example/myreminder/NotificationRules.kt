package com.example.myreminder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class NotificationRule(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val enabled: Boolean = true,
    val packageName: String = "",
    val appLabel: String = "",
    val keywords: List<String> = emptyList(),
    val matchAll: Boolean = false,
    val excludeKeywords: List<String> = emptyList(),
    val titleTemplate: String = "{title}",
    val delayMinutes: Int = 5,
    val repeatInterval: Int = 0,
    val repeatUnit: String = "MINUTE",
    val alertStrength: String = AlertStrength.STRONG.name,
    val bypassDnd: Boolean = false,
    val dedupeMinutes: Int = 10,
    val lastTriggeredMillis: Long = 0L,
    val triggerCount: Int = 0
)

/** The apps a rule listens to. Several apps are stored in packageName separated by commas; empty means any app. */
val NotificationRule.packageList: List<String>
    get() = packageName.split(',').map { it.trim() }.filter { it.isNotEmpty() }

fun NotificationRule.appliesTo(pkg: String): Boolean =
    packageList.isEmpty() || packageList.any { it.equals(pkg, ignoreCase = true) }

data class InstalledAppOption(
    val packageName: String,
    val label: String
)

object NotificationRuleStore {
    private const val PREFS_NAME = "myreminder_notification_rules"
    private const val KEY_RULES_JSON = "rules_json"

    fun load(context: Context): List<NotificationRule> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_RULES_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                val obj = arr.optJSONObject(idx) ?: return@mapNotNull null
                val kwArr = obj.optJSONArray("keywords") ?: JSONArray()
                val exArr = obj.optJSONArray("excludeKeywords") ?: JSONArray()
                NotificationRule(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    name = obj.optString("name", ""),
                    enabled = obj.optBoolean("enabled", true),
                    packageName = obj.optString("packageName", ""),
                    appLabel = obj.optString("appLabel", ""),
                    keywords = (0 until kwArr.length()).mapNotNull { i -> kwArr.optString(i).trim().takeIf { it.isNotEmpty() } },
                    matchAll = obj.optBoolean("matchAll", false),
                    excludeKeywords = (0 until exArr.length()).mapNotNull { i -> exArr.optString(i).trim().takeIf { it.isNotEmpty() } },
                    titleTemplate = obj.optString("titleTemplate", "{title}").ifBlank { "{title}" },
                    delayMinutes = obj.optInt("delayMinutes", 5).coerceAtLeast(0),
                    repeatInterval = obj.optInt("repeatInterval", 0).coerceAtLeast(0),
                    repeatUnit = obj.optString("repeatUnit", "MINUTE").ifBlank { "MINUTE" },
                    alertStrength = obj.optString("alertStrength", AlertStrength.STRONG.name).ifBlank { AlertStrength.STRONG.name },
                    bypassDnd = obj.optBoolean("bypassDnd", false),
                    dedupeMinutes = obj.optInt("dedupeMinutes", 10).coerceAtLeast(1),
                    lastTriggeredMillis = obj.optLong("lastTriggeredMillis", 0L),
                    triggerCount = obj.optInt("triggerCount", 0)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun save(context: Context, rules: List<NotificationRule>) {
        val arr = JSONArray()
        rules.forEach { rule ->
            arr.put(
                JSONObject().apply {
                    put("id", rule.id)
                    put("name", rule.name)
                    put("enabled", rule.enabled)
                    put("packageName", rule.packageName)
                    put("appLabel", rule.appLabel)
                    put("keywords", JSONArray(rule.keywords))
                    put("matchAll", rule.matchAll)
                    put("excludeKeywords", JSONArray(rule.excludeKeywords))
                    put("titleTemplate", rule.titleTemplate)
                    put("delayMinutes", rule.delayMinutes)
                    put("repeatInterval", rule.repeatInterval)
                    put("repeatUnit", rule.repeatUnit)
                    put("alertStrength", rule.alertStrength)
                    put("bypassDnd", rule.bypassDnd)
                    put("dedupeMinutes", rule.dedupeMinutes)
                    put("lastTriggeredMillis", rule.lastTriggeredMillis)
                    put("triggerCount", rule.triggerCount)
                }
            )
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RULES_JSON, arr.toString())
            .apply()
    }

    fun getLaunchableApps(context: Context): List<InstalledAppOption> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }
        return resolveInfos
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg }
                InstalledAppOption(packageName = pkg, label = label)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase(Locale.getDefault()) }
    }
}

/**
 * Remembers which reminder a rule last created, and how many source alerts it has collected,
 * so later alerts from the same rule are added to that reminder as notes instead of making duplicates.
 */
object RuleReminderLinks {
    private const val PREFS = "myreminder_rule_links"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun reminderId(context: Context, ruleId: String): Long = prefs(context).getLong("rid_$ruleId", 0L)

    fun alertCount(context: Context, ruleId: String): Int = prefs(context).getInt("count_$ruleId", 0)

    fun startNew(context: Context, ruleId: String, reminderId: Long) {
        prefs(context).edit().putLong("rid_$ruleId", reminderId).putInt("count_$ruleId", 1).apply()
    }

    /** Counts one more source alert and returns its number. */
    fun nextAlertNumber(context: Context, ruleId: String): Int {
        val next = alertCount(context, ruleId) + 1
        prefs(context).edit().putInt("count_$ruleId", next).apply()
        return next
    }

    fun noteLine(number: Int, whenMillis: Long, appLabel: String, title: String, text: String): String {
        val time = java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault()).format(java.util.Date(whenMillis))
        val detail = listOf(title.trim(), text.trim().replace('\n', ' ')).filter { it.isNotEmpty() }.joinToString(" - ").take(140)
        return "[#$number] $time - $appLabel: $detail"
    }
}

object NotificationRuleEngine {
    const val CHANNEL_RULE_CREATED = "reminder_rule_created_v1"

    fun ensureRuleCreatedChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_RULE_CREATED,
            "Rule Alert Confirmations",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Notifies when a notification rule creates a reminder alert"
            setBypassDnd(false)
        }
        nm.createNotificationChannel(channel)
    }

    fun postRuleCreatedNotification(
        context: Context,
        reminderId: Long,
        reminderTitle: String,
        sourceAppName: String,
        receivedAtMillis: Long
    ) {
        ensureRuleCreatedChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val dndActive = AlarmScheduler.isDoNotDisturbActive(context)

        val timeFormatted = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(receivedAtMillis))
        val bodyText = "Alert created based on $sourceAppName notification received at $timeFormatted"

        val openIntent = PendingIntent.getActivity(
            context,
            (reminderId.toInt() xor 0x1234567),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(ReminderWidgetProvider.EXTRA_WIDGET_ACTION, ReminderWidgetProvider.ACTION_OPEN_DETAIL)
                putExtra(ReminderWidgetProvider.EXTRA_REMINDER_ID, reminderId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_RULE_CREATED)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(reminderTitle.ifBlank { "Reminder alert created" })
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(openIntent)

        if (dndActive) {
            builder.setSilent(true)
        }

        val notifId = (reminderId.toInt() xor 0x55555555).let { if (it == 0) 999999 else it }
        nm.notify(notifId, builder.build())
    }

    fun matches(
        rule: NotificationRule,
        packageName: String,
        title: String,
        text: String = ""
    ): Boolean {
        if (!rule.enabled) return false
        if (!rule.appliesTo(packageName)) {
            return false
        }
        val combined = "$title $text".lowercase(Locale.getDefault()).trim()
        if (rule.excludeKeywords.any { ex ->
                ex.isNotBlank() && combined.contains(ex.lowercase(Locale.getDefault()))
            }
        ) {
            return false
        }
        val activeKeywords = rule.keywords.map { it.trim().lowercase(Locale.getDefault()) }.filter { it.isNotEmpty() }
        if (activeKeywords.isEmpty()) return true
        return if (rule.matchAll) {
            activeKeywords.all { kw -> combined.contains(kw) }
        } else {
            activeKeywords.any { kw -> combined.contains(kw) }
        }
    }

    fun formatTitle(
        rule: NotificationRule,
        appLabel: String,
        title: String,
        text: String = ""
    ): String {
        val cleanTitle = title.trim()
        val cleanText = text.trim()
        val cleanApp = appLabel.trim().ifBlank { rule.appLabel.trim() }.ifBlank { rule.packageName }
        val fallback = when {
            cleanTitle.isNotEmpty() && cleanText.isNotEmpty() -> "$cleanTitle: $cleanText"
            cleanTitle.isNotEmpty() -> cleanTitle
            cleanText.isNotEmpty() -> cleanText
            else -> rule.name.ifBlank { "Notification from $cleanApp" }
        }
        val rendered = rule.titleTemplate
            .replace("{title}", cleanTitle.ifBlank { cleanText }.ifBlank { fallback })
            .replace("{text}", cleanText.ifBlank { cleanTitle })
            .replace("{app}", cleanApp)
            .trim()
        return rendered.ifBlank { fallback }.take(140)
    }

    suspend fun createReminderSuspend(
        context: Context,
        rule: NotificationRule,
        packageName: String,
        appLabel: String,
        title: String,
        text: String = "",
        now: Long = System.currentTimeMillis()
    ): Long {
        val db = ReminderDatabase.getInstance(context)
        val dao = db.reminderDao()
        val converters = Converters()

        val resolvedAppName = appLabel.trim().ifBlank { rule.appLabel.trim() }.ifBlank { packageName }
        val reminderTitle = formatTitle(rule, resolvedAppName, title, text)
        val triggerMillis = now + rule.delayMinutes.coerceAtLeast(0) * 60_000L
        val repeatUnit = if (rule.repeatInterval > 0) {
            runCatching { RepeatUnit.valueOf(rule.repeatUnit) }.getOrDefault(RepeatUnit.MINUTE)
        } else {
            RepeatUnit.NONE
        }
        val repeatRule = RepeatRule(
            enabled = rule.repeatInterval > 0 && repeatUnit != RepeatUnit.NONE,
            interval = rule.repeatInterval.coerceAtLeast(1),
            unit = repeatUnit
        )

        val entity = ReminderEntity(
            title = reminderTitle,
            triggerTimeMillis = triggerMillis,
            repeatRuleJson = converters.repeatRuleToJson(repeatRule),
            placeName = resolvedAppName,
            categoryId = 1L,
            alertStrength = rule.alertStrength,
            bypassDnd = rule.bypassDnd,
            checklistJson = converters.checklistToJson(
                listOf(ChecklistItem(text = RuleReminderLinks.noteLine(1, now, resolvedAppName, title, text)))
            ),
            createdAtMillis = now,
            lastModifiedMillis = now
        )
        val newId = dao.insertReminder(entity)
        RuleReminderLinks.startNew(context, rule.id, newId)
        val saved = entity.copy(id = newId)
        AlarmScheduler.scheduleReminder(context, saved)
        ReminderWidgetProvider.notifyAllWidgets(context)

        postRuleCreatedNotification(
            context = context,
            reminderId = newId,
            reminderTitle = reminderTitle,
            sourceAppName = resolvedAppName,
            receivedAtMillis = now
        )
        return newId
    }

    fun createReminder(
        context: Context,
        rule: NotificationRule,
        packageName: String,
        appLabel: String,
        title: String,
        text: String = "",
        now: Long = System.currentTimeMillis()
    ) {
        runBlocking(Dispatchers.IO) {
            createReminderSuspend(
                context = context,
                rule = rule,
                packageName = packageName,
                appLabel = appLabel,
                title = title,
                text = text,
                now = now
            )
        }
    }

    fun handle(context: Context, sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == context.packageName) return
        if (sbn.isOngoing) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence("android.title")?.toString().orEmpty()
        val text = (extras.getCharSequence("android.bigText")
            ?: extras.getCharSequence("android.text")
            ?: extras.getCharSequence("android.subText"))?.toString().orEmpty()

        if (title.isBlank() && text.isBlank()) return

        val resolvedAppLabel = runCatching {
            val ai = context.packageManager.getApplicationInfo(pkg, 0)
            context.packageManager.getApplicationLabel(ai)?.toString()?.trim().orEmpty()
        }.getOrDefault("")

        val now = if (sbn.postTime > 0L) sbn.postTime else System.currentTimeMillis()
        val notification = sbn.notification
        val isGroupSummary = notification != null &&
            (notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY) != 0
        val notificationKey = sbn.key ?: ""
        val sourceInfo = buildString {
            append("posted ").append(SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(now)))
            append(" | id=").append(sbn.id)
            append(" | key=").append(notificationKey.takeLast(44))
            notification?.channelId?.let { append(" | channel=").append(it) }
            append(" | profile=").append(sbn.user?.toString() ?: "?")
            notification?.group?.let { append(" | group=").append(it.takeLast(20)) }
            if (isGroupSummary) append(" | GROUP SUMMARY")
            if (text.isNotBlank()) append(" | text: ").append(text.replace('\n', ' ').take(70))
        }

        runBlocking(Dispatchers.IO) {
            processNotificationSuspend(
                context = context.applicationContext,
                pkg = pkg,
                title = title,
                text = text,
                resolvedAppLabel = resolvedAppLabel,
                now = now,
                notificationKey = notificationKey,
                isGroupSummary = isGroupSummary,
                sourceInfo = sourceInfo
            )
        }
    }

    /** Notifications already handled, by key, so an updated notification with the same words is not counted again. */
    private val seenNotifications = object : LinkedHashMap<String, Pair<Int, Long>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Int, Long>>?): Boolean =
            size > 200
    }

    private val recentTexts = HashMap<String, Long>()

    /** Same app, same words, within 30 seconds: one real alert that the app posted twice. */
    private fun isSameTextJustSeen(pkg: String, title: String, text: String, now: Long): Boolean {
        val key = pkg + "|" + (title.trim() + "\u0000" + text.trim()).hashCode()
        synchronized(recentTexts) {
            val previous = recentTexts[key]
            recentTexts[key] = now
            if (recentTexts.size > 200) recentTexts.entries.removeAll { now - it.value > 60_000L }
            return previous != null && now - previous < 30_000L
        }
    }

    private fun isUnchangedRepeat(key: String, title: String, text: String, now: Long): Boolean {
        if (key.isBlank()) return false
        val hash = (title.trim() + "\u0000" + text.trim()).hashCode()
        synchronized(seenNotifications) {
            val previous = seenNotifications[key]
            seenNotifications[key] = hash to now
            return previous != null && previous.first == hash && now - previous.second < 6 * 3_600_000L
        }
    }

    suspend fun processNotificationSuspend(
        context: Context,
        pkg: String,
        title: String,
        text: String = "",
        resolvedAppLabel: String,
        now: Long = System.currentTimeMillis(),
        notificationKey: String = "",
        isGroupSummary: Boolean = false,
        sourceInfo: String = ""
    ) {
        val rules = NotificationRuleStore.load(context)
        if (rules.isEmpty()) return

        val repeatOfSameNotification = isUnchangedRepeat(notificationKey, title, text, now)

        var changed = false
        val updatedRules = rules.map { rule ->
            val samePackage = rule.enabled && rule.packageList.isNotEmpty() && rule.appliesTo(pkg)
            if (!matches(rule, pkg, title, text)) {
                // Only record misses for rules tied to this app, so the log shows why a rule did not fire.
                if (samePackage) {
                    RuleLog.record(
                        context, rule.name, pkg, title, RuleLog.NOT_MATCHED,
                        "Keywords did not match", sourceInfo = sourceInfo
                    )
                }
                rule
            } else if (isGroupSummary) {
                RuleLog.record(
                    context, rule.name, pkg, title, RuleLog.SKIPPED_SUMMARY,
                    "Matched, but this is the app's group summary notification, not a new message",
                    sourceInfo = sourceInfo
                )
                rule
            } else if (repeatOfSameNotification) {
                RuleLog.record(
                    context, rule.name, pkg, title, RuleLog.SKIPPED_UPDATE,
                    "Matched, but this same notification was already handled and only updated",
                    sourceInfo = sourceInfo
                )
                rule
            } else if (isSameTextJustSeen(pkg, title, text, now)) {
                RuleLog.record(
                    context, rule.name, pkg, title, RuleLog.SKIPPED_DUPLICATE,
                    "Matched, but the same text arrived a few seconds ago",
                    sourceInfo = sourceInfo
                )
                rule
            } else {
                try {
                    val dao = ReminderDatabase.getInstance(context).reminderDao()
                    val label = resolvedAppLabel.ifBlank { rule.appLabel }.ifBlank { pkg }
                    val linkedId = RuleReminderLinks.reminderId(context, rule.id)
                    val live = if (linkedId > 0L) dao.getReminderById(linkedId) else null
                    if (live != null && !live.isDeleted && !live.isCompleted) {
                        // An open reminder from this rule exists: add this alert to it as a numbered note.
                        val number = RuleReminderLinks.nextAlertNumber(context, rule.id)
                        val converters = Converters()
                        val items = live.getChecklistItems() +
                            ChecklistItem(text = RuleReminderLinks.noteLine(number, now, label, title, text))
                        dao.updateReminder(
                            live.copy(
                                checklistJson = converters.checklistToJson(items),
                                lastModifiedMillis = System.currentTimeMillis()
                            )
                        )
                        ReminderWidgetProvider.notifyAllWidgets(context)
                        RuleLog.record(
                            context, rule.name, pkg, title, RuleLog.APPENDED,
                            "Added as alert #$number to the open reminder \"${live.title}\"",
                            reminderId = live.id,
                            sourceInfo = sourceInfo
                        )
                    } else {
                        val newId = createReminderSuspend(
                            context = context,
                            rule = rule,
                            packageName = pkg,
                            appLabel = label,
                            title = title,
                            text = text,
                            now = now
                        )
                        RuleLog.record(
                            context, rule.name, pkg, title, RuleLog.CREATED,
                            "Created: " + formatTitle(rule, label, title, text),
                            reminderId = newId,
                            sourceInfo = sourceInfo
                        )
                    }
                    changed = true
                    rule.copy(
                        lastTriggeredMillis = now,
                        triggerCount = rule.triggerCount + 1
                    )
                } catch (e: Exception) {
                    RuleLog.record(
                        context, rule.name, pkg, title, RuleLog.ERROR,
                        e.localizedMessage ?: "Could not create the reminder",
                        sourceInfo = sourceInfo
                    )
                    rule
                }
            }
        }
        if (changed) {
            NotificationRuleStore.save(context, updatedRules)
        }
    }
}

class IncomingNotificationListener : NotificationListenerService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == applicationContext.packageName) return
        if (sbn.isOngoing) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence("android.title")?.toString().orEmpty()
        val text = (extras.getCharSequence("android.bigText")
            ?: extras.getCharSequence("android.text")
            ?: extras.getCharSequence("android.subText"))?.toString().orEmpty()

        if (title.isBlank() && text.isBlank()) return

        val resolvedAppLabel = runCatching {
            val ai = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(ai)?.toString()?.trim().orEmpty()
        }.getOrDefault("")

        val now = if (sbn.postTime > 0L) sbn.postTime else System.currentTimeMillis()

        serviceScope.launch {
            NotificationRuleEngine.processNotificationSuspend(
                context = applicationContext,
                pkg = pkg,
                title = title,
                text = text,
                resolvedAppLabel = resolvedAppLabel,
                now = now
            )
        }
    }
}