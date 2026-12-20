package com.example.myreminder

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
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

/** Heads-up time: an extra early alert before the reminder is due. 0 means alert only at the due time. */
object LeadTime {
    fun describe(minutes: Int): String = when {
        minutes <= 0 -> "At time of alert only"
        minutes % 1440 == 0 -> "${minutes / 1440} day${if (minutes / 1440 == 1) "" else "s"} before"
        minutes % 60 == 0 -> "${minutes / 60} hour${if (minutes / 60 == 1) "" else "s"} before"
        else -> "$minutes minute${if (minutes == 1) "" else "s"} before"
    }

    fun describeChoice(value: Int?, defaultMinutes: Int): String =
        if (value == null) "Default (${describe(defaultMinutes)})" else describe(value)

    /** Short wording used inside a notification: "in 1 hour". */
    fun inWords(minutes: Int): String = when {
        minutes % 1440 == 0 && minutes >= 1440 -> "in ${minutes / 1440} day${if (minutes / 1440 == 1) "" else "s"}"
        minutes % 60 == 0 && minutes >= 60 -> "in ${minutes / 60} hour${if (minutes / 60 == 1) "" else "s"}"
        else -> "in $minutes minute${if (minutes == 1) "" else "s"}"
    }
}

/**
 * Picks the heads-up time. With [allowDefault] true (the reminder screen) there is a "Use default" choice
 * that follows the setting in Settings; the Settings screen itself passes false.
 */
@Composable
fun LeadTimeDialog(
    current: Int?,
    allowDefault: Boolean,
    defaultMinutes: Int,
    onSelect: (Int?) -> Unit,
    onDismiss: () -> Unit
) {
    val presets = listOf(0, 10, 60, 1440)
    val startsCustom = current != null && current !in presets
    var customNumber by remember {
        mutableStateOf(
            when {
                !startsCustom || current == null -> "30"
                current % 1440 == 0 -> (current / 1440).toString()
                current % 60 == 0 -> (current / 60).toString()
                else -> current.toString()
            }
        )
    }
    var customUnit by remember {
        mutableStateOf(
            when {
                !startsCustom || current == null -> 0
                current % 1440 == 0 -> 2
                current % 60 == 0 -> 1
                else -> 0
            }
        )
    }

    fun customMinutes(): Int? {
        val n = customNumber.toIntOrNull() ?: return null
        if (n <= 0) return null
        return when (customUnit) {
            2 -> n * 1440
            1 -> n * 60
            else -> n
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardWhite,
        title = { Text("Heads-up alert", color = TextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(
                    "An extra early alert before the reminder is due. The normal alert still comes at the due time.",
                    fontSize = 12.sp,
                    color = TextSecondary
                )
                Spacer(modifier = Modifier.height(8.dp))
                @Composable
                fun choice(label: String, selected: Boolean, onClick: () -> Unit) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onClick)
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = selected, onClick = onClick)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(label, color = TextPrimary, fontSize = 15.sp)
                    }
                }
                if (allowDefault) {
                    choice("Use default (${LeadTime.describe(defaultMinutes)})", current == null) { onSelect(null) }
                }
                choice("At time of alert only", current == 0) { onSelect(0) }
                choice("10 minutes before", current == 10) { onSelect(10) }
                choice("1 hour before", current == 60) { onSelect(60) }
                choice("1 day before", current == 1440) { onSelect(1440) }
                Spacer(modifier = Modifier.height(6.dp))
                Text("Custom", color = AccentBlue, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = customNumber,
                        onValueChange = { customNumber = it.filter { c -> c.isDigit() }.take(4) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.width(84.dp)
                    )
                    listOf("minutes", "hours", "days").forEachIndexed { index, label ->
                        FilterChip(
                            selected = customUnit == index,
                            onClick = { customUnit = index },
                            label = { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = customMinutes() != null,
                onClick = { customMinutes()?.let { onSelect(it) } }
            ) {
                Text("Set custom", color = AccentBlue, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = TextSecondary) }
        }
    )
}
