package com.example.myreminder

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Checklist on a home card: tickable for Shopping reminders, a short preview for the rest. */
@Composable
fun CardChecklist(reminder: ReminderEntity, items: List<ChecklistItem>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { ReminderDatabase.getInstance(context).reminderDao() }
    val categories by remember { dao.getAllCategories() }.collectAsState(initial = emptyList())
    val shopping = categories.any { it.id == reminder.categoryId && it.name.equals("Shopping", ignoreCase = true) }

    if (!shopping || reminder.isCompleted || reminder.isDeleted) {
        items.take(3).forEach { Text("${if (it.isChecked) "✓" else "○"} ${it.text}", fontSize = 14.sp, color = TextSecondary) }
        return
    }
    items.forEach { entry ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(entry.isChecked, onCheckedChange = { checked ->
                scope.launch {
                    val updated = items.map { if (it.id == entry.id) it.copy(isChecked = checked) else it }
                    withContext(Dispatchers.IO) {
                        dao.updateReminder(reminder.copy(
                            checklistJson = Converters().checklistToJson(updated),
                            lastModifiedMillis = System.currentTimeMillis()
                        ))
                    }
                    ReminderWidgetProvider.notifyAllWidgets(context)
                }
            })
            Text(entry.text, fontSize = 15.sp, color = TextPrimary,
                textDecoration = if (entry.isChecked) TextDecoration.LineThrough else null)
        }
    }
}
