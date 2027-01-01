package com.example.myreminder


import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.*

const val FAVORITE_CATEGORY_ID = -100L

enum class ReminderSortMode(val label: String) {
    NEXT_REMINDER("Next reminder time"),
    CREATED_TIME("Created time")
}

enum class ReminderGroupMode(val label: String) {
    NONE("No grouping"),
    DAY("Group by day"),
    WEEK("Group by week"),
    MONTH("Group by month"),
    YEAR("Group by year")
}

private data class ReminderGroup(val label: String, val items: List<ReminderEntity>)

private fun startOfDay(millis: Long): java.util.Calendar =
    java.util.Calendar.getInstance().apply {
        timeInMillis = millis
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }

/** First instant of the day, week, month or year that contains [millis]. */
private fun periodStart(mode: ReminderGroupMode, millis: Long): Long {
    val cal = startOfDay(millis)
    when (mode) {
        ReminderGroupMode.WEEK -> {
            val first = cal.firstDayOfWeek
            while (cal.get(java.util.Calendar.DAY_OF_WEEK) != first) {
                cal.add(java.util.Calendar.DAY_OF_YEAR, -1)
            }
        }
        ReminderGroupMode.MONTH -> cal.set(java.util.Calendar.DAY_OF_MONTH, 1)
        ReminderGroupMode.YEAR -> {
            cal.set(java.util.Calendar.DAY_OF_MONTH, 1)
            cal.set(java.util.Calendar.MONTH, java.util.Calendar.JANUARY)
        }
        else -> Unit
    }
    return cal.timeInMillis
}

private fun periodLabel(mode: ReminderGroupMode, start: Long, nowMillis: Long): String {
    val locale = java.util.Locale.getDefault()
    val nowCal = startOfDay(nowMillis)
    val startCal = java.util.Calendar.getInstance().apply { timeInMillis = start }
    val sameYear = startCal.get(java.util.Calendar.YEAR) == nowCal.get(java.util.Calendar.YEAR)
    val dayMillis = 86_400_000L
    return when (mode) {
        ReminderGroupMode.DAY -> {
            val diffDays = Math.round((start - startOfDay(nowMillis).timeInMillis) / dayMillis.toDouble()).toInt()
            when (diffDays) {
                0 -> "Today"
                1 -> "Tomorrow"
                -1 -> "Yesterday"
                else -> java.text.SimpleDateFormat(if (sameYear) "EEEE, MMM d" else "EEEE, MMM d, yyyy", locale).format(java.util.Date(start))
            }
        }
        ReminderGroupMode.WEEK -> {
            val thisWeek = periodStart(ReminderGroupMode.WEEK, nowMillis)
            val diffWeeks = Math.round((start - thisWeek) / (7 * dayMillis).toDouble()).toInt()
            when (diffWeeks) {
                0 -> "This week"
                1 -> "Next week"
                -1 -> "Last week"
                else -> {
                    val end = java.util.Calendar.getInstance().apply {
                        timeInMillis = start
                        add(java.util.Calendar.DAY_OF_YEAR, 6)
                    }.timeInMillis
                    val fmt = java.text.SimpleDateFormat(if (sameYear) "MMM d" else "MMM d, yyyy", locale)
                    "${fmt.format(java.util.Date(start))} - ${fmt.format(java.util.Date(end))}"
                }
            }
        }
        ReminderGroupMode.MONTH ->
            java.text.SimpleDateFormat("MMMM yyyy", locale).format(java.util.Date(start))
        ReminderGroupMode.YEAR ->
            java.text.SimpleDateFormat("yyyy", locale).format(java.util.Date(start))
        ReminderGroupMode.NONE -> ""
    }
}

/** Splits reminders (already sorted by time) into period groups; reminders without a date go last. */
private fun groupReminders(
    reminders: List<ReminderEntity>,
    mode: ReminderGroupMode,
    nowMillis: Long
): List<ReminderGroup> {
    val dated = LinkedHashMap<Long, MutableList<ReminderEntity>>()
    val undated = mutableListOf<ReminderEntity>()
    reminders.forEach { r ->
        val t = r.triggerTimeMillis
        if (t == null) undated.add(r) else dated.getOrPut(periodStart(mode, t)) { mutableListOf() }.add(r)
    }
    val groups = dated.entries
        .sortedBy { it.key }
        .map { ReminderGroup(periodLabel(mode, it.key, nowMillis), it.value) }
        .toMutableList()
    if (undated.isNotEmpty()) groups.add(ReminderGroup("No date or time", undated))
    return groups
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

/** The pending snooze time of a reminder, or null. Updates when a snooze starts, ends or is cancelled. */
@Composable
fun rememberSnoozedUntil(reminderId: Long): Long? {
    val context = androidx.compose.ui.platform.LocalContext.current
    var tick by remember(reminderId) { mutableIntStateOf(0) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, reminderId) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                tick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(context, reminderId) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(ctx: android.content.Context?, intent: android.content.Intent?) {
                if (intent?.action == AlarmScheduler.ACTION_SNOOZE_STATE_CHANGED) {
                    tick++
                }
            }
        }
        val filter = android.content.IntentFilter(AlarmScheduler.ACTION_SNOOZE_STATE_CHANGED)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            context.applicationContext.registerReceiver(receiver, filter, android.content.Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.applicationContext.registerReceiver(receiver, filter)
        }
        onDispose {
            runCatching { context.applicationContext.unregisterReceiver(receiver) }
        }
    }
    LaunchedEffect(reminderId, tick) {
        val until = AlarmScheduler.getSnoozedUntil(context, reminderId) ?: return@LaunchedEffect
        val delayMs = (until - System.currentTimeMillis()).coerceAtLeast(250L)
        kotlinx.coroutines.delay(delayMs)
        tick++
    }
    @Suppress("UNUSED_EXPRESSION")
    tick
    return AlarmScheduler.getSnoozedUntil(context, reminderId)
}

