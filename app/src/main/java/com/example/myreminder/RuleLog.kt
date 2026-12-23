package com.example.myreminder

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Records what notification rules did with each notification they looked at, so a rule that
 * does not fire can be understood. Stored as JSON in the app's private files folder.
 */
object RuleLog {
    const val CREATED = "CREATED"
    const val NOT_MATCHED = "NOT_MATCHED"
    const val SKIPPED_DUPLICATE = "SKIPPED_DUPLICATE"
    const val ERROR = "ERROR"
    const val APPENDED = "APPENDED"
    const val SKIPPED_UPDATE = "SKIPPED_UPDATE"
    const val SKIPPED_SUMMARY = "SKIPPED_SUMMARY"

    data class Entry(
        val timeMillis: Long,
        val ruleName: String,
        val packageName: String,
        val notificationTitle: String,
        val result: String,
        val detail: String,
        val reminderId: Long = 0L,
        val sourceInfo: String = ""
    )

    private const val FILE_NAME = "rule_activity_log.json"
    private const val MAX_ENTRIES = 300
    private val lock = Any()

    fun resultLabel(result: String): String = when (result) {
        CREATED -> "Created a reminder"
        APPENDED -> "Added to the open reminder"
        NOT_MATCHED -> "Did not match"
        SKIPPED_DUPLICATE -> "Skipped (already fired recently)"
        SKIPPED_UPDATE -> "Skipped (same notification updated)"
        SKIPPED_SUMMARY -> "Skipped (group summary)"
        ERROR -> "Error"
        else -> result
    }

    private fun file(context: Context) =
        java.io.File(context.applicationContext.filesDir, FILE_NAME)

