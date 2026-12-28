package com.example.myreminder

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

const val HOME_PAGE_TITLE = "Default category"

private data class SettingsEntry(val title: String, val hint: String, val icon: ImageVector)

private val settingsGroups = listOf(
    "General" to listOf(
        SettingsEntry(HOME_PAGE_TITLE, "", Icons.Outlined.Home),
        SettingsEntry("Quick add", "Preset times and places", Icons.Outlined.AddCircle),
        SettingsEntry("Swiping", "Swipe to delete distance", Icons.Outlined.SwipeLeft),
        SettingsEntry("Appearance", "Theme and alert background", Icons.Outlined.Palette)
    ),
    "Alerts" to listOf(
        SettingsEntry("Alert style", "Sound, vibration, strength", Icons.Outlined.Notifications),
        SettingsEntry("Heads-up alert", "Pop-up behaviour", Icons.Outlined.NotificationsActive),
        SettingsEntry("Snooze and repeat", "Snooze length and repeats", Icons.Outlined.Snooze),
        SettingsEntry("Do Not Disturb", "Alerts during DND", Icons.Outlined.DoNotDisturbOn),
        SettingsEntry("Galaxy Watch", "Watch vibration and repeat", Icons.Outlined.Watch)
    ),
    "Data and AI" to listOf(
        SettingsEntry("Backup", "Scheduled backup and folder", Icons.Outlined.Backup),
        SettingsEntry("Cleanup", "Retention and duplicates", Icons.Outlined.DeleteSweep),
        SettingsEntry("AI screenshot import (Google Gemini)", "API key and model", Icons.Outlined.AutoAwesome),
        SettingsEntry("Import log", "Screenshot import diagnostics", Icons.Outlined.Description),
        SettingsEntry("Reminder log", "Alert history", Icons.Outlined.History)
    )
)

@Composable
fun SettingsHeader(page: String?, onBack: () -> Unit, onDone: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 4.dp).heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (page != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
            }
        } else {
            Spacer(Modifier.width(12.dp))
        }
        Text(
            when {
                page == null -> "Settings"
                page.startsWith("AI screenshot") -> "AI screenshot import"
                else -> page
            },
            color = TextPrimary,
            fontSize = if (page == null) 26.sp else 20.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 4.dp)
        )
        if (page == null) {
            TextButton(onClick = onDone) { Text("Done", color = AccentBlue, fontSize = 15.sp) }
        }
    }
}

@Composable
fun SettingsMenu(defaultCategoryName: String, onOpen: (String) -> Unit) {
    Column {
        settingsGroups.forEach { (group, entries) ->
            Text(
                group,
                color = AccentBlue,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 6.dp)
            )
            SettingsPanel(padding = 0) {
                entries.forEach { entry ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { onOpen(entry.title) }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                                .background(AccentBlue.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(entry.icon, contentDescription = null, tint = AccentBlue, modifier = Modifier.size(20.dp))
                        }
                        Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(entry.title.substringBefore(" ("), color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(
                                if (entry.title == HOME_PAGE_TITLE) defaultCategoryName else entry.hint,
                                color = TextSecondary,
                                fontSize = 12.sp
                            )
                        }
                        Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = TextSecondary)
                    }
                }
            }
        }
    }
}

/** Radio-style list: which category the home screen opens with. */
@Composable
fun DefaultCategoryPicker(categories: List<CategoryEntity>, selectedId: Long?, onSelect: (Long?) -> Unit) {
    val options = listOf<Pair<Long?, String>>(null to "All reminders", FAVORITE_CATEGORY_ID to "Favorite") +
        categories.map { it.id to it.name }
    SettingsPanel(padding = 0) {
        options.forEach { (id, name) ->
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onSelect(id) }.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(name, color = TextPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                if (id == selectedId) Icon(Icons.Filled.Check, contentDescription = "Selected", tint = AccentBlue)
            }
        }
    }
}

@Composable
fun SettingsPanel(padding: Int = 16, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(20.dp), color = CardWhite, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(padding.dp), content = content)
    }
}
