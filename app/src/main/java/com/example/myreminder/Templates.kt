package com.example.myreminder

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.UUID

/** Saved reminder setups (title, repeat, alert strength, category, place, time of day) that can be reused in one tap. */
object ReminderTemplates {
    data class Template(
        val id: String,
        val title: String,
        val repeatRuleJson: String,
        val placeName: String?,
        val categoryId: Long,
        val alertStrength: String,
        val isAllDay: Boolean,
        val checklistJson: String,
        /** Minutes after midnight, or null when the reminder had no time. */
        val timeOfDayMinutes: Int?
    )

    private const val PREFS = "myreminder_templates"
    private const val KEY_JSON = "templates_json"

    fun load(context: Context): List<Template> {
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                Template(
                    id = o.optString("id", UUID.randomUUID().toString()),
                    title = o.optString("title", ""),
                    repeatRuleJson = o.optString("repeatRuleJson", ""),
                    placeName = if (o.isNull("placeName")) null else o.optString("placeName"),
                    categoryId = o.optLong("categoryId", 1L),
                    alertStrength = o.optString("alertStrength", AlertStrength.MEDIUM.name),
                    isAllDay = o.optBoolean("isAllDay", false),
                    checklistJson = o.optString("checklistJson", ""),
                    timeOfDayMinutes = if (o.isNull("timeOfDayMinutes")) null else o.optInt("timeOfDayMinutes")
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun save(context: Context, list: List<Template>) {
        val arr = JSONArray()
        list.forEach { t ->
            arr.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("title", t.title)
                    put("repeatRuleJson", t.repeatRuleJson)
                    put("placeName", t.placeName ?: JSONObject.NULL)
                    put("categoryId", t.categoryId)
                    put("alertStrength", t.alertStrength)
                    put("isAllDay", t.isAllDay)
                    put("checklistJson", t.checklistJson)
                    put("timeOfDayMinutes", t.timeOfDayMinutes ?: JSONObject.NULL)
                }
            )
        }
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_JSON, arr.toString()).apply()
    }

    fun addFromReminder(context: Context, r: ReminderEntity) {
        val minutes = r.triggerTimeMillis?.let { millis ->
            val cal = Calendar.getInstance().apply { timeInMillis = millis }
            cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        }
        val template = Template(
            id = UUID.randomUUID().toString(),
            title = r.title,
            repeatRuleJson = r.repeatRuleJson,
            placeName = r.placeName,
            categoryId = r.categoryId,
            alertStrength = r.alertStrength,
            isAllDay = r.isAllDay,
            checklistJson = r.checklistJson,
            timeOfDayMinutes = minutes
        )
        save(context, load(context) + template)
    }

    fun delete(context: Context, id: String) {
        save(context, load(context).filterNot { it.id == id })
    }

    /** The next time the template's time of day occurs (today if still ahead, otherwise tomorrow). */
    fun nextTriggerFor(t: Template, nowMillis: Long): Long? {
        val minutes = t.timeOfDayMinutes ?: return null
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMillis
            set(Calendar.HOUR_OF_DAY, minutes / 60)
            set(Calendar.MINUTE, minutes % 60)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (cal.timeInMillis <= nowMillis + 60_000L) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    fun summary(t: Template): String {
        val parts = mutableListOf<String>()
        t.timeOfDayMinutes?.let { m ->
            val h24 = m / 60
            val h12 = if (h24 % 12 == 0) 12 else h24 % 12
            parts.add(String.format(Locale.getDefault(), "%d:%02d %s", h12, m % 60, if (h24 < 12) "AM" else "PM"))
        }
        if (t.repeatRuleJson.contains("\"enabled\":true")) parts.add("repeats")
        parts.add(t.alertStrength.lowercase(Locale.getDefault()))
        return parts.joinToString(" • ")
    }
}

@Composable
fun TemplatesDialog(
    activeReminders: List<ReminderEntity>,
    onUseTemplate: (ReminderTemplates.Template) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var templates by remember { mutableStateOf(ReminderTemplates.load(context)) }
    var showPicker by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardWhite,
        title = { Text("Templates", color = TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (templates.isEmpty()) {
                    Text(
                        "No templates yet. Save an existing reminder as a template, then add it again in one tap.",
                        color = TextSecondary,
                        fontSize = 13.sp
                    )
                }
                templates.forEach { t ->
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(t.title, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(ReminderTemplates.summary(t), color = TextSecondary, fontSize = 12.sp)
                        }
                        TextButton(onClick = { onUseTemplate(t); onDismiss() }) {
                            Text("Use", color = AccentBlue, fontWeight = FontWeight.Bold)
                        }
                        TextButton(
                            onClick = {
                                ReminderTemplates.delete(context, t.id)
                                templates = ReminderTemplates.load(context)
                            }
                        ) {
                            Text("Delete", color = PastTimeOrange)
                        }
                    }
                }
                OutlinedButton(onClick = { showPicker = !showPicker }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (showPicker) "Hide list" else "Save a reminder as a template", color = AccentBlue)
                }
                if (showPicker) {
                    if (activeReminders.isEmpty()) {
                        Text("You have no active reminders to save.", color = TextSecondary, fontSize = 12.sp)
                    }
                    activeReminders.take(40).forEach { r ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                r.title,
                                color = TextPrimary,
                                fontSize = 13.sp,
                                maxLines = 2,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    ReminderTemplates.addFromReminder(context, r)
                                    templates = ReminderTemplates.load(context)
                                    showPicker = false
                                }
                            ) {
                                Text("Save", color = AccentBlue, fontWeight = FontWeight.Bold)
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