    private fun readAll(context: Context): MutableList<Entry> {
        val f = file(context)
        if (!f.exists()) return mutableListOf()
        return try {
            val arr = JSONArray(f.readText())
            val out = mutableListOf<Entry>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    Entry(
                        timeMillis = o.optLong("t"),
                        ruleName = o.optString("rule", ""),
                        packageName = o.optString("pkg", ""),
                        notificationTitle = o.optString("title", ""),
                        result = o.optString("result", ""),
                        detail = o.optString("detail", ""),
                        reminderId = o.optLong("rid", 0L),
                        sourceInfo = o.optString("src", "")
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
            val arr = JSONArray()
            list.forEach { e ->
                arr.put(
                    JSONObject().apply {
                        put("t", e.timeMillis)
                        put("rule", e.ruleName)
                        put("pkg", e.packageName)
                        put("title", e.notificationTitle)
                        put("result", e.result)
                        put("detail", e.detail)
                        if (e.reminderId > 0L) put("rid", e.reminderId)
                        if (e.sourceInfo.isNotEmpty()) put("src", e.sourceInfo)
                    }
                )
            }
            file(context).writeText(arr.toString())
        } catch (_: Exception) {
        }
    }

    fun record(
        context: Context,
        ruleName: String,
        packageName: String,
        notificationTitle: String,
        result: String,
        detail: String,
        reminderId: Long = 0L,
        sourceInfo: String = ""
    ) {
        try {
            synchronized(lock) {
                val list = readAll(context)
                list.add(
                    Entry(
                        timeMillis = System.currentTimeMillis(),
                        ruleName = ruleName.ifBlank { "(unnamed rule)" },
                        packageName = packageName,
                        notificationTitle = notificationTitle.take(80),
                        result = result,
                        detail = detail.take(160),
                        reminderId = reminderId,
                        sourceInfo = sourceInfo.take(400)
                    )
                )
                val days = AlertPreferences.getLogRetentionDays(context)
                if (days > 0) {
                    val cutoff = System.currentTimeMillis() - days * 86_400_000L
                    list.removeAll { it.timeMillis < cutoff }
                }
                while (list.size > MAX_ENTRIES) list.removeAt(0)
                writeAll(context, list)
            }
        } catch (_: Exception) {
        }
    }

    /** Newest first. */
    fun getAll(context: Context): List<Entry> = synchronized(lock) {
        readAll(context).sortedByDescending { it.timeMillis }
    }

    fun exportJsonArray(context: Context): JSONArray {
        synchronized(lock) {
            val f = file(context)
            if (!f.exists()) return JSONArray()
            return runCatching { JSONArray(f.readText()) }.getOrElse { JSONArray() }
        }
    }

    fun importJsonArray(context: Context, arr: JSONArray?) {
        if (arr == null || arr.length() == 0) return
        synchronized(lock) {
            val existing = readAll(context).toMutableList()
            val seen = existing.map { "${it.timeMillis}|${it.ruleName}|${it.packageName}|${it.notificationTitle}|${it.result}" }.toMutableSet()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val entry = Entry(
                    timeMillis = o.optLong("t", o.optLong("timeMillis", 0L)),
                    ruleName = o.optString("rule", o.optString("ruleName", "")),
                    packageName = o.optString("pkg", o.optString("packageName", "")),
                    notificationTitle = o.optString("title", o.optString("notificationTitle", "")),
                    result = o.optString("result", ""),
                    detail = o.optString("detail", ""),
                    reminderId = o.optLong("rid", o.optLong("reminderId", 0L)),
                    sourceInfo = o.optString("src", o.optString("sourceInfo", ""))
                )
                val key = "${entry.timeMillis}|${entry.ruleName}|${entry.packageName}|${entry.notificationTitle}|${entry.result}"
                if (seen.add(key)) {
                    existing.add(entry)
                }
            }
            writeAll(context, existing.sortedByDescending { it.timeMillis }.take(MAX_ENTRIES))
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

    /** Explains in words whether [rule] would act on a notification, for the Test section. */
    fun explain(rule: NotificationRule, pkg: String, title: String, text: String): String {
        if (!rule.enabled) return "Rule is turned off."
        if (!rule.appliesTo(pkg)) {
            return "Different app (this rule is for ${rule.appLabel.ifBlank { rule.packageName }})."
        }
        val combined = "$title $text".lowercase(Locale.getDefault())
        val excluded = rule.excludeKeywords.firstOrNull { ex ->
            ex.isNotBlank() && combined.contains(ex.lowercase(Locale.getDefault()))
        }
        if (excluded != null) return "Blocked by the exclude word \"$excluded\"."
        if (!NotificationRuleEngine.matches(rule, pkg, title, text)) {
            return if (rule.matchAll) "Not every keyword was found." else "No keyword was found."
        }
        val reminderTitle = NotificationRuleEngine.formatTitle(rule, rule.appLabel, title, text)
        return "Matches. Would create: \"$reminderTitle\" in ${rule.delayMinutes} min."
    }
}

@Composable
fun RuleActivityDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var entries by remember { mutableStateOf(RuleLog.getAll(context)) }
    var showTest by remember { mutableStateOf(false) }
    var testPackage by remember { mutableStateOf("") }
    var testTitle by remember { mutableStateOf("") }
    var testText by remember { mutableStateOf("") }
    var testResults by remember { mutableStateOf<List<String>>(emptyList()) }
    val rules = remember { NotificationRuleStore.load(context) }
    val timeFormat = remember { SimpleDateFormat("EEE, MMM d, h:mm:ss a", Locale.getDefault()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardWhite,
        title = { Text("Rule activity", color = TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !showTest,
                        onClick = { showTest = false },
                        label = { Text("Activity", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = showTest,
                        onClick = { showTest = true },
                        label = { Text("Test a rule", fontSize = 12.sp) }
                    )
                }
                if (!showTest) {
                    if (entries.isEmpty()) {
                        Text(
                            "Nothing recorded yet. Entries appear when a notification from an app with a rule arrives.",
                            color = TextSecondary,
                            fontSize = 13.sp
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 380.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            itemsIndexed(entries) { _, e ->
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        "${e.ruleName}: ${RuleLog.resultLabel(e.result)}",
                                        color = TextPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp
                                    )
                                    Text(
                                        timeFormat.format(Date(e.timeMillis)),
                                        color = TextSecondary,
                                        fontSize = 12.sp
                                    )
                                    if (e.notificationTitle.isNotBlank()) {
                                        Text(
                                            "Notification: ${e.notificationTitle}",
                                            color = TextSecondary,
                                            fontSize = 12.sp
                                        )
                                    }
                                    if (e.detail.isNotBlank()) {
                                        Text(e.detail, color = AccentBlue, fontSize = 12.sp)
                                    }
                                    if (e.packageName.isNotBlank()) {
                                        Text("App: ${e.packageName}", color = TextSecondary, fontSize = 11.sp)
                                    }
                                    if (e.sourceInfo.isNotBlank()) {
                                        Text(e.sourceInfo, color = TextSecondary, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                } else {
                  Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                  ) {
                    Text(
                        "Type a sample notification and see what each rule would do. Nothing is created.",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                    val rulePackages = rules.flatMap { it.packageList }.distinct()
                    if (rulePackages.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            rulePackages.take(3).forEach { pkg ->
                                FilterChip(
                                    selected = testPackage == pkg,
                                    onClick = { testPackage = pkg },
                                    label = { Text(pkg.substringAfterLast('.'), fontSize = 12.sp) }
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = testPackage,
                        onValueChange = { testPackage = it.trim() },
                        label = { Text("App package") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = testTitle,
                        onValueChange = { testTitle = it },
                        label = { Text("Notification title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = testText,
                        onValueChange = { testText = it },
                        label = { Text("Notification text") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            testResults = if (rules.isEmpty()) {
                                listOf("There are no rules yet. Add one from Notification rules.")
                            } else {
                                rules.map { rule ->
                                    "${rule.name.ifBlank { "(unnamed rule)" }}: " +
                                        RuleLog.explain(rule, testPackage, testTitle, testText)
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Test", color = AccentBlue)
                    }
                    testResults.forEach { line ->
                        Text(line, color = TextPrimary, fontSize = 13.sp)
                    }
                  }
                }
            }
        },
        dismissButton = {
            if (!showTest) {
                TextButton(
                    onClick = {
                        RuleLog.clear(context)
                        entries = RuleLog.getAll(context)
                    }
                ) {
                    Text("Clear", color = TextSecondary)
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
