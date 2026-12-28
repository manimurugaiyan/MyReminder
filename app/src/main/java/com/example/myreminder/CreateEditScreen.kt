package com.example.myreminder

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun CreateEditScreen(
    isEditing: Boolean,
    title: String,
    onTitleChange: (String) -> Unit,
    checklist: List<ChecklistItem>,
    onChecklistChange: (List<ChecklistItem>) -> Unit,
    imageUri: String?,
    onImageUriChange: (String?) -> Unit,
    triggerMillis: Long?,
    onTriggerMillisChange: (Long?) -> Unit,
    isAllDay: Boolean,
    onIsAllDayChange: (Boolean) -> Unit,
    placeName: String,
    onPlaceNameChange: (String) -> Unit,
    categories: List<CategoryEntity>,
    selectedCategoryId: Long,
    onCategorySelect: (Long) -> Unit,
    alertStrength: AlertStrength,
    onAlertStrengthChange: (AlertStrength) -> Unit,
    bypassDnd: Boolean = false,
    onBypassDndChange: (Boolean) -> Unit = {},
    alertLeads: List<Int>? = null,
    defaultLeads: List<Int> = emptyList(),
    onAlertLeadsChange: (List<Int>?) -> Unit = {},
    repeatRule: RepeatRule,
    isStarred: Boolean,
    onToggleStar: () -> Unit,
    onOpenRepeatScreen: () -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit
) {
    val context = LocalContext.current
    var showAlertMenu by remember { mutableStateOf(false) }
    var showLeadDialog by remember { mutableStateOf(false) }
    var showCategoryMenu by remember { mutableStateOf(false) }
    var isPlaceExpanded by remember { mutableStateOf(placeName.isNotEmpty()) }
    val showPresetTimes = remember { AlertPreferences.isShowPresetTimes(context) }
    val showPresetPlaces = remember { AlertPreferences.isShowPresetPlaces(context) }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) onImageUriChange(uri.toString())
    }

    fun openDatePicker() {
        val cal = Calendar.getInstance().apply {
            timeInMillis = triggerMillis ?: System.currentTimeMillis()
        }
        DatePickerDialog(
            context,
            { _, year, month, day ->
                cal.set(Calendar.YEAR, year)
                cal.set(Calendar.MONTH, month)
                cal.set(Calendar.DAY_OF_MONTH, day)
                onTriggerMillisChange(cal.timeInMillis)
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    fun openTimePicker() {
        val cal = Calendar.getInstance().apply {
            timeInMillis = triggerMillis ?: System.currentTimeMillis()
        }
        TimePickerDialog(
            context,
            { _, hour, minute ->
                cal.set(Calendar.HOUR_OF_DAY, hour)
                cal.set(Calendar.MINUTE, minute)
                cal.set(Calendar.SECOND, 0)
                onTriggerMillisChange(cal.timeInMillis)
                onIsAllDayChange(false)
            },
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE),
            false
        ).show()
    }

    Scaffold(
        containerColor = CardWhite,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (isEditing) "Edit reminder" else "New reminder",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
                IconButton(onClick = onToggleStar) {
                    Icon(
                        imageVector = if (isStarred) Icons.Default.Star else Icons.Outlined.StarBorder,
                        contentDescription = "Favorite",
                        tint = if (isStarred) Color(0xFFFFB300) else TextPrimary,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }
        },
        bottomBar = {
            Surface(
                color = CardWhite,
                shadowElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    TextButton(
                        onClick = onCancel,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Cancel",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                    }
                    TextButton(
                        onClick = onSave,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Save",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                    }
                }
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            BasicTextField(
                value = title,
                onValueChange = onTitleChange,
                textStyle = TextStyle(
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                decorationBox = { innerTextField ->
                    if (title.isEmpty()) {
                        Text(
                            text = "Title",
                            fontSize = 20.sp,
                            color = Color(0xFF9E9E9E)
                        )
                    }
                    innerTextField()
                }
            )

            checklist.forEachIndexed { index, item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .border(1.5.dp, Color(0xFF9E9E9E), CircleShape)
                            .background(if (item.isChecked) AccentBlue else Color.Transparent)
                            .clickable {
                                onChecklistChange(
                                    checklist.mapIndexed { i, c ->
                                        if (i == index) c.copy(isChecked = !c.isChecked) else c
                                    }
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (item.isChecked) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    BasicTextField(
                        value = item.text,
                        onValueChange = { newText ->
                            onChecklistChange(
                                checklist.mapIndexed { i, c ->
                                    if (i == index) c.copy(text = newText) else c
                                }
                            )
                        },
                        textStyle = TextStyle(
                            fontSize = 17.sp,
                            color = if (item.isChecked) TextSecondary else TextPrimary,
                            textDecoration = if (item.isChecked) TextDecoration.LineThrough else TextDecoration.None
                        ),
                        modifier = Modifier.weight(1f),
                        decorationBox = { inner ->
                            if (item.text.isEmpty()) {
                                Text("List item", fontSize = 17.sp, color = Color(0xFFBDBDBD))
                            }
                            inner()
                        }
                    )

                    IconButton(
                        onClick = {
                            onChecklistChange(checklist.filterIndexed { i, _ -> i != index })
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Remove item",
                            tint = Color(0xFFBDBDBD),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            if (checklist.isNotEmpty()) {
                TextButton(
                    onClick = {
                        onChecklistChange(checklist + ChecklistItem(text = ""))
                    },
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = AccentBlue, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Add item", color = AccentBlue, fontSize = 15.sp)
                }
            }

            if (imageUri != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    color = BgGray,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Image, contentDescription = null, tint = AccentBlue)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Image attached", fontSize = 14.sp, color = TextPrimary)
                        }
                        IconButton(onClick = { onImageUriChange(null) }, modifier = Modifier.size(24.dp)) {
                            Icon(Icons.Default.Close, contentDescription = "Remove image", tint = TextSecondary)
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = {
                    onChecklistChange(checklist + ChecklistItem(text = ""))
                }) {
                    Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = "Add checklist",
                        tint = TextSecondary
                    )
                }
                IconButton(onClick = { imagePicker.launch("image/*") }) {
                    Icon(
                        imageVector = Icons.Outlined.PhotoCamera,
                        contentDescription = "Attach photo",
                        tint = TextSecondary
                    )
                }
            }

            HorizontalDivider(color = DividerGray)

            if (triggerMillis == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            val cal = Calendar.getInstance().apply {
                                add(Calendar.HOUR_OF_DAY, 1)
                                set(Calendar.MINUTE, 0)
                                set(Calendar.SECOND, 0)
                            }
                            onTriggerMillisChange(cal.timeInMillis)
                        }
                        .padding(vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CalendarToday,
                        contentDescription = "Time",
                        tint = TextSecondary
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = "Time",
                        fontSize = 17.sp,
                        color = TextSecondary
                    )
                }

                if (showPresetTimes) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 40.dp, bottom = 14.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                onIsAllDayChange(false)
                                onTriggerMillisChange(System.currentTimeMillis() + 3600_000L)
                            },
                            shape = RoundedCornerShape(20.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text("In 1 hour", fontSize = 14.sp, color = TextPrimary)
                        }
                        OutlinedButton(
                            onClick = {
                                val cal = Calendar.getInstance().apply {
                                    set(Calendar.HOUR_OF_DAY, 18)
                                    set(Calendar.MINUTE, 0)
                                    set(Calendar.SECOND, 0)
                                    if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_YEAR, 1)
                                }
                                onIsAllDayChange(false)
                                onTriggerMillisChange(cal.timeInMillis)
                            },
                            shape = RoundedCornerShape(20.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text("Tonight 6 PM", fontSize = 14.sp, color = TextPrimary)
                        }
                        OutlinedButton(
                            onClick = {
                                val cal = Calendar.getInstance().apply {
                                    add(Calendar.DAY_OF_YEAR, 1)
                                    set(Calendar.HOUR_OF_DAY, 9)
                                    set(Calendar.MINUTE, 0)
                                    set(Calendar.SECOND, 0)
                                }
                                onIsAllDayChange(false)
                                onTriggerMillisChange(cal.timeInMillis)
                            },
                            shape = RoundedCornerShape(20.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Text("Tomorrow 9 AM", fontSize = 14.sp, color = TextPrimary)
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.CalendarToday,
                                contentDescription = "Time",
                                tint = TextPrimary
                            )
                            Spacer(modifier = Modifier.width(16.dp))
                            Text(
                                text = "Time",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextPrimary
                            )
                        }
                        IconButton(
                            onClick = {
                                onTriggerMillisChange(null)
                                onIsAllDayChange(false)
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.RemoveCircleOutline,
                                contentDescription = "Remove time",
                                tint = PastTimeOrange
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 40.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.Schedule,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text("All day", fontSize = 16.sp, color = TextPrimary)
                        }
                        Switch(
                            checked = isAllDay,
                            onCheckedChange = { checked ->
                                onIsAllDayChange(checked)
                                if (checked) {
                                    onTriggerMillisChange(AlertPreferences.applyAllDayTime(context, triggerMillis))
                                }
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    val dateStr = SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(Date(triggerMillis))
                    val timeStr = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(triggerMillis))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 40.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            color = BgGray,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.clickable { openDatePicker() }
                        ) {
                            Text(
                                text = dateStr,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                                color = TextPrimary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        }

                        if (!isAllDay) {
                            Surface(
                                color = BgGray,
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier.clickable { openTimePicker() }
                            ) {
                                Text(
                                    text = timeStr,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimary,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }

                    if (!isAllDay && showPresetTimes) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 40.dp)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onTriggerMillisChange(System.currentTimeMillis() + 3600_000L)
                                },
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text("1 hour from now", fontSize = 14.sp, color = TextPrimary)
                            }
                            OutlinedButton(
                                onClick = {
                                    onTriggerMillisChange(System.currentTimeMillis() + 5 * 3600_000L)
                                },
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text("5 hours from now", fontSize = 14.sp, color = TextPrimary)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 40.dp)
                            .clickable { onOpenRepeatScreen() }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Repeat,
                            contentDescription = "Repeat",
                            tint = TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = repeatRule.getSummaryText(triggerMillis),
                            fontSize = 16.sp,
                            color = TextPrimary
                        )
                    }
                }
            }

            HorizontalDivider(color = DividerGray)

            if (!isPlaceExpanded && placeName.isBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { isPlaceExpanded = true }
                        .padding(vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.LocationOn,
                        contentDescription = "Place",
                        tint = TextSecondary
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = "Place",
                        fontSize = 17.sp,
                        color = TextSecondary
                    )
                }

                if (showPresetPlaces) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 40.dp, bottom = 14.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("Home", "Work", "Gym", "Grocery Store").forEach { preset ->
                            OutlinedButton(
                                onClick = {
                                    onPlaceNameChange(preset)
                                    isPlaceExpanded = true
                                },
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text(preset, fontSize = 14.sp, color = TextPrimary)
                            }
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.LocationOn,
                            contentDescription = "Place",
                            tint = TextPrimary
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        BasicTextField(
                            value = placeName.trimStart(),
                            onValueChange = { onPlaceNameChange(it) },
                            textStyle = TextStyle(fontSize = 17.sp, color = TextPrimary),
                            modifier = Modifier.weight(1f),
                            decorationBox = { inner ->
                                if (placeName.isBlank()) {
                                    Text("Enter place or address", fontSize = 17.sp, color = Color(0xFF9E9E9E))
                                }
                                inner()
                            }
                        )
                        IconButton(
                            onClick = {
                                onPlaceNameChange("")
                                isPlaceExpanded = false
                            },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Clear place",
                                tint = TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    if (showPresetPlaces) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 40.dp)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf("Home", "Work", "Gym", "Grocery Store").forEach { preset ->
                                OutlinedButton(
                                    onClick = { onPlaceNameChange(preset) },
                                    shape = RoundedCornerShape(20.dp),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                                ) {
                                    Text(preset, fontSize = 14.sp, color = TextPrimary)
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = DividerGray)

            if (triggerMillis != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAlertMenu = true }
                        .padding(vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = "Alert strength",
                        tint = TextPrimary
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = alertStrength.label,
                        fontSize = 17.sp,
                        color = TextPrimary
                    )
                }
                HorizontalDivider(color = DividerGray)

                val toggleBypass = {
                    val enable = !bypassDnd
                    onBypassDndChange(enable)
                    if (enable && !AlarmScheduler.hasDndAccess(context)) {
                        context.startActivity(
                            android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { toggleBypass() }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    androidx.compose.material3.Checkbox(checked = bypassDnd, onCheckedChange = { toggleBypass() })
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(text = "Skip Do Not Disturb", fontSize = 17.sp, color = TextPrimary)
                        Text(text = "Ring and vibrate like an alarm", fontSize = 12.sp, color = TextSecondary)
                    }
                }
                HorizontalDivider(color = DividerGray)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showLeadDialog = true }
                        .padding(vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Notifications,
                        contentDescription = "Heads-up alert",
                        tint = TextPrimary
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Column {
                        Text(
                            text = "Heads-up: " + LeadTime.describeChoice(alertLeads, defaultLeads),
                            fontSize = 17.sp,
                            color = TextPrimary
                        )
                        Text(
                            text = "An extra alert before it is due",
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    }
                }
                HorizontalDivider(color = DividerGray)
                if (showLeadDialog) {
                    LeadTimeDialog(
                        current = alertLeads,
                        allowDefault = true,
                        defaultLeads = defaultLeads,
                        onSelect = {
                            onAlertLeadsChange(it)
                            showLeadDialog = false
                        },
                        onDismiss = { showLeadDialog = false }
                    )
                }
            }

            val selectedCategory = categories.firstOrNull { it.id == selectedCategoryId }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showCategoryMenu = true }
                    .padding(vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Notifications,
                    contentDescription = "Category",
                    tint = Color(selectedCategory?.colorHex ?: 0xFFFF9800)
                )
                Spacer(modifier = Modifier.width(16.dp))
                Text(
                    text = selectedCategory?.name ?: "My reminders",
                    fontSize = 17.sp,
                    color = TextPrimary
                )
            }

            HorizontalDivider(color = DividerGray)
            Spacer(modifier = Modifier.height(32.dp))
        }
    }

    if (showAlertMenu) {
        Dialog(onDismissRequest = { showAlertMenu = false }) {
            Surface(
                color = CardWhite,
                shape = RoundedCornerShape(24.dp),
                shadowElevation = 12.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 14.dp, horizontal = 20.dp)
                ) {
                    AlertStrength.entries.forEach { option ->
                        val isSelected = option == alertStrength
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onAlertStrengthChange(option)
                                    showAlertMenu = false
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = option.label,
                                    fontSize = 18.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) AccentBlue else TextPrimary
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = option.description,
                                    fontSize = 14.sp,
                                    color = if (isSelected) AccentBlue else TextSecondary
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Selected",
                                    tint = AccentBlue,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCategoryMenu) {
        Dialog(onDismissRequest = { showCategoryMenu = false }) {
            Surface(
                color = CardWhite,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = "Select category",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    categories.forEach { cat ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onCategorySelect(cat.id)
                                    showCategoryMenu = false
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Notifications,
                                contentDescription = null,
                                tint = Color(cat.colorHex)
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Text(
                                text = cat.name,
                                fontSize = 17.sp,
                                color = if (cat.id == selectedCategoryId) AccentBlue else TextPrimary,
                                fontWeight = if (cat.id == selectedCategoryId) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
        }
    }
}