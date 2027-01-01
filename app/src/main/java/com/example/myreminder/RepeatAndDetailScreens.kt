package com.example.myreminder

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun RepeatScreen(
    initialRule: RepeatRule,
    baseTriggerMillis: Long?,
    onBack: () -> Unit,
    onDone: (RepeatRule) -> Unit
) {
    val context = LocalContext.current
    val baseCal = remember(baseTriggerMillis) {
        Calendar.getInstance().apply {
            timeInMillis = baseTriggerMillis ?: System.currentTimeMillis()
        }
    }

    var isEnabled by remember { mutableStateOf(initialRule.unit != RepeatUnit.NONE) }
    var intervalText by remember { mutableStateOf(initialRule.interval.coerceAtLeast(1).toString()) }
    var unit by remember {
        mutableStateOf(if (initialRule.unit == RepeatUnit.NONE) RepeatUnit.DAY else initialRule.unit)
    }
    var weekDays by remember {
        mutableStateOf(
            if (initialRule.weekDays.isNotEmpty()) initialRule.weekDays.toSet()
            else setOf(baseCal.get(Calendar.DAY_OF_WEEK))
        )
    }
    var monthlyMode by remember { mutableStateOf(initialRule.monthlyMode) }
    var specificMonthDates by remember {
        mutableStateOf(
            if (initialRule.specificMonthDates.isNotEmpty()) initialRule.specificMonthDates.toSet()
            else setOf(baseCal.get(Calendar.DAY_OF_MONTH))
        )
    }
    var yearlyMode by remember { mutableStateOf(initialRule.yearlyMode) }
    var yearlyMonths by remember {
        mutableStateOf(
            if (initialRule.yearlyMonths.isNotEmpty()) initialRule.yearlyMonths.toSet()
            else setOf(baseCal.get(Calendar.MONTH) + 1)
        )
    }
    var durationType by remember { mutableStateOf(initialRule.durationType) }
    var durationCountText by remember { mutableStateOf(initialRule.durationCount.coerceAtLeast(1).toString()) }
    var untilDateMillis by remember {
        mutableStateOf(
            initialRule.untilDateMillis ?: (baseCal.timeInMillis + 30L * 24 * 60 * 60 * 1000)
        )
    }

    var showUnitMenu by remember { mutableStateOf(false) }
    var showDateGridDialog by remember { mutableStateOf(false) }
    var showMonthGridDialog by remember { mutableStateOf(false) }

    fun buildCurrentRule(): RepeatRule {
        if (!isEnabled) return RepeatRule(unit = RepeatUnit.NONE)
        val parsedInterval = (intervalText.toIntOrNull() ?: 1).coerceIn(1, 999)
        val parsedCount = (durationCountText.toIntOrNull() ?: 5).coerceIn(1, 999)
        return RepeatRule(
            enabled = true,
            interval = parsedInterval,
            unit = unit,
            weekDays = weekDays.sorted(),
            monthlyMode = monthlyMode,
            specificMonthDates = specificMonthDates.sorted(),
            yearlyMode = yearlyMode,
            yearlyMonths = yearlyMonths.sorted(),
            durationType = durationType,
            durationCount = parsedCount,
            untilDateMillis = if (durationType == RepeatDurationType.UNTIL_DATE) untilDateMillis else null
        )
    }

    fun openUntilDatePicker() {
        val cal = Calendar.getInstance().apply { timeInMillis = untilDateMillis }
        DatePickerDialog(
            context,
            { _, year, month, day ->
                cal.set(Calendar.YEAR, year)
                cal.set(Calendar.MONTH, month)
                cal.set(Calendar.DAY_OF_MONTH, day)
                cal.set(Calendar.HOUR_OF_DAY, 23)
                cal.set(Calendar.MINUTE, 59)
                untilDateMillis = cal.timeInMillis
                durationType = RepeatDurationType.UNTIL_DATE
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    Scaffold(
        containerColor = BgGray,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(BgGray)
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = TextPrimary
                        )
                    }
                    Text(
                        text = "Repeat",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                }
                TextButton(onClick = { onDone(buildCurrentRule()) }) {
                    Text(
                        text = "Done",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = AccentBlue
                    )
                }
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                color = CardWhite,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (isEnabled) "On" else "Off",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TextPrimary
                    )
                    Switch(
                        checked = isEnabled,
                        onCheckedChange = { isEnabled = it }
                    )
                }
            }

            if (isEnabled) {
                Surface(
                    color = CardWhite,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Every",
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Medium,
                                color = TextPrimary
                            )

                            Surface(
                                color = BgGray,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.width(68.dp)
                            ) {
                                BasicTextField(
                                    value = intervalText,
                                    onValueChange = { raw ->
                                        val digits = raw.filter { it.isDigit() }.take(3)
                                        intervalText = digits
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    textStyle = TextStyle(
                                        fontSize = 17.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = TextPrimary
                                    ),
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                )
                            }

                            Box {
                                Surface(
                                    color = BgGray,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.clickable { showUnitMenu = true }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val countNum = intervalText.toIntOrNull() ?: 1
                                        Text(
                                            text = if (countNum == 1) unit.label.lowercase(Locale.getDefault()) else unit.pluralLabel,
                                            fontSize = 17.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = TextPrimary
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Icon(
                                            imageVector = Icons.Default.ArrowDropDown,
                                            contentDescription = null,
                                            tint = TextPrimary
                                        )
                                    }
                                }

                                DropdownMenu(
                                    expanded = showUnitMenu,
                                    onDismissRequest = { showUnitMenu = false },
                                    containerColor = CardWhite
                                ) {
                                    listOf(
                                        RepeatUnit.MINUTE,
                                        RepeatUnit.HOUR,
                                        RepeatUnit.DAY,
                                        RepeatUnit.WEEK,
                                        RepeatUnit.MONTH,
                                        RepeatUnit.YEAR
                                    ).forEach { u ->
                                        DropdownMenuItem(
                                            text = { Text(u.label) },
                                            onClick = {
                                                unit = u
                                                showUnitMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        if (unit == RepeatUnit.WEEK) {
                            val dayLetters = listOf("S", "M", "T", "W", "T", "F", "S")
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                dayLetters.forEachIndexed { idx, letter ->
                                    val dow = idx + 1
                                    val selected = dow in weekDays
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .background(if (selected) AccentBlue else BgGray)
                                            .clickable {
                                                weekDays = if (selected && weekDays.size > 1) {
                                                    weekDays - dow
                                                } else {
                                                    weekDays + dow
                                                }
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = letter,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (selected) Color.White else TextPrimary
                                        )
                                    }
                                }
                            }
                        }

                        if (unit == RepeatUnit.MONTH) {
                            val dayOfMonth = baseCal.get(Calendar.DAY_OF_MONTH)
                            val weekOfMonth = ((dayOfMonth - 1) / 7) + 1
                            val fullDays = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
                            val dowName = fullDays.getOrNull(baseCal.get(Calendar.DAY_OF_WEEK) - 1) ?: "day"

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                RepeatChoicePill(
                                    text = "Repeat on the ${dayOfMonth.ordinalSuffix()}",
                                    selected = monthlyMode == MonthlyMode.DAY_OF_MONTH,
                                    onClick = { monthlyMode = MonthlyMode.DAY_OF_MONTH }
                                )
                                RepeatChoicePill(
                                    text = "Repeat on the ${weekOfMonth.ordinalSuffix()} $dowName",
                                    selected = monthlyMode == MonthlyMode.NTH_WEEKDAY,
                                    onClick = { monthlyMode = MonthlyMode.NTH_WEEKDAY }
                                )
                                RepeatChoicePill(
                                    text = if (specificMonthDates.size > 1) {
                                        "Select dates to repeat (${specificMonthDates.sorted().joinToString(", ") { it.ordinalSuffix() }})"
                                    } else {
                                        "Select dates to repeat"
                                    },
                                    selected = monthlyMode == MonthlyMode.SPECIFIC_DATES,
                                    onClick = {
                                        monthlyMode = MonthlyMode.SPECIFIC_DATES
                                        showDateGridDialog = true
                                    }
                                )
                            }
                        }

                        if (unit == RepeatUnit.YEAR) {
                            val monthNames = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
                            val monthShort = monthNames.getOrNull(baseCal.get(Calendar.MONTH)) ?: "Jan"
                            val dayOfMonth = baseCal.get(Calendar.DAY_OF_MONTH)
                            val weekOfMonth = ((dayOfMonth - 1) / 7) + 1
                            val fullDays = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
                            val dowName = fullDays.getOrNull(baseCal.get(Calendar.DAY_OF_WEEK) - 1) ?: "day"

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                RepeatChoicePill(
                                    text = "Repeat on $monthShort ${dayOfMonth.ordinalSuffix()}",
                                    selected = yearlyMode == YearlyMode.DATE_OF_YEAR,
                                    onClick = { yearlyMode = YearlyMode.DATE_OF_YEAR }
                                )
                                RepeatChoicePill(
                                    text = "Repeat on the ${weekOfMonth.ordinalSuffix()} $dowName of $monthShort",
                                    selected = yearlyMode == YearlyMode.NTH_WEEKDAY_OF_MONTH,
                                    onClick = { yearlyMode = YearlyMode.NTH_WEEKDAY_OF_MONTH }
                                )
                                RepeatChoicePill(
                                    text = "Select months to repeat on the ${dayOfMonth.ordinalSuffix()} day",
                                    selected = yearlyMode == YearlyMode.SPECIFIC_MONTHS,
                                    onClick = {
                                        yearlyMode = YearlyMode.SPECIFIC_MONTHS
                                        showMonthGridDialog = true
                                    }
                                )
                            }
                        }

                        Text(
                            text = buildCurrentRule().getSummaryText(baseTriggerMillis),
                            fontSize = 14.sp,
                            color = TextSecondary
                        )
                    }
                }

                Surface(
                    color = CardWhite,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Duration",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )

                        DurationRadioRow(
                            label = "Forever",
                            selected = durationType == RepeatDurationType.FOREVER,
                            onClick = { durationType = RepeatDurationType.FOREVER }
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { durationType = RepeatDurationType.COUNT }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = durationType == RepeatDurationType.COUNT,
                                onClick = { durationType = RepeatDurationType.COUNT }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Specific number of times", fontSize = 16.sp, color = TextPrimary)
                            if (durationType == RepeatDurationType.COUNT) {
                                Spacer(modifier = Modifier.width(10.dp))
                                Surface(
                                    color = BgGray,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.width(60.dp)
                                ) {
                                    BasicTextField(
                                        value = durationCountText,
                                        onValueChange = { raw ->
                                            durationCountText = raw.filter { it.isDigit() }.take(3)
                                        },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        singleLine = true,
                                        textStyle = TextStyle(
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = TextPrimary
                                        ),
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { openUntilDatePicker() }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(
                                    selected = durationType == RepeatDurationType.UNTIL_DATE,
                                    onClick = { openUntilDatePicker() }
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Until", fontSize = 16.sp, color = TextPrimary)
                            }

                            Surface(
                                color = BgGray,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.clickable { openUntilDatePicker() }
                            ) {
                                val untilStr = SimpleDateFormat("EEE, MMM d, yyyy", Locale.getDefault())
                                    .format(Date(untilDateMillis))
                                Text(
                                    text = untilStr,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (durationType == RepeatDurationType.UNTIL_DATE) AccentBlue else TextSecondary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDateGridDialog) {
        Dialog(onDismissRequest = { showDateGridDialog = false }) {
            Surface(
                color = CardWhite,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = "Select dates",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    val rows = (1..31).chunked(7)
                    rows.forEach { rowDates ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            rowDates.forEach { day ->
                                val selected = day in specificMonthDates
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(if (selected) AccentBlue else BgGray)
                                        .clickable {
                                            specificMonthDates = if (selected && specificMonthDates.size > 1) {
                                                specificMonthDates - day
                                            } else {
                                                specificMonthDates + day
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = day.toString(),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) Color.White else TextPrimary
                                    )
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { showDateGridDialog = false }) {
                            Text("Done", color = AccentBlue, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    if (showMonthGridDialog) {
        Dialog(onDismissRequest = { showMonthGridDialog = false }) {
            Surface(
                color = CardWhite,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = "Select months",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary,
                        modifier = Modifier.padding(bottom = 12.dp)
                    )
                    val monthLabels = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
                    monthLabels.chunked(4).forEachIndexed { rowIdx, chunk ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            chunk.forEachIndexed { colIdx, label ->
                                val monthNum = rowIdx * 4 + colIdx + 1
                                val selected = monthNum in yearlyMonths
                                Surface(
                                    color = if (selected) AccentBlue else BgGray,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            yearlyMonths = if (selected && yearlyMonths.size > 1) {
                                                yearlyMonths - monthNum
                                            } else {
                                                yearlyMonths + monthNum
                                            }
                                        }
                                ) {
                                    Box(
                                        modifier = Modifier.padding(vertical = 10.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = label,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (selected) Color.White else TextPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = { showMonthGridDialog = false }) {
                            Text("Done", color = AccentBlue, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RepeatChoicePill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        color = if (selected) AccentBlue.copy(alpha = 0.14f) else BgGray,
        shape = RoundedCornerShape(16.dp),
        border = if (selected) BorderStroke(1.5.dp, AccentBlue) else null,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Text(
            text = text,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) AccentBlue else TextPrimary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
        )
    }
}

@Composable
private fun DurationRadioRow(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Spacer(modifier = Modifier.width(8.dp))
        Text(text = label, fontSize = 16.sp, color = TextPrimary)
    }
}

@Composable
fun DetailScreen(
    reminder: ReminderEntity,
    category: CategoryEntity?,
    converters: Converters,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onToggleComplete: () -> Unit,
    onToggleChecklistItem: (String) -> Unit,
    onRescheduleMillis: (Long) -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val checklist = remember(reminder.checklistJson) { converters.jsonToChecklist(reminder.checklistJson) }
    val repeatRule = remember(reminder.repeatRuleJson) { converters.jsonToRepeatRule(reminder.repeatRuleJson) }

    fun openDirectDateTimePicker() {
        val cal = Calendar.getInstance().apply {
            timeInMillis = reminder.triggerTimeMillis ?: (System.currentTimeMillis() + 3600_000L)
        }
        DatePickerDialog(
            context,
            { _, year, month, day ->
                cal.set(Calendar.YEAR, year)
                cal.set(Calendar.MONTH, month)
                cal.set(Calendar.DAY_OF_MONTH, day)
                TimePickerDialog(
                    context,
                    { _, hour, minute ->
                        cal.set(Calendar.HOUR_OF_DAY, hour)
                        cal.set(Calendar.MINUTE, minute)
                        cal.set(Calendar.SECOND, 0)
                        onRescheduleMillis(cal.timeInMillis)
                    },
                    cal.get(Calendar.HOUR_OF_DAY),
                    cal.get(Calendar.MINUTE),
                    false
                ).show()
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    Scaffold(
        containerColor = BgGray,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(BgGray)
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = TextPrimary
                    )
                }
                TextButton(onClick = onEdit) {
                    Text(
                        text = "Edit",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = AccentBlue
                    )
                }
            }
        },
        bottomBar = {
            Surface(
                color = CardWhite,
                shadowElevation = 8.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    TextButton(onClick = onToggleComplete) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = if (reminder.isCompleted) Icons.Default.Refresh else Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = AccentBlue
                            )
                            Text(
                                text = if (reminder.isCompleted) "Restore" else "Complete",
                                fontSize = 12.sp,
                                color = TextPrimary
                            )
                        }
                    }
                    TextButton(onClick = onShare) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Outlined.Share,
                                contentDescription = null,
                                tint = TextPrimary
                            )
                            Text(
                                text = "Share",
                                fontSize = 12.sp,
                                color = TextPrimary
                            )
                        }
                    }
                    TextButton(onClick = onDelete) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = null,
                                tint = PastTimeOrange
                            )
                            Text(
                                text = "Delete",
                                fontSize = 12.sp,
                                color = PastTimeOrange
                            )
                        }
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
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                color = CardWhite,
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = reminder.title.ifBlank { "Untitled reminder" },
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary,
                            textDecoration = if (reminder.isCompleted) TextDecoration.LineThrough else TextDecoration.None,
                            modifier = Modifier.weight(1f)
                        )
                        if (reminder.isStarred) {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = "Starred",
                                tint = Color(0xFFFFB300)
                            )
                        }
                    }
                    val detailCtx = androidx.compose.ui.platform.LocalContext.current
                    var snoozeRefresh by remember { mutableIntStateOf(0) }
                    key(snoozeRefresh) {
                        SnoozedUntilBadge(
                            reminderId = reminder.id,
                            repeatAtMillis = reminder.triggerTimeMillis,
                            onCancelSnooze = {
                                AlarmScheduler.cancelSnooze(detailCtx, reminder.id)
                                snoozeRefresh++
                            }
                        )
                    }

                    if (checklist.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            checklist.forEach { item ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onToggleChecklistItem(item.id) }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .border(1.5.dp, Color(0xFF9E9E9E), CircleShape)
                                            .background(if (item.isChecked) AccentBlue else Color.Transparent),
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
                                    Text(
                                        text = item.text,
                                        fontSize = 16.sp,
                                        color = if (item.isChecked) TextSecondary else TextPrimary,
                                        textDecoration = if (item.isChecked) TextDecoration.LineThrough else TextDecoration.None
                                    )
                                }
                            }
                        }
                    }

                    if (!reminder.imageUri.isNullOrBlank()) {
                        RememberedUriImage(uriString = reminder.imageUri)
                    }

                    HorizontalDivider(color = DividerGray)

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { openDirectDateTimePicker() }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Outlined.CalendarToday,
                                contentDescription = "Date and time",
                                tint = AccentBlue
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            val snoozedAt = rememberSnoozedUntil(reminder.id)
                            val timeLabel = if (reminder.triggerTimeMillis != null) {
                                val fmt = if (reminder.isAllDay) {
                                    SimpleDateFormat("EEE, MMM d, yyyy", Locale.getDefault())
                                } else {
                                    SimpleDateFormat("EEE, MMM d, yyyy 'at' h:mm a", Locale.getDefault())
                                }
                                fmt.format(Date(snoozedAt ?: reminder.triggerTimeMillis))
                            } else {
                                "Tap to set date & time"
                            }
                            Text(
                                text = timeLabel,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AccentBlue
                            )
                        }
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = "Change time",
                            tint = TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Latest time set by the quick chips, so fast repeated taps add up
                    // even before the saved reminder has been reloaded.
                    var quickTime by remember(reminder.id, reminder.triggerTimeMillis) {
                        mutableStateOf(reminder.triggerTimeMillis)
                    }
                    // Adds to the current due (or snoozed-until) time; overdue reminders count from now.
                    fun addToReminderTime(deltaMillis: Long) {
                        // A snoozed repeating reminder: extend the snooze, keep the repeat time.
                        val snoozedUntil = AlarmScheduler.getSnoozedUntil(context, reminder.id)
                        if (snoozedUntil != null && repeatRule.unit != RepeatUnit.NONE) {
                            AlarmScheduler.scheduleSnooze(context, reminder.id, snoozedUntil + deltaMillis)
                            snoozeRefresh++
                            return
                        }
                        val due = quickTime?.let {
                            if (reminder.isAllDay) AlertPreferences.applyAllDayTime(context, it) else it
                        }
                        val base = maxOf(
                            due ?: 0L,
                            AlarmScheduler.getSnoozedUntil(context, reminder.id) ?: 0L,
                            System.currentTimeMillis()
                        )
                        val newTime = base + deltaMillis
                        // Clear now so the next tap does not reuse the old snooze time.
                        AlarmScheduler.clearSnoozedUntil(context, reminder.id)
                        quickTime = newTime
                        onRescheduleMillis(newTime)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AssistChip(
                            onClick = { addToReminderTime(15 * 60_000L) },
                            label = { Text("+15 min", fontSize = 13.sp) }
                        )
                        AssistChip(
                            onClick = { addToReminderTime(3600_000L) },
                            label = { Text("+1 hour", fontSize = 13.sp) }
                        )
                        AssistChip(
                            onClick = {
                                val cal = Calendar.getInstance().apply {
                                    add(Calendar.DAY_OF_YEAR, 1)
                                    set(Calendar.HOUR_OF_DAY, 9)
                                    set(Calendar.MINUTE, 0)
                                    set(Calendar.SECOND, 0)
                                }
                                onRescheduleMillis(cal.timeInMillis)
                            },
                            label = { Text("Tomorrow 9 AM", fontSize = 13.sp) }
                        )
                    }

                    if (repeatRule.unit != RepeatUnit.NONE) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Repeat,
                                contentDescription = null,
                                tint = TextSecondary
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Text(
                                text = repeatRule.getSummaryText(reminder.triggerTimeMillis),
                                fontSize = 15.sp,
                                color = TextPrimary
                            )
                        }
                    }

                    if (!reminder.placeName.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    try {
                                        val mapUri = Uri.parse("geo:0,0?q=" + Uri.encode(reminder.placeName))
                                        context.startActivity(Intent(Intent.ACTION_VIEW, mapUri))
                                    } catch (_: Exception) {
                                        Toast.makeText(context, "No map app found", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.LocationOn,
                                contentDescription = null,
                                tint = AccentBlue
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Text(
                                text = reminder.placeName,
                                fontSize = 16.sp,
                                color = AccentBlue
                            )
                        }
                    }

                    if (reminder.triggerTimeMillis != null) {
                        val strength = AlertStrength.fromName(reminder.alertStrength)
                        val detailCtx = androidx.compose.ui.platform.LocalContext.current
                        val leads = remember(reminder.alertLeadsCsv) {
                            AlarmScheduler.effectiveLeads(detailCtx, reminder)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = null,
                                tint = TextSecondary
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column {
                                Text(
                                    text = "Alert: ${strength.label}",
                                    fontSize = 15.sp,
                                    color = TextPrimary
                                )
                                if (reminder.bypassDnd) {
                                    Text(text = "Skip Do Not Disturb", fontSize = 13.sp, color = TextSecondary)
                                }
                                if (leads.isNotEmpty()) {
                                    Text(
                                        text = "Heads-up: ${LeadTime.describe(leads)}",
                                        fontSize = 13.sp,
                                        color = TextSecondary
                                    )
                                }
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Notifications,
                            contentDescription = null,
                            tint = Color(category?.colorHex ?: 0xFFFF9800)
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Text(
                            text = category?.name ?: "My reminders",
                            fontSize = 15.sp,
                            color = TextPrimary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RememberedUriImage(uriString: String) {
    val context = LocalContext.current
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = null, key1 = uriString) {
        value = withContext(Dispatchers.IO) {
            try {
                val uri = Uri.parse(uriString)
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                }
            } catch (_: Exception) {
                null
            }
        }
    }

    bitmap?.let { bmp ->
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = "Attached image",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .height(180.dp)
                .clip(RoundedCornerShape(14.dp))
        )
    }
}