@Composable
fun SnoozedUntilBadge(reminderId: Long, onCancelSnooze: (() -> Unit)? = null, repeatAtMillis: Long? = null) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val snoozedUntil = rememberSnoozedUntil(reminderId) ?: return
    val format = java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault())
    // When the main date already shows the snooze time, say when the next repeat is instead.
    val badgeText = if (repeatAtMillis != null && repeatAtMillis > snoozedUntil) {
        "Snoozed \u00b7 next repeat ${format.format(java.util.Date(repeatAtMillis))}"
    } else {
        "Snoozed until ${format.format(java.util.Date(snoozedUntil))}"
    }
    androidx.compose.material3.Surface(
        color = androidx.compose.material3.MaterialTheme.colorScheme.secondaryContainer,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(6.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            androidx.compose.material3.Text(
                text = badgeText,
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                color = androidx.compose.material3.MaterialTheme.colorScheme.onSecondaryContainer
            )
            Spacer(modifier = Modifier.width(6.dp))
            androidx.compose.material3.Surface(
                color = androidx.compose.material3.MaterialTheme.colorScheme.errorContainer,
                shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp),
                modifier = Modifier.clickable {
                    if (onCancelSnooze != null) {
                        onCancelSnooze()
                    } else {
                        AlarmScheduler.cancelSnooze(context, reminderId)
                    }
                }
            ) {
                androidx.compose.material3.Text(
                    text = "Cancel snooze",
                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                    color = androidx.compose.material3.MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
        }
    }
}

