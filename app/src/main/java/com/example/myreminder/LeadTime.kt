package com.example.myreminder

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Heads-up alerts: one or more early alerts before a reminder is due (for example 1 day before AND
 * 30 minutes before). An empty list means "alert only at the due time".
 */
object LeadTime {
    const val MAX_HEADS_UP = 5

    fun one(minutes: Int): String = when {
        minutes % 1440 == 0 -> "${minutes / 1440} day${if (minutes / 1440 == 1) "" else "s"}"
        minutes % 60 == 0 -> "${minutes / 60} hour${if (minutes / 60 == 1) "" else "s"}"
        else -> "$minutes minute${if (minutes == 1) "" else "s"}"
    }

    /** "30 minutes before", "1 day and 30 minutes before", or "At time of alert only". */
    fun describe(leads: List<Int>): String {
        val sorted = leads.filter { it > 0 }.distinct().sortedDescending()
        if (sorted.isEmpty()) return "At time of alert only"
        val parts = sorted.map { one(it) }
        val joined = if (parts.size == 1) parts[0] else parts.dropLast(1).joinToString(", ") + " and " + parts.last()
        return "$joined before"
    }

    fun describeChoice(value: List<Int>?, defaultLeads: List<Int>): String =
        if (value == null) "Default (${describe(defaultLeads)})" else describe(value)

    /** Short wording used inside a notification: "in 1 hour". */
    fun inWords(minutes: Int): String = "in " + one(minutes)

    /** Saved form of a reminder's heads-ups: null means "use the default", "0" means none, otherwise "1440,30". */
    fun format(leads: List<Int>): String {
        val clean = leads.filter { it > 0 }.distinct().sortedDescending().take(MAX_HEADS_UP)
        return if (clean.isEmpty()) "0" else clean.joinToString(",")
    }

    fun parse(csv: String?): List<Int>? {
        if (csv == null) return null
        if (csv.trim() == "0") return emptyList()
        return csv.split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it > 0 }
            .distinct().sortedDescending().take(MAX_HEADS_UP)
    }
}

/**
 * Picks the heads-up alerts. Several can be ticked at once. With [allowDefault] true (the reminder screen) there
 * is a "Use default" choice that follows the setting in Settings; the Settings screen passes false.
 */
@Composable
fun LeadTimeDialog(
    current: List<Int>?,
    allowDefault: Boolean,
    defaultLeads: List<Int>,
    onSelect: (List<Int>?) -> Unit,
    onDismiss: () -> Unit
) {
    val presets = listOf(10, 30, 60, 1440)
    var useDefault by remember { mutableStateOf(allowDefault && current == null) }
    var selected by remember { mutableStateOf((current ?: emptyList()).toSet()) }
    var customNumber by remember { mutableStateOf("") }
    var customUnit by remember { mutableStateOf(0) }
    var customError by remember { mutableStateOf<String?>(null) }
    var limitMessage by remember { mutableStateOf(false) }

    fun toggle(minutes: Int) {
        useDefault = false
        selected = if (minutes in selected) {
            limitMessage = false
            selected - minutes
        } else if (selected.size >= LeadTime.MAX_HEADS_UP) {
            limitMessage = true
            selected
        } else {
            selected + minutes
        }
    }

    fun customMinutes(): Int? {
        val n = customNumber.toIntOrNull() ?: return null
        if (n <= 0) return null
        val mult = when (customUnit) {
            2 -> 1440L
            1 -> 60L
            else -> 1L
        }
        val total = n.toLong() * mult
        if (total <= 0L || total > Int.MAX_VALUE.toLong()) return null
        return total.toInt()
    }

    val customEntries = selected.filter { it !in presets }.sortedDescending()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardWhite,
        title = { Text("Heads-up alerts", color = TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    "Tick one or more early alerts. The normal alert still comes at the due time.",
                    fontSize = 12.sp,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (allowDefault) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                useDefault = true
                                selected = emptySet()
                            },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = useDefault, onClick = { useDefault = true; selected = emptySet() })
                        Text("Use default (${LeadTime.describe(defaultLeads)})", color = TextPrimary, fontSize = 15.sp)
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            useDefault = false
                            selected = emptySet()
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = !useDefault && selected.isEmpty(),
                        onClick = { useDefault = false; selected = emptySet() }
                    )
                    Text("At time of alert only", color = TextPrimary, fontSize = 15.sp)
                }
                presets.forEach { minutes ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { toggle(minutes) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = minutes in selected, onCheckedChange = { toggle(minutes) })
                        Text("${LeadTime.one(minutes)} before", color = TextPrimary, fontSize = 15.sp)
                    }
                }
                customEntries.forEach { minutes ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { toggle(minutes) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = true, onCheckedChange = { toggle(minutes) })
                        Text("${LeadTime.one(minutes)} before", color = TextPrimary, fontSize = 15.sp)
                    }
                }
                if (limitMessage) {
                    Text(
                        "You can set up to ${LeadTime.MAX_HEADS_UP} heads-up alerts.",
                        fontSize = 12.sp,
                        color = PastTimeOrange
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text("Add another time", color = AccentBlue, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = customNumber,
                        onValueChange = { customNumber = it.filter { c -> c.isDigit() }.take(4) },
                        singleLine = true,
                        placeholder = { Text("5") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(96.dp)
                    )
                    OutlinedButton(
                        enabled = customMinutes() != null,
                        onClick = {
                            val mins = customMinutes()
                            if (mins == null) {
                                customError = "Enter a valid number"
                            } else if (mins !in selected && selected.size >= LeadTime.MAX_HEADS_UP) {
                                limitMessage = true
                                customError = null
                            } else {
                                customError = null
                                toggle(mins)
                                customNumber = ""
                            }
                        }
                    ) {
                        Text("Add", color = AccentBlue)
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("minutes", "hours", "days").forEachIndexed { index, label ->
                        FilterChip(
                            selected = customUnit == index,
                            onClick = {
                                customUnit = index
                                customError = null
                            },
                            label = { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                if (customError != null) {
                    Text(
                        text = customError!!,
                        fontSize = 12.sp,
                        color = PastTimeOrange,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSelect(if (useDefault) null else selected.toList().sortedDescending())
                }
            ) {
                Text("Done", color = AccentBlue, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = TextSecondary) }
        }
    )
}