@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
fun HomeScreen(
    activeReminders: List<ReminderEntity>,
    completedReminders: List<ReminderEntity>,
    deletedReminders: List<ReminderEntity>,
    categories: List<CategoryEntity>,
    selectedCategoryId: Long?,
    showCompleted: Boolean,
    showRecycle: Boolean,
    converters: Converters,
    isImporting: Boolean = false,
    focusQuickAddTrigger: Int = 0,
    swipeDeleteFraction: Float = 0.6f,
    onSelectCategory: (Long?, Boolean, Boolean) -> Unit,
    onAddCategory: (String) -> Unit,
    onRenameCategory: (CategoryEntity, String) -> Unit = { _, _ -> },
    onDeleteCategory: (CategoryEntity) -> Unit = {},
    onToggleComplete: (ReminderEntity) -> Unit,
    onOpenDetail: (ReminderEntity) -> Unit,
    onMoveToRecycle: (ReminderEntity) -> Unit,
    onRestoreDeleted: (ReminderEntity) -> Unit,
    onDeleteForever: (ReminderEntity) -> Unit,
    onEmptyRecycleBinClick: () -> Unit,
    onDeleteAllCompletedClick: () -> Unit = {},
    listState: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    onQuickSave: (String, Long, String?) -> Unit,
    onExpandToFullEditor: (String, Boolean, Boolean, Boolean, String?, Long) -> Unit,
    onVoiceInputClick: () -> Unit = {},
    onImportScreenshotsClick: () -> Unit = {},
    onExportBackupClick: () -> Unit = {},
    onRestoreBackupClick: () -> Unit = {},
    onSoundVibrationSettingsClick: () -> Unit = {},
    onHelpClick: () -> Unit = {},
    onHealthCheckClick: () -> Unit = {},
    onRuleActivityClick: () -> Unit = {},
    onAboutClick: () -> Unit = {}
) {
    var searchQuery by remember { mutableStateOf("") }
    var isSearching by remember { mutableStateOf(false) }
    var quickText by remember { mutableStateOf("") }
    var showCategorySheet by remember { mutableStateOf(false) }
    var quickHeadsUpLeads by remember { mutableStateOf<List<Int>?>(null) }
    var showQuickHeadsUpDialog by remember { mutableStateOf(false) }
    val quickAddContext = androidx.compose.ui.platform.LocalContext.current
    val defaultHeadsUpLeads = remember(quickAddContext) { AlertPreferences.getDefaultLeads(quickAddContext) }
    var showOptionsMenu by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }
    var sortMode by remember { mutableStateOf(ReminderSortMode.NEXT_REMINDER) }
    val groupPrefsContext = androidx.compose.ui.platform.LocalContext.current
    var groupMode by remember {
        mutableStateOf(
            runCatching { ReminderGroupMode.valueOf(AlertPreferences.getGroupModeName(groupPrefsContext)) }
                .getOrDefault(ReminderGroupMode.DAY)
        )
    }
    var quickCategoryId by remember { mutableStateOf(if (selectedCategoryId == null || selectedCategoryId == FAVORITE_CATEGORY_ID) 1L else selectedCategoryId) }
    var showNewCategoryDialog by remember { mutableStateOf(false) }
    var newCategoryName by remember { mutableStateOf("") }
    var categoryToEdit by remember { mutableStateOf<CategoryEntity?>(null) }
    var editCategoryName by remember { mutableStateOf("") }
    var categoryToDelete by remember { mutableStateOf<CategoryEntity?>(null) }
    var reminderPendingDelete by remember { mutableStateOf<ReminderEntity?>(null) }

    val haptics = LocalHapticFeedback.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val quickAddFocusRequester = remember { FocusRequester() }

    LaunchedEffect(focusQuickAddTrigger) {
        if (focusQuickAddTrigger > 0) {
            try {
                quickAddFocusRequester.requestFocus()
                keyboardController?.show()
            } catch (_: Exception) {
            }
        }
    }

    LaunchedEffect(selectedCategoryId) {
        if (selectedCategoryId != null && selectedCategoryId != FAVORITE_CATEGORY_ID) {
            quickCategoryId = selectedCategoryId
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            onExpandToFullEditor(quickText, false, false, false, uri.toString(), quickCategoryId)
            quickText = ""
        }
    }

    val currentCategoryName = when {
        showRecycle -> "Recycle"
        showCompleted -> "Completed"
        selectedCategoryId == null -> "All reminders"
        selectedCategoryId == FAVORITE_CATEGORY_ID -> "Favorite"
        else -> categories.firstOrNull { it.id == selectedCategoryId }?.name ?: "My reminders"
    }

    val displayedReminders = remember(activeReminders, completedReminders, deletedReminders, selectedCategoryId, showCompleted, showRecycle, searchQuery, sortMode) {
        val base = when {
            showRecycle -> deletedReminders
            showCompleted -> completedReminders
            selectedCategoryId == null -> activeReminders
            selectedCategoryId == FAVORITE_CATEGORY_ID -> activeReminders.filter { it.isStarred }
            else -> activeReminders.filter { it.categoryId == selectedCategoryId }
        }
        val filtered = if (searchQuery.isBlank()) base
        else base.filter { it.title.contains(searchQuery, ignoreCase = true) }

        if (showRecycle || showCompleted) {
            filtered
        } else {
            when (sortMode) {
                ReminderSortMode.NEXT_REMINDER -> filtered.sortedWith(
                    compareBy<ReminderEntity>(
                        { it.triggerTimeMillis == null },
                        { it.triggerTimeMillis ?: Long.MAX_VALUE },
                        { -it.createdAtMillis }
                    )
                )
                ReminderSortMode.CREATED_TIME -> filtered.sortedByDescending { it.createdAtMillis }
            }
        }
    }

    val now = System.currentTimeMillis()
    val pastReminders = remember(displayedReminders, showCompleted, showRecycle, now, sortMode) {
        if (showCompleted || showRecycle || sortMode == ReminderSortMode.CREATED_TIME) emptyList()
        else displayedReminders.filter { !it.isCompleted && it.triggerTimeMillis != null && it.triggerTimeMillis < now }
    }
    val upcomingOrNoTime = remember(displayedReminders, showCompleted, showRecycle, now, sortMode) {
        if (showCompleted || showRecycle || sortMode == ReminderSortMode.CREATED_TIME) displayedReminders
        else displayedReminders.filter { it.isCompleted || it.triggerTimeMillis == null || it.triggerTimeMillis >= now }
    }

    val groupingActive = groupMode != ReminderGroupMode.NONE &&
        sortMode == ReminderSortMode.NEXT_REMINDER && !showCompleted && !showRecycle
    val reminderGroups = remember(displayedReminders, groupMode, groupingActive, now / 60_000L) {
        if (groupingActive) groupReminders(displayedReminders, groupMode, now) else emptyList()
    }

    Scaffold(
        containerColor = BgGray,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(BgGray)
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f)
                            .clickable { showCategorySheet = true }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.List,
                            contentDescription = "Categories",
                            tint = TextPrimary,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = currentCategoryName,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!showCompleted && !showRecycle) {
                            Box {
                                IconButton(onClick = { showSortMenu = true }) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.Sort,
                                        contentDescription = "Sort reminders",
                                        tint = TextPrimary
                                    )
                                }
                                DropdownMenu(
                                    expanded = showSortMenu,
                                    onDismissRequest = { showSortMenu = false },
                                    containerColor = CardWhite
                                ) {
                                    ReminderSortMode.entries.forEach { mode ->
                                        val isSelected = sortMode == mode
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = mode.label,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (isSelected) AccentBlue else TextPrimary
                                                )
                                            },
                                            trailingIcon = {
                                                if (isSelected) {
                                                    Icon(
                                                        imageVector = Icons.Default.Check,
                                                        contentDescription = null,
                                                        tint = AccentBlue,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            },
                                            onClick = {
                                                sortMode = mode
                                                showSortMenu = false
                                            }
                                        )
                                    }
                                    HorizontalDivider(color = DividerGray)
                                    Text(
                                        text = "Group by",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = TextSecondary,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                                    )
                                    ReminderGroupMode.entries.forEach { mode ->
                                        val isSelected = groupMode == mode
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = mode.label,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (isSelected) AccentBlue else TextPrimary
                                                )
                                            },
                                            trailingIcon = {
                                                if (isSelected) {
                                                    Icon(
                                                        imageVector = Icons.Default.Check,
                                                        contentDescription = null,
                                                        tint = AccentBlue,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            },
                                            onClick = {
                                                groupMode = mode
                                                AlertPreferences.setGroupModeName(groupPrefsContext, mode.name)
                                                showSortMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        IconButton(onClick = {
                            isSearching = !isSearching
                            if (!isSearching) searchQuery = ""
                        }) {
                            Icon(
                                imageVector = if (isSearching) Icons.Default.Close else Icons.Default.Search,
                                contentDescription = "Search",
                                tint = TextPrimary
                            )
                        }

                        Box {
                            IconButton(onClick = { showOptionsMenu = true }) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "More options",
                                    tint = TextPrimary
                                )
                            }

                            val menuContext = androidx.compose.ui.platform.LocalContext.current
                            DropdownMenu(
                                expanded = showOptionsMenu,
                                onDismissRequest = { showOptionsMenu = false },
                                containerColor = CardWhite
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Shop nearby alerts") },
                                    onClick = {
                                        showOptionsMenu = false
                                        menuContext.startActivity(android.content.Intent(menuContext, ShopAlertSetupActivity::class.java))
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Settings & sound") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Settings, contentDescription = null, tint = AccentBlue)
                                    },
                                    onClick = {
                                        showOptionsMenu = false
                                        onSoundVibrationSettingsClick()
                                    }
                                )
                                HorizontalDivider(color = DividerGray)
                                DropdownMenuItem(
                                    text = {
                                        Text(if (isImporting) "Scanning screenshots..." else "Import from screenshots")
                                    },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, tint = AccentBlue)
                                    },
                                    enabled = !isImporting,
                                    onClick = {
                                        showOptionsMenu = false
                                        onImportScreenshotsClick()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Notification rules") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.NotificationsActive, contentDescription = null, tint = AccentBlue)
                                    },
                                    onClick = {
                                        showOptionsMenu = false
                                        menuContext.startActivity(
                                            android.content.Intent(menuContext, NotificationRulesActivity::class.java)
                                        )
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Rule activity") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.History, contentDescription = null, tint = AccentBlue)
                                    },
                                    onClick = {
                                        showOptionsMenu = false
                                        onRuleActivityClick()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Health check") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = AccentBlue)
                                    },
                                    onClick = {
                                        showOptionsMenu = false
                                        onHealthCheckClick()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Export backup") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.UploadFile, contentDescription = null, tint = AccentBlue)
                                    },
                                    onClick = {
                                        showOptionsMenu = false
                                        onExportBackupClick()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Restore backup") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.DownloadForOffline, contentDescription = null, tint = AccentBlue)
                                    },
                                    onClick = {
                                        showOptionsMenu = false
                                        onRestoreBackupClick()
                                    }
                                )
                                if (showCompleted && completedReminders.isNotEmpty()) {
                                    HorizontalDivider(color = DividerGray)
                                    DropdownMenuItem(
                                        text = { Text("Delete all completed", color = PastTimeOrange) },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.DeleteForever, contentDescription = null, tint = PastTimeOrange)
                                        },
                                        onClick = {
                                            showOptionsMenu = false
                                            onDeleteAllCompletedClick()
                                        }
                                    )
                                }
                                if (showRecycle && deletedReminders.isNotEmpty()) {
                                    HorizontalDivider(color = DividerGray)
                                    DropdownMenuItem(
                                        text = { Text("Empty recycle", color = PastTimeOrange) },
                                        leadingIcon = {
                                            Icon(Icons.Outlined.DeleteForever, contentDescription = null, tint = PastTimeOrange)
                                        },
                                        onClick = {
                                            showOptionsMenu = false
                                            onEmptyRecycleBinClick()
                                        }
                                    )
                                }
                                HorizontalDivider(color = DividerGray)
                                DropdownMenuItem(
                                    text = { Text("Help") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Info, contentDescription = null, tint = AccentBlue)
                                    },
                                    onClick = {
                                        showOptionsMenu = false
                                        onHelpClick()
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("About (v${BuildConfig.VERSION_NAME})") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Info, contentDescription = null, tint = AccentBlue)
                                    },
                                    onClick = {
                                        showOptionsMenu = false
                                        onAboutClick()
                                    }
                                )
                            }
                        }
                    }
                }

                if (isSearching) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search reminders...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = CardWhite,
                            unfocusedContainerColor = CardWhite
                        )
                    )
                }
            }
        },
        bottomBar = {
            if (!showRecycle) {
                Surface(
                    color = CardWhite,
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                    shadowElevation = 10.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp)
                    ) {
                        // Shows the date, time and repeat found in typed or pasted text before you save.
                        val smartHint = remember(quickText) {
                            if (quickText.length < 4) null
                            else runCatching { SmartParser.parse(quickText) }.getOrNull()?.takeIf { it.triggerMillis != null }
                        }
                        if (smartHint != null) {
                            Text(
                                text = buildString {
                                    append(
                                        java.text.SimpleDateFormat("EEE, MMM d, h:mm a", java.util.Locale.getDefault())
                                            .format(java.util.Date(smartHint.triggerMillis!!))
                                    )
                                    if (smartHint.repeatRule.enabled) {
                                        append("  •  ").append(smartHint.repeatRule.getSummaryText(smartHint.triggerMillis))
                                    }
                                    append("\nReminder: ").append(smartHint.title)
                                },
                                fontSize = 12.sp,
                                color = AccentBlue,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BasicTextField(
                                value = quickText,
                                onValueChange = { quickText = it },
                                textStyle = TextStyle(fontSize = 17.sp, color = TextPrimary),
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(quickAddFocusRequester)
                                    .padding(vertical = 8.dp),
                                decorationBox = { innerTextField ->
                                    if (quickText.isEmpty()) {
                                        Text(
                                            text = "Add reminder",
                                            fontSize = 17.sp,
                                            color = Color(0xFF9E9E9E)
                                        )
                                    }
                                    innerTextField()
                                }
                            )

                            IconButton(
                                onClick = {
                                    if (quickText.isNotBlank()) {
                                        val leadsCsv = quickHeadsUpLeads?.let { LeadTime.format(it) }
                                        onQuickSave(quickText, quickCategoryId, leadsCsv)
                                        quickText = ""
                                        quickHeadsUpLeads = null
                                    } else {
                                        onExpandToFullEditor("", false, false, false, null, quickCategoryId)
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.CheckCircle,
                                    contentDescription = "Save reminder",
                                    tint = if (quickText.isNotBlank()) AccentBlue else Color(0xFFBDBDBD),
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(modifier = Modifier.weight(1f), onClick = {
                                onExpandToFullEditor(quickText, true, false, false, null, quickCategoryId)
                                quickText = ""
                            }) {
                                Icon(Icons.Outlined.CheckCircle, contentDescription = "Checklist", tint = TextSecondary)
                            }
                            IconButton(modifier = Modifier.weight(1f), onClick = {
                                onExpandToFullEditor(quickText, false, true, false, null, quickCategoryId)
                                quickText = ""
                            }) {
                                Icon(Icons.Outlined.CalendarToday, contentDescription = "Time", tint = TextSecondary)
                            }
                            IconButton(modifier = Modifier.weight(1f), onClick = {
                                onExpandToFullEditor(quickText, false, false, true, null, quickCategoryId)
                                quickText = ""
                            }) {
                                Icon(Icons.Outlined.LocationOn, contentDescription = "Place", tint = TextSecondary)
                            }
                            IconButton(modifier = Modifier.weight(1f), onClick = {
                                imagePicker.launch("image/*")
                            }) {
                                Icon(Icons.Outlined.PhotoCamera, contentDescription = "Image", tint = TextSecondary)
                            }
                            IconButton(modifier = Modifier.weight(1f), onClick = { showCategorySheet = true }) {
                                Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Category", tint = TextSecondary)
                            }
                            IconButton(modifier = Modifier.weight(1f), onClick = { showQuickHeadsUpDialog = true }) {
                                Icon(
                                    imageVector = Icons.Default.Notifications,
                                    contentDescription = "Heads-up alert",
                                    tint = if (quickHeadsUpLeads != null) AccentBlue else TextSecondary
                                )
                            }
                            IconButton(modifier = Modifier.weight(1f), onClick = onVoiceInputClick) {
                                Icon(Icons.Outlined.Mic, contentDescription = "Voice reminder", tint = AccentBlue)
                            }
                            val shopContext = androidx.compose.ui.platform.LocalContext.current
                            IconButton(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    shopContext.startActivity(
                                        android.content.Intent(shopContext, ShoppingVoiceActivity::class.java)
                                    )
                                }
                            ) {
                                Icon(
                                    androidx.compose.ui.res.painterResource(R.drawable.ic_cart_mic),
                                    contentDescription = "Shopping voice",
                                    tint = AccentBlue
                                )
                            }
                        }
                        if (showQuickHeadsUpDialog) {
                            LeadTimeDialog(
                                current = quickHeadsUpLeads,
                                allowDefault = true,
                                defaultLeads = defaultHeadsUpLeads,
                                onSelect = {
                                    quickHeadsUpLeads = it
                                    showQuickHeadsUpDialog = false
                                },
                                onDismiss = { showQuickHeadsUpDialog = false }
                            )
                        }
                    }
                }
            }
        }
    ) { paddingValues ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            if (showRecycle) {
                items(displayedReminders, key = { "recycled_${it.id}_${it.deletedAtMillis ?: 0L}" }) { reminder ->
                    RecycledReminderCard(
                        reminder = reminder,
                        onRestore = { onRestoreDeleted(reminder) },
                        onDeleteForever = { onDeleteForever(reminder) }
                    )
                }

                if (displayedReminders.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 80.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Recycle is empty. Swipe left or press & hold a reminder to move it here.",
                                color = TextSecondary,
                                fontSize = 15.sp
                            )
                        }
                    }
                }
            } else if (groupingActive) {
                reminderGroups.forEach { group ->
                    item(key = "group_header_${group.label}") {
                        Text(
                            text = group.label,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextSecondary,
                            modifier = Modifier.padding(start = 6.dp, top = 8.dp, bottom = 2.dp)
                        )
                    }
                    items(group.items, key = { "grouped_${it.id}_${it.lastModifiedMillis}" }) { reminder ->
                        val itemIsPast = !reminder.isCompleted &&
                            reminder.triggerTimeMillis != null &&
                            reminder.triggerTimeMillis < now
                        SwipeableReminderCard(
                            swipeDeleteFraction = swipeDeleteFraction,
                            reminder = reminder,
                            isPast = itemIsPast,
                            converters = converters,
                            onToggleComplete = { onToggleComplete(reminder) },
                            onClick = { onOpenDetail(reminder) },
                            onLongPress = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                reminderPendingDelete = reminder
                            },
                            onSwipeLeftToDelete = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onMoveToRecycle(reminder)
                            }
                        )
                    }
                }

                if (reminderGroups.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 80.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No reminders here yet. Type below or tap an icon to add one.",
                                color = TextSecondary,
                                fontSize = 15.sp
                            )
                        }
                    }
                }
            } else {
                if (pastReminders.isNotEmpty()) {
                    item {
                        Text(
                            text = "Past",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextSecondary,
                            modifier = Modifier.padding(start = 6.dp, top = 4.dp, bottom = 2.dp)
                        )
                    }
                    items(pastReminders, key = { "past_${it.id}_${it.lastModifiedMillis}" }) { reminder ->
                        SwipeableReminderCard(
                            swipeDeleteFraction = swipeDeleteFraction,
                            reminder = reminder,
                            isPast = true,
                            converters = converters,
                            onToggleComplete = { onToggleComplete(reminder) },
                            onClick = { onOpenDetail(reminder) },
                            onLongPress = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                reminderPendingDelete = reminder
                            },
                            onSwipeLeftToDelete = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onMoveToRecycle(reminder)
                            }
                        )
                    }
                    item { Spacer(modifier = Modifier.height(6.dp)) }
                }

                if (upcomingOrNoTime.isNotEmpty()) {
                    if (pastReminders.isNotEmpty()) {
                        item {
                            Text(
                                text = "Upcoming",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TextSecondary,
                                modifier = Modifier.padding(start = 6.dp, bottom = 2.dp)
                            )
                        }
                    }
                    items(upcomingOrNoTime, key = { "active_${it.id}_${it.lastModifiedMillis}" }) { reminder ->
                        val itemIsPast = !reminder.isCompleted &&
                            reminder.triggerTimeMillis != null &&
                            reminder.triggerTimeMillis < now
                        SwipeableReminderCard(
                            swipeDeleteFraction = swipeDeleteFraction,
                            reminder = reminder,
                            isPast = itemIsPast,
                            converters = converters,
                            onToggleComplete = { onToggleComplete(reminder) },
                            onClick = { onOpenDetail(reminder) },
                            onLongPress = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                reminderPendingDelete = reminder
                            },
                            onSwipeLeftToDelete = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onMoveToRecycle(reminder)
                            }
                        )
                    }
                }

                if (pastReminders.isEmpty() && upcomingOrNoTime.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 80.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No reminders here yet. Type below or tap an icon to add one.",
                                color = TextSecondary,
                                fontSize = 15.sp
                            )
                        }
                    }
                }
            }
        }
    }

    reminderPendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { reminderPendingDelete = null },
            title = { Text("Move to Recycle?") },
            text = {
                val safeTitle = target.title.ifBlank { "Untitled reminder" }
                Text("Move '$safeTitle' to Recycle? You can restore it anytime.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onMoveToRecycle(target)
                        reminderPendingDelete = null
                    }
                ) {
                    Text("Delete", color = PastTimeOrange, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { reminderPendingDelete = null }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }

    if (showCategorySheet) {
        ModalBottomSheet(
            onDismissRequest = { showCategorySheet = false },
            containerColor = CardWhite,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                val totalActive = activeReminders.size
                CategoryRow(
                    isSelected = !showCompleted && !showRecycle && selectedCategoryId == null,
                    iconTint = AccentBlue,
                    iconType = "ALL",
                    name = "All reminders",
                    isShared = false,
                    count = totalActive,
                    onClick = {
                        onSelectCategory(null, false, false)
                        showCategorySheet = false
                    }
                )

                val favCount = activeReminders.count { it.isStarred }
                CategoryRow(
                    isSelected = !showCompleted && !showRecycle && selectedCategoryId == FAVORITE_CATEGORY_ID,
                    iconTint = Color(0xFFFFB300),
                    iconType = "STAR",
                    name = "Favorite",
                    isShared = false,
                    count = favCount,
                    onClick = {
                        onSelectCategory(FAVORITE_CATEGORY_ID, false, false)
                        showCategorySheet = false
                    }
                )

                categories.forEach { cat ->
                    val count = activeReminders.count { it.categoryId == cat.id }
                    CategoryRow(
                        isSelected = !showCompleted && !showRecycle && selectedCategoryId == cat.id,
                        iconTint = Color(cat.colorHex),
                        iconType = cat.iconType,
                        name = cat.name,
                        isShared = cat.isShared,
                        count = count,
                        onClick = {
                            quickCategoryId = cat.id
                            onSelectCategory(cat.id, false, false)
                            showCategorySheet = false
                        },
                        onEdit = {
                            editCategoryName = cat.name
                            categoryToEdit = cat
                            showCategorySheet = false
                        },
                        onDelete = if (cat.id != 1L) {
                            {
                                categoryToDelete = cat
                                showCategorySheet = false
                            }
                        } else null
                    )
                }

                CategoryRow(
                    isSelected = showCompleted && !showRecycle,
                    iconTint = Color(0xFF43A047),
                    iconType = "DONE",
                    name = "Completed",
                    isShared = false,
                    count = completedReminders.size,
                    onClick = {
                        onSelectCategory(selectedCategoryId, true, false)
                        showCategorySheet = false
                    }
                )

                CategoryRow(
                    isSelected = showRecycle,
                    iconTint = PastTimeOrange,
                    iconType = "RECYCLE",
                    name = "Recycle",
                    isShared = false,
                    count = deletedReminders.size,
                    onClick = {
                        onSelectCategory(selectedCategoryId, false, true)
                        showCategorySheet = false
                    }
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = DividerGray)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            showCategorySheet = false
                            showNewCategoryDialog = true
                        }
                        .padding(vertical = 14.dp, horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Add category",
                        tint = Color(0xFF2E7D32),
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = "Add category",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextPrimary
                    )
                }

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    if (showNewCategoryDialog) {
        AlertDialog(
            onDismissRequest = { showNewCategoryDialog = false },
            title = { Text("New category") },
            text = {
                OutlinedTextField(
                    value = newCategoryName,
                    onValueChange = { newCategoryName = it },
                    placeholder = { Text("Category name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (newCategoryName.isNotBlank()) {
                            onAddCategory(newCategoryName)
                            newCategoryName = ""
                            showNewCategoryDialog = false
                        }
                    }
                ) {
                    Text("Add", color = AccentBlue, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewCategoryDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }
    categoryToEdit?.let { cat ->
        AlertDialog(
            onDismissRequest = { categoryToEdit = null },
            title = { Text("Rename category") },
            text = {
                OutlinedTextField(
                    value = editCategoryName,
                    onValueChange = { editCategoryName = it },
                    placeholder = { Text("Category name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (editCategoryName.isNotBlank()) {
                            onRenameCategory(cat, editCategoryName.trim())
                            categoryToEdit = null
                        }
                    }
                ) {
                    Text("Save", color = AccentBlue, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { categoryToEdit = null }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }

    categoryToDelete?.let { cat ->
        AlertDialog(
            onDismissRequest = { categoryToDelete = null },
            title = { Text("Delete category?") },
            text = {
                Text(
                    "Delete \"${cat.name}\"? Its reminders will not be deleted; they will be moved to My reminders.",
                    color = TextSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (quickCategoryId == cat.id) quickCategoryId = 1L
                        onDeleteCategory(cat)
                        categoryToDelete = null
                    }
                ) {
                    Text("Delete", color = PastTimeOrange, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { categoryToDelete = null }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeableReminderCard(
    reminder: ReminderEntity,
    isPast: Boolean,
    converters: Converters,
    onToggleComplete: () -> Unit,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onSwipeLeftToDelete: () -> Unit,
    swipeDeleteFraction: Float = 0.6f
) {
    val currentOnSwipeLeft by rememberUpdatedState(onSwipeLeftToDelete)
    val swipeFractionNow by rememberUpdatedState(swipeDeleteFraction)

    val baseConfig = androidx.compose.ui.platform.LocalViewConfiguration.current
    val swipeConfig = remember(baseConfig) {
        object : androidx.compose.ui.platform.ViewConfiguration by baseConfig {
            override val touchSlop: Float get() = baseConfig.touchSlop * 2.5f
        }
    }

    CompositionLocalProvider(androidx.compose.ui.platform.LocalViewConfiguration provides swipeConfig) {
        BoxWithConstraints {
            val widthPx = with(androidx.compose.ui.platform.LocalDensity.current) { maxWidth.toPx() }
            val stateHolder = remember { arrayOfNulls<SwipeToDismissBoxState>(1) }
            val dismissState = rememberSwipeToDismissBoxState(
                positionalThreshold = { total -> total * swipeFractionNow },
                confirmValueChange = { value ->
                    if (value == SwipeToDismissBoxValue.EndToStart) {
                        val offset = try {
                            stateHolder[0]?.requireOffset() ?: 0f
                        } catch (_: Exception) {
                            0f
                        }
                        if (widthPx > 0f && kotlin.math.abs(offset) / widthPx >= swipeFractionNow - 0.03f) {
                            currentOnSwipeLeft()
                        }
                    }
                    false
                }
            )
            stateHolder[0] = dismissState

            SwipeToDismissBox(
                state = dismissState,
                enableDismissFromStartToEnd = false,
                enableDismissFromEndToStart = true,
                backgroundContent = {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(18.dp))
                            .background(PastTimeOrange)
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Recycle",
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = "Move to Recycle",
                                tint = Color.White
                            )
                        }
                    }
                }
            ) {
                ReminderCard(
                    reminder = reminder,
                    isPast = isPast,
                    converters = converters,
                    onToggleComplete = onToggleComplete,
                    onClick = onClick,
                    onLongPress = onLongPress
                )
            }
        }
    }
}

@Composable
private fun RecycledReminderCard(
    reminder: ReminderEntity,
    onRestore: () -> Unit,
    onDeleteForever: () -> Unit
) {
    Surface(
        color = CardWhite,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = reminder.title.ifBlank { "Untitled reminder" },
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            SnoozedUntilBadge(reminder.id)
                reminder.deletedAtMillis?.let { deletedAt ->
                    Spacer(modifier = Modifier.height(4.dp))
                    val fmt = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault())
                    Text(
                        text = "Deleted ${fmt.format(Date(deletedAt))}",
                        fontSize = 12.sp,
                        color = TextSecondary
                    )
                }
            }

            IconButton(onClick = onRestore) {
                Icon(
                    imageVector = Icons.Default.Restore,
                    contentDescription = "Restore reminder",
                    tint = AccentBlue
                )
            }
            IconButton(onClick = onDeleteForever) {
                Icon(
                    imageVector = Icons.Outlined.DeleteForever,
                    contentDescription = "Delete forever",
                    tint = PastTimeOrange
                )
            }
        }
    }
}

@Composable
private fun CategoryRow(
    isSelected: Boolean,
    iconTint: Color,
    iconType: String,
    name: String,
    isShared: Boolean,
    count: Int,
    onClick: () -> Unit,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 13.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .border(
                    width = if (isSelected) 6.dp else 1.5.dp,
                    color = if (isSelected) AccentBlue else Color(0xFFBDBDBD),
                    shape = CircleShape
                )
        )
        Spacer(modifier = Modifier.width(16.dp))
        Icon(
            imageVector = when (iconType) {
                "CHECK" -> Icons.Default.Edit
                "DONE" -> Icons.Default.CheckCircle
                "RECYCLE" -> Icons.Outlined.Delete
                "ALL" -> Icons.AutoMirrored.Filled.List
                else -> Icons.Default.Notifications
            },
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(14.dp))
        Text(
            text = name,
            fontSize = 17.sp,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (isShared) {
            Icon(
                imageVector = Icons.Outlined.People,
                contentDescription = "Shared",
                tint = TextSecondary,
                modifier = Modifier
                    .size(18.dp)
                    .padding(end = 4.dp)
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = count.toString(),
            fontSize = 15.sp,
            color = TextSecondary
        )
        if (onEdit != null) {
            IconButton(onClick = onEdit, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = "Rename category",
                    tint = TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        if (onDelete != null) {
            IconButton(onClick = onDelete, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = "Delete category",
                    tint = PastTimeOrange,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ReminderCard(
    reminder: ReminderEntity,
    isPast: Boolean,
    converters: Converters,
    onToggleComplete: () -> Unit,
    onClick: () -> Unit,
    onLongPress: () -> Unit = {}
) {
    val checklist = remember(reminder.checklistJson) { converters.jsonToChecklist(reminder.checklistJson) }
    val repeatRule = remember(reminder.repeatRuleJson) { converters.jsonToRepeatRule(reminder.repeatRuleJson) }
    val hasNoTime = reminder.triggerTimeMillis == null && !reminder.isCompleted

    Surface(
        color = when {
            isPast -> if (isSystemInDarkTheme()) Color(0xFF2A2A30) else Color(0xFFEDEDED)
            hasNoTime -> if (isSystemInDarkTheme()) Color(0xFF23252E) else Color(0xFFF3F6FC)
            else -> CardWhite
        },
        border = if (hasNoTime) BorderStroke(1.dp, AccentBlue.copy(alpha = 0.25f)) else null,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongPress
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .border(
                        BorderStroke(1.8.dp, if (reminder.isCompleted) AccentBlue else Color(0xFF9E9E9E)),
                        CircleShape
                    )
                    .background(if (reminder.isCompleted) AccentBlue else Color.Transparent)
                    .clickable(onClick = onToggleComplete),
                contentAlignment = Alignment.Center
            ) {
                if (reminder.isCompleted) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = "Completed",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = reminder.title.ifBlank { "Checklist (${checklist.size} items)" },
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (reminder.isCompleted) TextSecondary else TextPrimary,
                    textDecoration = if (reminder.isCompleted) TextDecoration.LineThrough else TextDecoration.None
                )

                if (checklist.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    CardChecklist(reminder, checklist)
                }

                if (reminder.triggerTimeMillis != null) {
                    Spacer(modifier = Modifier.height(4.dp))
                    val fmt = if (reminder.isAllDay) {
                        SimpleDateFormat("EEE, MMM d", Locale.getDefault())
                    } else {
                        SimpleDateFormat("EEE, MMM d, h:mm a", Locale.getDefault())
                    }
                    val snoozedAt = rememberSnoozedUntil(reminder.id)
                    Text(
                        text = fmt.format(Date(snoozedAt ?: reminder.triggerTimeMillis)),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (isPast && snoozedAt == null) PastTimeOrange else AccentBlue
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    val cardCtx = androidx.compose.ui.platform.LocalContext.current
                    var cardSnoozeTick by remember(reminder.id) { mutableIntStateOf(0) }
                    key(cardSnoozeTick) {
                        SnoozedUntilBadge(
                            reminderId = reminder.id,
                            repeatAtMillis = reminder.triggerTimeMillis,
                            onCancelSnooze = {
                                AlarmScheduler.cancelSnooze(cardCtx, reminder.id)
                                cardSnoozeTick++
                            }
                        )
                    }
                } else if (!reminder.isCompleted) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        color = AccentBlue.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Schedule,
                                contentDescription = null,
                                tint = AccentBlue,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "No time set",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = AccentBlue
                            )
                        }
                    }
                }

                if (repeatRule.unit != RepeatUnit.NONE) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Repeat,
                            contentDescription = null,
                            tint = TextSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = repeatRule.getSummaryText(reminder.triggerTimeMillis),
                            fontSize = 13.sp,
                            color = TextSecondary
                        )
                    }
                }

                if (!reminder.placeName.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Outlined.LocationOn,
                            contentDescription = null,
                            tint = TextSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = reminder.placeName,
                            fontSize = 13.sp,
                            color = TextSecondary
                        )
                    }
                }

                if (!reminder.isCompleted && reminder.triggerTimeMillis != null) {
                    val cardCtx = androidx.compose.ui.platform.LocalContext.current
                    if (reminder.bypassDnd) {
                        Spacer(modifier = Modifier.height(3.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Notifications,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(text = "Skip Do Not Disturb", fontSize = 13.sp, color = TextSecondary, maxLines = 1)
                        }
                    }
                    val headsUpLeads = remember(reminder.alertLeadsCsv) {
                        AlarmScheduler.effectiveLeads(cardCtx, reminder)
                    }
                    if (headsUpLeads.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(3.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Notifications,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Heads-up: ${LeadTime.describe(headsUpLeads)}",
                                fontSize = 13.sp,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            if (reminder.isStarred) {
                Icon(
                    imageVector = Icons.Default.Star,
                    contentDescription = "Starred",
                    tint = Color(0xFFFFB300),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
