package com.example.myreminder

import android.Manifest
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

var BgGray by mutableStateOf(Color(0xFFF6F7F9))
var CardWhite by mutableStateOf(Color(0xFFFFFFFF))
var TextPrimary by mutableStateOf(Color(0xFF1C1C1E))
var TextSecondary by mutableStateOf(Color(0xFF6E6E73))
var DividerGray by mutableStateOf(Color(0xFFE5E5EA))
var PastTimeOrange by mutableStateOf(Color(0xFFE65100))
val AccentBlue = Color(0xFF2979FF)

fun applyPalette(isDark: Boolean) {
    if (isDark) {
        BgGray = Color(0xFF121214)
        CardWhite = Color(0xFF1E1E22)
        TextPrimary = Color(0xFFF2F2F7)
        TextSecondary = Color(0xFFAEAEB2)
        DividerGray = Color(0xFF2C2C30)
        PastTimeOrange = Color(0xFFFF8A50)
    } else {
        BgGray = Color(0xFFF6F7F9)
        CardWhite = Color(0xFFFFFFFF)
        TextPrimary = Color(0xFF1C1C1E)
        TextSecondary = Color(0xFF6E6E73)
        DividerGray = Color(0xFFE5E5EA)
        PastTimeOrange = Color(0xFFE65100)
    }
}

data class ImportCandidate(
    val title: String,
    val triggerTimeMillis: Long?,
    val repeatRule: RepeatRule,
    val placeName: String? = null,
    val notes: List<String> = emptyList()
)

/** Body of one settings page; the header shows its title. */
@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    SettingsPanel(content = content)
}

/** One line of the combined log: either a reminder alert or a notification-rule action. */
private data class LogRow(
    val timeMillis: Long,
    val title: String,
    val lines: List<String>,
    val filterKey: String
)

/** Title compared without case, extra spaces or surrounding whitespace. */

private fun formatReminderForShare(
    reminder: ReminderEntity,
    categoryName: String?,
    converters: Converters
): String = buildString {
    append("Reminder: ").append(reminder.title.trim())
    reminder.triggerTimeMillis?.let { trig ->
        val fmt = SimpleDateFormat(
            if (reminder.isAllDay) "EEE, MMM d, yyyy" else "EEE, MMM d, yyyy 'at' h:mm a",
            Locale.getDefault()
        )
        append("\nWhen: ").append(fmt.format(Date(trig)))
    }
    val rule = converters.jsonToRepeatRule(reminder.repeatRuleJson)
    if (rule.enabled && rule.unit != RepeatUnit.NONE) {
        append("\nRepeat: ").append(rule.getSummaryText(reminder.triggerTimeMillis))
    }
    if (!reminder.placeName.isNullOrBlank()) {
        append("\nPlace: ").append(reminder.placeName)
    }
    if (!categoryName.isNullOrBlank()) {
        append("\nCategory: ").append(categoryName)
    }
    val checklist = converters.jsonToChecklist(reminder.checklistJson)
    if (checklist.isNotEmpty()) {
        append("\nChecklist:")
        checklist.forEach { item ->
            append("\n").append(if (item.isChecked) "[x] " else "[ ] ").append(item.text)
        }
    }
}

private fun shareReminder(
    context: android.content.Context,
    reminder: ReminderEntity,
    categoryName: String?,
    converters: Converters
) {
    val text = formatReminderForShare(reminder, categoryName, converters)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, reminder.title)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(
        Intent.createChooser(intent, "Share reminder")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )
}

private fun normalizedReminderTitle(title: String): String =
    title.trim().replace(Regex("\\s+"), " ").lowercase(Locale.getDefault())

/**
 * Identity of a reminder's configuration (title, time to the minute, repeat rule). Used to stop
 * screenshot import from creating a reminder that already exists.
 */
private fun importKey(converters: Converters, title: String, triggerMillis: Long?, repeatJson: String?): String {
    val repeat = runCatching {
        converters.repeatRuleToJson(converters.jsonToRepeatRule(repeatJson))
    }.getOrDefault(repeatJson ?: "")
    return normalizedReminderTitle(title) + "|" + (triggerMillis?.let { it / 60_000L }?.toString() ?: "none") + "|" + repeat
}

/** Full configuration of a reminder, ignoring completed/deleted/starred state and timestamps. Used by restore and cleanup. */
private fun configKey(r: ReminderEntity): String =
    listOf(
        normalizedReminderTitle(r.title),
        r.triggerTimeMillis?.toString() ?: "none",
        r.isAllDay.toString(),
        r.repeatRuleJson,
        r.placeName ?: "",
        r.categoryId.toString(),
        r.alertStrength,
        r.bypassDnd.toString(),
        r.checklistJson
    ).joinToString("|")

fun alertStrengthFromString(value: String?): AlertStrength =
    runCatching { AlertStrength.valueOf(value ?: "") }.getOrDefault(AlertStrength.STRONG)

private fun stringListToJsonArray(items: List<String>): JSONArray = JSONArray().apply {
    items.forEach { put(it) }
}

private fun jsonArrayToStringList(arr: JSONArray?): List<String> {
    if (arr == null) return emptyList()
    return (0 until arr.length()).mapNotNull { idx ->
        if (arr.isNull(idx)) null else arr.optString(idx)
    }
}

fun notificationRuleToJson(rule: NotificationRule): JSONObject = JSONObject().apply {
    put("id", rule.id)
    put("name", rule.name)
    put("enabled", rule.enabled)
    put("packageName", rule.packageName)
    put("appLabel", rule.appLabel)
    put("keywords", stringListToJsonArray(rule.keywords))
    put("matchAll", rule.matchAll)
    put("excludeKeywords", stringListToJsonArray(rule.excludeKeywords))
    put("titleTemplate", rule.titleTemplate)
    put("delayMinutes", rule.delayMinutes)
    put("repeatInterval", rule.repeatInterval)
    put("repeatUnit", rule.repeatUnit)
    put("alertStrength", rule.alertStrength)
    put("dedupeMinutes", rule.dedupeMinutes)
    put("lastTriggeredMillis", rule.lastTriggeredMillis)
    put("triggerCount", rule.triggerCount)
}

private fun notificationRuleFromJson(obj: JSONObject): NotificationRule = NotificationRule(
    id = obj.optString("id", UUID.randomUUID().toString()).ifBlank { UUID.randomUUID().toString() },
    name = obj.optString("name", ""),
    enabled = obj.optBoolean("enabled", true),
    packageName = obj.optString("packageName", ""),
    appLabel = obj.optString("appLabel", ""),
    keywords = jsonArrayToStringList(obj.optJSONArray("keywords")),
    matchAll = obj.optBoolean("matchAll", false),
    excludeKeywords = jsonArrayToStringList(obj.optJSONArray("excludeKeywords")),
    titleTemplate = obj.optString("titleTemplate", "{title}").ifBlank { "{title}" },
    delayMinutes = obj.optInt("delayMinutes", 5).coerceAtLeast(0),
    repeatInterval = obj.optInt("repeatInterval", 0).coerceAtLeast(0),
    repeatUnit = obj.optString("repeatUnit", "MINUTE").ifBlank { "MINUTE" },
    alertStrength = obj.optString("alertStrength", AlertStrength.STRONG.name).ifBlank { AlertStrength.STRONG.name },
    dedupeMinutes = obj.optInt("dedupeMinutes", 10).coerceAtLeast(1),
    lastTriggeredMillis = obj.optLong("lastTriggeredMillis", 0L),
    triggerCount = obj.optInt("triggerCount", 0)
)

enum class AppScreen {
    HOME,
    EDIT,
    REPEAT,
    DETAIL
}

class MainActivity : ComponentActivity() {

    private var widgetActionState by mutableStateOf<String?>(null)
    private var widgetReminderIdState by mutableStateOf<Long?>(null)

    // Refresh shop-nearby circles after lists were edited, ticked or recycled.
    override fun onStop() {
        super.onStop()
        ShoppingGeo.syncInBackground(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ShoppingGeo.keepPlacesFilled(this)

        handleWidgetIntent(intent)

        val db = ReminderDatabase.getInstance(this)
        val dao = db.reminderDao()
        val converters = Converters()

        val permissionLauncher = registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { _ -> }

        val permsToRequest = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            permsToRequest.add(Manifest.permission.RECORD_AUDIO)
        }
        if (permsToRequest.isNotEmpty()) {
            permissionLauncher.launch(permsToRequest.toTypedArray())
        }

        val nightMask = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        applyPalette(nightMask == android.content.res.Configuration.UI_MODE_NIGHT_YES)

        setContent {
            val isDark = isSystemInDarkTheme()

            SideEffect {
                applyPalette(isDark)
                if (isDark) {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                        navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    )
                } else {
                    enableEdgeToEdge(
                        statusBarStyle = SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        ),
                        navigationBarStyle = SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        )
                    )
                }
            }

            val colorScheme = if (isDark) {
                darkColorScheme(
                    primary = AccentBlue,
                    background = BgGray,
                    surface = CardWhite,
                    onBackground = TextPrimary,
                    onSurface = TextPrimary
                )
            } else {
                lightColorScheme(
                    primary = AccentBlue,
                    background = BgGray,
                    surface = CardWhite,
                    onBackground = TextPrimary,
                    onSurface = TextPrimary
                )
            }

            MaterialTheme(colorScheme = colorScheme) {
                MyReminderRoot(
                    dao = dao,
                    converters = converters,
                    widgetAction = widgetActionState,
                    widgetReminderId = widgetReminderIdState,
                    onConsumeWidgetAction = {
                        widgetActionState = null
                        widgetReminderIdState = null
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleWidgetIntent(intent)
    }

    private fun handleWidgetIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.getStringExtra(ReminderWidgetProvider.EXTRA_WIDGET_ACTION)
        if (!action.isNullOrBlank()) {
            widgetActionState = action
            val id = intent.getLongExtra(ReminderWidgetProvider.EXTRA_REMINDER_ID, -1L)
            widgetReminderIdState = if (id > 0L) id else null
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun MyReminderRoot(
    dao: ReminderDao,
    converters: Converters,
    widgetAction: String?,
    widgetReminderId: Long?,
    onConsumeWidgetAction: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val activeReminders by remember(dao) { dao.getActiveReminders() }.collectAsState(initial = emptyList())
    val completedReminders by remember(dao) { dao.getCompletedReminders() }.collectAsState(initial = emptyList())
    val deletedReminders by remember(dao) { dao.getDeletedReminders() }.collectAsState(initial = emptyList())
    val categories by remember(dao) { dao.getAllCategories() }.collectAsState(initial = emptyList())

    var currentScreen by remember { mutableStateOf(AppScreen.HOME) }
    var defaultCategoryId by remember { mutableStateOf(AlertPreferences.getDefaultCategoryId(context)) }
    var selectedCategoryId by remember { mutableStateOf(defaultCategoryId) }
    var showCompleted by remember { mutableStateOf(false) }
    var showRecycle by remember { mutableStateOf(false) }
    var focusQuickAddTrigger by remember { mutableIntStateOf(0) }
    var homeRefreshKey by remember { mutableIntStateOf(0) }
    var showLogDialog by remember { mutableStateOf(false) }
    var showImportLogDialog by remember { mutableStateOf(false) }
    var settingsPage by remember { mutableStateOf<String?>(null) }
    val settingsListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val homeListState = androidx.compose.foundation.lazy.rememberLazyListState()

    var editingReminderId by remember { mutableStateOf<Long?>(null) }
    var draftTitle by remember { mutableStateOf("") }
    var draftChecklist by remember { mutableStateOf<List<ChecklistItem>>(emptyList()) }
    var draftTriggerMillis by remember { mutableStateOf<Long?>(null) }
    var draftIsAllDay by remember { mutableStateOf(false) }
    var draftRepeatRule by remember { mutableStateOf(RepeatRule()) }
    var draftPlaceName by remember { mutableStateOf<String?>(null) }
    var draftImageUri by remember { mutableStateOf<String?>(null) }
    var draftCategoryId by remember { mutableStateOf(1L) }
    var draftAlertStrength by remember { mutableStateOf(AlertPreferences.getDefaultAlertStrength(context)) }
    var draftBypassDnd by remember { mutableStateOf(false) }
    var draftLeads by remember { mutableStateOf<List<Int>?>(null) }
    var draftIsStarred by remember { mutableStateOf(false) }

    var viewingReminderId by remember { mutableStateOf<Long?>(null) }
    var importedCandidates by remember { mutableStateOf<List<ImportCandidate>>(emptyList()) }
    var selectedImportIndices by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var showImportDialog by remember { mutableStateOf(false) }
    var importDuplicateIndices by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var showHelpDialog by remember { mutableStateOf(false) }
    var showHealthDialog by remember { mutableStateOf(false) }
    var showRuleActivityDialog by remember { mutableStateOf(false) }
    var backupSettingsRefresh by remember { mutableIntStateOf(0) }
    var dismissStopsAll by remember { mutableStateOf(AlertPreferences.isDismissStopsAllWatchRepeats(context)) }
    var followDnd by remember { mutableStateOf(AlertPreferences.isFollowDnd(context)) }
    var defaultLeads by remember { mutableStateOf(AlertPreferences.getDefaultLeads(context)) }
    var showDefaultLeadDialog by remember { mutableStateOf(false) }
    var aiImportOn by remember { mutableStateOf(AiImport.isSwitchedOn(context)) }
    var aiApiKey by remember { mutableStateOf(AiImport.apiKey(context)) }
    var aiModel by remember { mutableStateOf(AiImport.model(context)) }
    var snoozeMinutes by remember { mutableIntStateOf(AlertPreferences.getSnoozeMinutes(context)) }
    var escalationMinutes by remember { mutableIntStateOf(AlertPreferences.getEscalationMinutes(context)) }
    var showEmptyRecycleConfirm by remember { mutableStateOf(false) }
    var showDeleteCompletedConfirm by remember { mutableStateOf(false) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }

    var showPresetTimes by remember {
        mutableStateOf(AlertPreferences.isShowPresetTimes(context))
    }
    var showPresetPlaces by remember {
        mutableStateOf(AlertPreferences.isShowPresetPlaces(context))
    }
    var defaultAlertStrength by remember {
        mutableStateOf(AlertPreferences.getDefaultAlertStrength(context))
    }
    var selectedAlertBgPreset by remember {
        mutableStateOf(AlertPreferences.getAlertBackgroundPreset(context))
    }
    var alertBgImageUri by remember {
        mutableStateOf(AlertPreferences.getAlertBackgroundImageUri(context))
    }
    var allDayAlertTimeLabel by remember {
        mutableStateOf(AlertPreferences.formatAllDayAlertTime(context))
    }
    var ringtoneTitle by remember {
        mutableStateOf(AlertPreferences.getRingtoneTitle(context))
    }
    var selectedVibrationIndex by remember {
        mutableIntStateOf(AlertPreferences.getVibrationIndex(context))
    }
    var watchPulseEnabled by remember {
        mutableStateOf(AlertPreferences.isWatchPulseEnabled(context))
    }
    var completedRetentionDays by remember {
        mutableIntStateOf(AlertPreferences.getCompletedRetentionDays(context))
    }
    var recycleRetentionDays by remember {
        mutableIntStateOf(AlertPreferences.getRecycleRetentionDays(context))
    }
    var logRetentionDays by remember {
        mutableIntStateOf(AlertPreferences.getLogRetentionDays(context))
    }
    var watchPulseIntervalSec by remember {
        mutableIntStateOf(AlertPreferences.getWatchPulseIntervalSec(context))
    }
    var watchIntervalText by remember {
        mutableStateOf(AlertPreferences.getWatchPulseIntervalSec(context).toString())
    }
    var watchPulseDurationSec by remember {
        mutableIntStateOf(AlertPreferences.getWatchPulseDurationSec(context))
    }
    var swipeDeletePercent by remember {
        mutableIntStateOf(AlertPreferences.getSwipeDeletePercent(context))
    }
    var selectedWidgetTheme by remember {
        mutableStateOf(WidgetColorTheme.fromKey(AlertPreferences.getWidgetThemeKey(context)))
    }

    fun syncSettingsUiFromPrefs() {
        showPresetTimes = AlertPreferences.isShowPresetTimes(context)
        showPresetPlaces = AlertPreferences.isShowPresetPlaces(context)
        defaultAlertStrength = AlertPreferences.getDefaultAlertStrength(context)
        selectedAlertBgPreset = AlertPreferences.getAlertBackgroundPreset(context)
        alertBgImageUri = AlertPreferences.getAlertBackgroundImageUri(context)
        allDayAlertTimeLabel = AlertPreferences.formatAllDayAlertTime(context)
        ringtoneTitle = AlertPreferences.getRingtoneTitle(context)
        selectedVibrationIndex = AlertPreferences.getVibrationIndex(context)
        watchPulseEnabled = AlertPreferences.isWatchPulseEnabled(context)
        completedRetentionDays = AlertPreferences.getCompletedRetentionDays(context)
        recycleRetentionDays = AlertPreferences.getRecycleRetentionDays(context)
        logRetentionDays = AlertPreferences.getLogRetentionDays(context)
        watchPulseIntervalSec = AlertPreferences.getWatchPulseIntervalSec(context)
        watchIntervalText = watchPulseIntervalSec.toString()
        watchPulseDurationSec = AlertPreferences.getWatchPulseDurationSec(context)
        swipeDeletePercent = AlertPreferences.getSwipeDeletePercent(context)
        dismissStopsAll = AlertPreferences.isDismissStopsAllWatchRepeats(context)
        followDnd = AlertPreferences.isFollowDnd(context)
        defaultLeads = AlertPreferences.getDefaultLeads(context)
        snoozeMinutes = AlertPreferences.getSnoozeMinutes(context)
        escalationMinutes = AlertPreferences.getEscalationMinutes(context)
        selectedWidgetTheme = WidgetColorTheme.fromKey(AlertPreferences.getWidgetThemeKey(context))
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            if (dao.getAllCategories().first().isEmpty()) {
                dao.insertCategory(CategoryEntity(id = 1L, name = "My reminders", colorHex = 0xFF2979FF, iconType = "BELL"))
                dao.insertCategory(CategoryEntity(id = 2L, name = "Personal", colorHex = 0xFF43A047, iconType = "CHECK"))
                dao.insertCategory(CategoryEntity(id = 3L, name = "Work", colorHex = 0xFFFB8C00, iconType = "BELL"))
                dao.insertCategory(CategoryEntity(id = 4L, name = "Shopping", colorHex = 0xFF8E24AA, iconType = "CHECK"))
            }
            val now = System.currentTimeMillis()
            val compDays = AlertPreferences.getCompletedRetentionDays(context)
            if (compDays > 0) {
                dao.purgeOldCompletedReminders(now - compDays * 86_400_000L)
            }
            val recDays = AlertPreferences.getRecycleRetentionDays(context)
            if (recDays > 0) {
                dao.purgeOldDeletedReminders(now - recDays * 86_400_000L)
            }
            ReminderLog.purgeOld(context)
            AutoBackup.runIfDue(context)
            ReminderWidgetProvider.notifyAllWidgets(context)
        }
    }

    LaunchedEffect(widgetAction, widgetReminderId, activeReminders) {
        if (widgetAction == ReminderWidgetProvider.ACTION_QUICK_ADD) {
            currentScreen = AppScreen.HOME
            showCompleted = false
            showRecycle = false
            focusQuickAddTrigger += 1
            onConsumeWidgetAction()
        } else if (widgetAction == ReminderWidgetProvider.ACTION_OPEN_DETAIL && widgetReminderId != null) {
            if (activeReminders.any { it.id == widgetReminderId }) {
                viewingReminderId = widgetReminderId
                currentScreen = AppScreen.DETAIL
                onConsumeWidgetAction()
            }
        }
    }

    BackHandler(enabled = currentScreen != AppScreen.HOME) {
        currentScreen = when (currentScreen) {
            AppScreen.REPEAT -> AppScreen.EDIT
            AppScreen.EDIT -> if (viewingReminderId != null && editingReminderId == viewingReminderId) AppScreen.DETAIL else AppScreen.HOME
            AppScreen.DETAIL -> AppScreen.HOME
            AppScreen.HOME -> AppScreen.HOME
        }
    }

    val alertBgPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            AlertPreferences.setAlertBackgroundImageUri(context, uri.toString())
            alertBgImageUri = uri.toString()
        }
    }

    // The Google speech popup plays a loud start/stop beep. Mute the sound streams while it is
    // open and restore them as soon as it returns.
    val voiceMutedStreams = remember { mutableListOf<Int>() }

    fun muteVoiceBeep() {
        val am = context.getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager
            ?: return
        listOf(
            android.media.AudioManager.STREAM_MUSIC,
            android.media.AudioManager.STREAM_NOTIFICATION,
            android.media.AudioManager.STREAM_SYSTEM
        ).forEach { stream ->
            try {
                if (!am.isStreamMute(stream)) {
                    am.adjustStreamVolume(stream, android.media.AudioManager.ADJUST_MUTE, 0)
                    voiceMutedStreams.add(stream)
                }
            } catch (_: Exception) {
            }
        }
    }

    fun restoreVoiceBeep() {
        if (voiceMutedStreams.isEmpty()) return
        val am = context.getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager
        voiceMutedStreams.toList().forEach { stream ->
            try {
                am?.adjustStreamVolume(stream, android.media.AudioManager.ADJUST_UNMUTE, 0)
            } catch (_: Exception) {
            }
        }
        voiceMutedStreams.clear()
    }

    // Restores the muted sound streams after a delay. A newer voice session cancels older timers.
    val voiceRestoreToken = remember { intArrayOf(0) }

    fun scheduleVoiceRestore(delayMs: Long) {
        voiceRestoreToken[0] = voiceRestoreToken[0] + 1
        val token = voiceRestoreToken[0]
        scope.launch {
            kotlinx.coroutines.delay(delayMs)
            if (voiceRestoreToken[0] == token) restoreVoiceBeep()
        }
    }

    fun saveSpokenReminder(spoken: String) {
        val shoppingIds = categories.filter { it.name.equals("Shopping", ignoreCase = true) }.map { it.id }
        val shopNames = activeReminders.filter { it.categoryId in shoppingIds }.map { it.title }
        if (ShoppingVoiceHelper.looksLikeShopping(spoken, shopNames)) {
            context.startActivity(Intent(context, ShoppingVoiceActivity::class.java).putExtra(ShoppingVoiceActivity.EXTRA_TEXT, spoken))
            return
        }
        val parsed = runCatching { SmartParser.parse(spoken) }.getOrNull()
        val finalTitle = parsed?.title?.trim()?.takeIf { it.isNotEmpty() } ?: spoken
        val finalTrigger = parsed?.triggerMillis
        val finalRepeat = parsed?.repeatRule ?: RepeatRule()
        val configuredStrength = AlertPreferences.getDefaultAlertStrength(context)

        scope.launch {
            val now = System.currentTimeMillis()
            val entity = ReminderEntity(
                title = finalTitle,
                triggerTimeMillis = finalTrigger,
                repeatRuleJson = converters.repeatRuleToJson(finalRepeat),
                categoryId = (selectedCategoryId?.takeIf { it > 0L } ?: 1L),
                alertStrength = configuredStrength.name,
                createdAtMillis = now,
                lastModifiedMillis = now
            )
            try {
                val newId = withContext(Dispatchers.IO) { dao.insertReminder(entity) }
                if (newId <= 0L) error("The database did not return a reminder ID.")
                val saved = entity.copy(id = newId)
                if (saved.triggerTimeMillis != null) {
                    AlarmScheduler.ensureChannels(context)
                    AlarmScheduler.scheduleReminder(context, saved)
                }
                ReminderWidgetProvider.notifyAllWidgets(context)
                // Make the home list pick up the new reminder right away.
                homeRefreshKey++
                val msg = buildString {
                    append("Saved: ${saved.title}")
                    if (saved.triggerTimeMillis != null) {
                        val fmt = SimpleDateFormat("EEE, MMM d, h:mm a", Locale.getDefault())
                        append(" (${fmt.format(Date(saved.triggerTimeMillis))})")
                    }
                    if (finalRepeat.enabled && finalRepeat.unit != RepeatUnit.NONE) {
                        append(" • Repeats every ${finalRepeat.interval} ${finalRepeat.unit.pluralLabel}")
                    }
                }
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            } catch (e: Exception) {
                Toast.makeText(context, "Could not save reminder: ${e.localizedMessage ?: "database error"}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val pickBackupFolderLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {
            }
            AutoBackup.setTreeUri(context, uri)
            if (AutoBackup.frequencyDays(context) == 0) AutoBackup.setFrequencyDays(context, 7)
            backupSettingsRefresh++
            scope.launch {
                val message = AutoBackup.runBackupNow(context)
                backupSettingsRefresh++
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    val exportLogLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    val csv = withContext(Dispatchers.IO) {
                        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                        fun esc(v: String) = "\"" + v.replace("\"", "\"\"") + "\""
                        buildString {
                            append("Reminder,Triggered,Outcome,Outcome time,Note\n")
                            ReminderLog.getAll(context).forEach { e ->
                                append(esc(e.title)).append(',')
                                append(fmt.format(Date(e.triggeredAtMillis))).append(',')
                                append(esc(ReminderLog.outcomeLabel(e.outcome))).append(',')
                                append(e.outcomeAtMillis?.let { fmt.format(Date(it)) } ?: "").append(',')
                                append(esc(e.note)).append('\n')
                            }
                            RuleLog.getAll(context).filter { it.result != RuleLog.NOT_MATCHED }.forEach { r ->
                                append(esc("[Rule] " + r.ruleName + ": " + r.notificationTitle)).append(',')
                                append(fmt.format(Date(r.timeMillis))).append(',')
                                append(esc(RuleLog.resultLabel(r.result))).append(',')
                                append("").append(',')
                                append(esc(r.detail + " " + r.sourceInfo)).append('\n')
                            }
                        }
                    }
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(csv.toByteArray(Charsets.UTF_8))
                        } ?: error("Unable to open output stream")
                    }
                    Toast.makeText(context, "Log exported", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(context, "Log export failed: ${e.localizedMessage ?: "error"}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // Fallback only: Google's full-screen speech window, used if in-app recognition is unavailable.
    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        scheduleVoiceRestore(4_000L)
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
        if (!spoken.isNullOrBlank()) saveSpokenReminder(spoken)
    }

    // In-app voice input shown as a bottom panel instead of Google's full-screen window.
    var showVoiceSheet by remember { mutableStateOf(false) }
    var voiceStatus by remember { mutableStateOf("Listening…") }
    var voicePartialText by remember { mutableStateOf("") }
    var voiceFailed by remember { mutableStateOf(false) }
    var voiceText by remember { mutableStateOf("") }
    var voiceBaseText by remember { mutableStateOf("") }
    var voiceListening by remember { mutableStateOf(false) }
    val recognizerHolder = remember { arrayOfNulls<android.speech.SpeechRecognizer>(1) }

    fun destroyRecognizer() {
        val rec = recognizerHolder[0]
        recognizerHolder[0] = null
        try { rec?.cancel() } catch (_: Exception) { }
        try { rec?.destroy() } catch (_: Exception) { }
    }

    fun closeVoiceSheet() {
        destroyRecognizer()
        showVoiceSheet = false
        scheduleVoiceRestore(4_000L)
    }

    fun beginListening(append: Boolean = false) {
        destroyRecognizer()
        voiceFailed = false
        voicePartialText = ""
        if (!append) voiceText = ""
        voiceBaseText = voiceText.trim()
        voiceStatus = "Listening…"
        voiceListening = true
        showVoiceSheet = true
        voiceRestoreToken[0] = voiceRestoreToken[0] + 1
        muteVoiceBeep()

        val rec = android.speech.SpeechRecognizer.createSpeechRecognizer(context)
        recognizerHolder[0] = rec
        fun combined(piece: String): String =
            if (voiceBaseText.isEmpty()) piece else (voiceBaseText + " " + piece).trim()
        rec.setRecognitionListener(object : android.speech.RecognitionListener {
            override fun onReadyForSpeech(params: android.os.Bundle?) {
                voiceStatus = "Listening… speak now"
            }
            override fun onBeginningOfSpeech() {
                voiceStatus = "Listening…"
            }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                voiceStatus = "Processing…"
            }
            override fun onError(error: Int) {
                if (recognizerHolder[0] !== rec) return
                voiceListening = false
                voiceFailed = voiceText.isBlank()
                voiceStatus = when (error) {
                    android.speech.SpeechRecognizer.ERROR_NO_MATCH,
                    android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                        if (voiceText.isBlank()) "Didn't catch that. Tap the mic to try again." else "Edit if needed, then tap Save, or tap the mic to add more."
                    android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is needed."
                    android.speech.SpeechRecognizer.ERROR_NETWORK,
                    android.speech.SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network problem. You can still type, then tap Save."
                    android.speech.SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech service is busy. Try again."
                    else -> "Voice input stopped. Tap the mic to try again."
                }
            }
            override fun onResults(results: android.os.Bundle?) {
                if (recognizerHolder[0] !== rec) return
                val spoken = results
                    ?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim()
                voiceListening = false
                if (!spoken.isNullOrBlank()) voiceText = combined(spoken)
                voicePartialText = ""
                voiceStatus = if (voiceText.isBlank()) "Didn't catch that. Tap the mic to try again."
                else "Edit if needed, then tap Save, or tap the mic to add more."
                voiceFailed = voiceText.isBlank()
            }
            override fun onPartialResults(partialResults: android.os.Bundle?) {
                if (recognizerHolder[0] !== rec) return
                val partial = partialResults
                    ?.getStringArrayList(android.speech.SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim()
                if (!partial.isNullOrBlank()) voiceText = combined(partial)
            }
            override fun onEvent(eventType: Int, params: android.os.Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            // Wait longer for pauses so it does not cut you off mid-sentence.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 4000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 3000L)
        }
        try {
            rec.startListening(intent)
        } catch (_: Exception) {
            voiceListening = false
            voiceFailed = true
            voiceStatus = "Could not start voice input. You can type instead."
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            destroyRecognizer()
            restoreVoiceBeep()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            beginListening()
        } else {
            Toast.makeText(context, "Microphone permission is needed for voice input", Toast.LENGTH_LONG).show()
        }
    }

    fun startGoogleVoiceInput() {
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your reminder (e.g., Check jobs every 10 minutes)")
            }
            muteVoiceBeep()
            voiceLauncher.launch(intent)
            scheduleVoiceRestore(45_000L)
        } catch (_: Exception) {
            restoreVoiceBeep()
            Toast.makeText(context, "Speech recognition not available on this device", Toast.LENGTH_SHORT).show()
        }
    }

    fun startVoiceInput() {
        if (!android.speech.SpeechRecognizer.isRecognitionAvailable(context)) {
            startGoogleVoiceInput()
            return
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            beginListening()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(widgetAction) {
        if (widgetAction == ReminderWidgetProvider.ACTION_VOICE_ADD) {
            currentScreen = AppScreen.HOME
            showCompleted = false
            showRecycle = false
            onConsumeWidgetAction()
            startVoiceInput()
        }
    }

    var importOverlayHidden by remember { mutableStateOf(false) }
    val importState by ImportCoordinator.state.collectAsState()

    // Shows the review list for a finished import, flagging reminders that already exist.
    fun openImportReview(list: List<ImportCandidate>) {
        importedCandidates = list
        val existingKeys = (activeReminders + completedReminders)
            .map { r -> importKey(converters, r.title, r.triggerTimeMillis, r.repeatRuleJson) }
            .toSet()
        val seenKeys = mutableSetOf<String>()
        val duplicateIdx = mutableSetOf<Int>()
        list.forEachIndexed { i, c ->
            val key = importKey(converters, c.title, c.triggerTimeMillis, converters.repeatRuleToJson(c.repeatRule))
            if (key in existingKeys || !seenKeys.add(key)) duplicateIdx.add(i)
        }
        importDuplicateIndices = duplicateIdx
        selectedImportIndices = list.indices.toSet() - duplicateIdx
        showImportDialog = true
    }

    val screenshotImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            importOverlayHidden = false
            ImportCoordinator.running("Preparing your screenshots…")
            scope.launch {
                // Copy the images into the app first, so the import can keep going after the picker closes
                // and while the app is in the background.
                val paths = withContext(Dispatchers.IO) {
                    val dir = java.io.File(context.cacheDir, "import").apply {
                        mkdirs()
                        listFiles()?.forEach { it.delete() }
                    }
                    uris.mapIndexedNotNull { i, u ->
                        try {
                            val file = java.io.File(dir, "shot_${System.currentTimeMillis()}_$i")
                            val input = context.contentResolver.openInputStream(u) ?: return@mapIndexedNotNull null
                            input.use { stream -> file.outputStream().use { out -> stream.copyTo(out) } }
                            file.absolutePath
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
                if (paths.isEmpty()) {
                    ImportCoordinator.fail(context, "Could not read the selected images")
                } else if (!ScreenshotImportService.start(context, paths)) {
                    ImportCoordinator.fail(context, "Android would not start the import. Try again with the app open.")
                }
            }
        }
    }

    LaunchedEffect(Unit) { ImportCoordinator.restoreIfPending(context) }
    LaunchedEffect(importState) {
        when (val st = importState) {
            is ImportCoordinator.State.Ready -> {
                val (list, note) = ImportCoordinator.consume(context)
                if (note != null) Toast.makeText(context, note, Toast.LENGTH_LONG).show()
                if (list.isNotEmpty()) openImportReview(list)
            }
            is ImportCoordinator.State.Failed -> {
                Toast.makeText(context, st.message, Toast.LENGTH_LONG).show()
                ImportCoordinator.reset(context)
            }
            else -> Unit
        }
    }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    val (root, totalCount) = AutoBackup.buildBackupJson(context)
                    val rulesCount = root.optJSONArray("notificationRules")?.length() ?: 0
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(root.toString(2).toByteArray(Charsets.UTF_8))
                        } ?: error("Unable to open output stream")
                    }
                    Toast.makeText(
                        context,
                        "Exported $totalCount reminders, $rulesCount rules, and settings",
                        Toast.LENGTH_SHORT
                    ).show()
                } catch (e: Exception) {
                    Toast.makeText(context, "Backup export failed: ${e.localizedMessage ?: "error"}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                try {
                    val raw = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                    }
                    val root = JSONObject(raw)
                    val arr = root.optJSONArray("reminders") ?: JSONArray()
                    val rulesArr = root.optJSONArray("notificationRules") ?: JSONArray()
                    val prefsObj = root.optJSONObject("preferences") ?: root.optJSONObject("settings")
                    val now = System.currentTimeMillis()
                    var restoredCount = 0
                    var skippedCount = 0
                    var restoredRulesCount = 0
                    var skippedRulesCount = 0
                    var restoredPrefs = false
                    // Everything already in the app (including completed and recycled) counts as existing.
                    val knownReminderKeys = (activeReminders + completedReminders + deletedReminders)
                        .map { configKey(it) }
                        .toMutableSet()

                    withContext(Dispatchers.IO) {
                        if (prefsObj != null) {
                            AlertPreferences.fromJson(context, prefsObj)
                            restoredPrefs = true
                            root.optJSONObject("aiImport")?.let { aiObj ->
                                val aiPrefs = context.applicationContext
                                    .getSharedPreferences("myreminder_ai_import", android.content.Context.MODE_PRIVATE)
                                    .edit()
                                if (aiObj.has("enabled")) {
                                    aiPrefs.putBoolean("enabled", aiObj.optBoolean("enabled", false))
                                }
                                if (aiObj.has("gemini_api_key")) {
                                    aiPrefs.putString("gemini_api_key", aiObj.optString("gemini_api_key", ""))
                                }
                                if (aiObj.has("gemini_model")) {
                                    aiPrefs.putString("gemini_model", aiObj.optString("gemini_model", AiImport.MODEL_NEWEST))
                                }
                                aiPrefs.commit()
                            }
                            root.optJSONObject("autoBackup")?.let { abObj ->
                                if (abObj.has("freq_days")) {
                                    AutoBackup.setFrequencyDays(context, abObj.optInt("freq_days", 0))
                                }
                                if (abObj.has("tree_uri") && !abObj.isNull("tree_uri")) {
                                    val uriStr = abObj.optString("tree_uri", "")
                                    if (uriStr.isNotBlank()) {
                                        AutoBackup.setTreeUri(context, android.net.Uri.parse(uriStr))
                                    }
                                }
                            }
                            RuleLog.importJsonArray(context, root.optJSONArray("ruleLogs"))
                            ReminderLog.importJsonArray(context, root.optJSONArray("reminderLogs"))
                        }

                        for (i in 0 until arr.length()) {
                            val obj = arr.getJSONObject(i)
                            val trigger = if (obj.isNull("triggerTimeMillis")) null else obj.getLong("triggerTimeMillis")
                            val completedAt = if (obj.isNull("completedAtMillis")) null else obj.getLong("completedAtMillis")
                            val deletedAt = if (obj.isNull("deletedAtMillis")) null else obj.getLong("deletedAtMillis")
                            val entity = ReminderEntity(
                                title = obj.optString("title", ""),
                                checklistJson = obj.optString("checklistJson", "[]"),
                                triggerTimeMillis = trigger,
                                isAllDay = obj.optBoolean("isAllDay", false),
                                repeatRuleJson = obj.optString("repeatRuleJson", "{}"),
                                placeName = if (obj.isNull("placeName")) null else obj.optString("placeName"),
                                categoryId = obj.optLong("categoryId", 1L),
                                alertStrength = obj.optString("alertStrength", AlertPreferences.getDefaultAlertStrength(context).name),
                                bypassDnd = obj.optBoolean("bypassDnd", false),
                                alertLeadsCsv = when {
                                    obj.has("alertLeadsCsv") && !obj.isNull("alertLeadsCsv") -> obj.optString("alertLeadsCsv")
                                    obj.has("alertLeadMinutes") && !obj.isNull("alertLeadMinutes") ->
                                        LeadTime.format(listOf(obj.optInt("alertLeadMinutes")))
                                    else -> null
                                },
                                isStarred = obj.optBoolean("isStarred", false),
                                isCompleted = obj.optBoolean("isCompleted", false),
                                completedAtMillis = completedAt,
                                isDeleted = obj.optBoolean("isDeleted", false),
                                deletedAtMillis = deletedAt,
                                createdAtMillis = now,
                                lastModifiedMillis = now
                            )
                            if (!knownReminderKeys.add(configKey(entity))) {
                                skippedCount++
                                continue
                            }
                            val newId = dao.insertReminder(entity)
                            val saved = entity.copy(id = newId)
                            if (!saved.isCompleted && !saved.isDeleted && saved.triggerTimeMillis != null && saved.triggerTimeMillis > now) {
                                AlarmScheduler.scheduleReminder(context, saved)
                            }
                            restoredCount++
                        }

                        if (rulesArr.length() > 0) {
                            val existingRules = NotificationRuleStore.load(context)
                            val existingById = existingRules.associateBy { it.id }.toMutableMap()
                            // A rule's content without its id; identical rules are never added twice.
                            fun ruleContentKey(rule: NotificationRule): String =
                                notificationRuleToJson(rule.copy(id = "")).toString()
                            val knownRuleContent = existingById.values.map { ruleContentKey(it) }.toMutableSet()
                            for (i in 0 until rulesArr.length()) {
                                val ruleObj = rulesArr.optJSONObject(i) ?: continue
                                val parsedRule = notificationRuleFromJson(ruleObj)
                                val contentKey = ruleContentKey(parsedRule)
                                if (existingById.containsKey(parsedRule.id)) {
                                    // Same rule id already here: update it in place instead of adding a copy.
                                    if (ruleContentKey(existingById.getValue(parsedRule.id)) == contentKey) {
                                        skippedRulesCount++
                                    } else {
                                        existingById[parsedRule.id] = parsedRule
                                        knownRuleContent.add(contentKey)
                                        restoredRulesCount++
                                    }
                                } else if (!knownRuleContent.add(contentKey)) {
                                    skippedRulesCount++
                                } else {
                                    existingById[parsedRule.id] = parsedRule
                                    restoredRulesCount++
                                }
                            }
                            NotificationRuleStore.save(context, existingById.values.toList())
                        }
                    }

                    syncSettingsUiFromPrefs()
                    aiImportOn = AiImport.isSwitchedOn(context)
                    aiApiKey = AiImport.apiKey(context)
                    aiModel = AiImport.model(context)
                    backupSettingsRefresh++
                    AlarmScheduler.ensureChannels(context)
                    ReminderWidgetProvider.notifyAllWidgets(context)

                    val parts = mutableListOf<String>()
                    parts.add("$restoredCount reminders")
                    if (restoredRulesCount > 0) parts.add("$restoredRulesCount rules")
                    if (restoredPrefs) parts.add("settings")
                    val skippedText = if (skippedCount + skippedRulesCount > 0) {
                        " (${skippedCount + skippedRulesCount} already existed, skipped)"
                    } else ""
                    Toast.makeText(context, "Restored ${parts.joinToString(", ")}$skippedText", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    Toast.makeText(context, "Backup restore failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val ringtonePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val pickedUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        }
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            AlertPreferences.setRingtoneUri(context, pickedUri)
            AlarmScheduler.ensureChannels(context)
            ringtoneTitle = AlertPreferences.getRingtoneTitle(context)
        }
    }

    fun openNewEditor(
        initialText: String,
        openChecklist: Boolean,
        openTime: Boolean,
        openPlace: Boolean,
        imageUri: String?,
        catId: Long
    ) {
        editingReminderId = null
        // A date, time or repeat in the text (typed or pasted) is picked up automatically.
        val smart = if (initialText.isNotBlank()) SmartParser.parse(initialText) else null
        draftTitle = if (smart?.triggerMillis != null) smart.title else initialText
        draftChecklist = if (openChecklist) listOf(ChecklistItem(text = "", isChecked = false)) else emptyList()
        draftTriggerMillis = smart?.triggerMillis ?: if (openTime) System.currentTimeMillis() + 3600_000L else null
        draftIsAllDay = false
        draftRepeatRule = smart?.repeatRule ?: RepeatRule()
        draftPlaceName = if (openPlace) "" else null
        draftImageUri = imageUri
        draftCategoryId = catId
        draftAlertStrength = AlertPreferences.getDefaultAlertStrength(context)
        draftBypassDnd = false
        draftLeads = null
        draftIsStarred = false
        currentScreen = AppScreen.EDIT
    }

    fun openEditorForExisting(reminder: ReminderEntity) {
        editingReminderId = reminder.id
        draftTitle = reminder.title
        draftChecklist = converters.jsonToChecklist(reminder.checklistJson)
        draftTriggerMillis = reminder.triggerTimeMillis
        draftIsAllDay = reminder.isAllDay
        draftRepeatRule = converters.jsonToRepeatRule(reminder.repeatRuleJson)
        draftPlaceName = reminder.placeName
        draftImageUri = reminder.imageUri
        draftCategoryId = reminder.categoryId
        draftAlertStrength = alertStrengthFromString(reminder.alertStrength)
        draftBypassDnd = reminder.bypassDnd
        draftLeads = LeadTime.parse(reminder.alertLeadsCsv)
        draftIsStarred = reminder.isStarred
        currentScreen = AppScreen.EDIT
    }

    fun toggleCompletion(reminder: ReminderEntity, onFinished: () -> Unit = {}) {
        scope.launch {
            val now = System.currentTimeMillis()
            val trigger = reminder.triggerTimeMillis
            val rule = converters.jsonToRepeatRule(reminder.repeatRuleJson)

            // A finished shopping list goes straight to the Recycle Bin.
            val isShopList = reminder.checklistJson.isNotBlank() &&
                categories.any { it.id == reminder.categoryId && it.name.equals("Shopping", ignoreCase = true) }
            if (!reminder.isCompleted && isShopList) {
                withContext(Dispatchers.IO) {
                    dao.updateReminder(reminder.copy(isDeleted = true, deletedAtMillis = now, lastModifiedMillis = now))
                }
                AlarmScheduler.cancelReminder(context, reminder.id)
                ReminderWidgetProvider.notifyAllWidgets(context)
                onFinished()
                return@launch
            }

            if (!reminder.isCompleted && trigger != null && rule.enabled && rule.unit != RepeatUnit.NONE) {
                val isCounted = rule.durationType == RepeatDurationType.COUNT
                val remaining = if (isCounted) rule.durationCount - 1 else Int.MAX_VALUE
                val next: Long? = if (remaining > 0) {
                    Recurrence.nextOccurrence(rule, trigger, maxOf(trigger, now))
                } else null

                if (next != null) {
                    val nextRule = if (isCounted) rule.copy(durationCount = remaining) else rule
                    val history = reminder.copy(
                        id = 0L,
                        repeatRuleJson = converters.repeatRuleToJson(RepeatRule()),
                        isCompleted = true,
                        completedAtMillis = now,
                        createdAtMillis = now,
                        lastModifiedMillis = now
                    )
                    val advanced = reminder.copy(
                        triggerTimeMillis = next,
                        repeatRuleJson = converters.repeatRuleToJson(nextRule),
                        isCompleted = false,
                        completedAtMillis = null,
                        lastModifiedMillis = now
                    )
                    withContext(Dispatchers.IO) {
                        dao.insertReminder(history)
                        dao.updateReminder(advanced)
                    }
                    AlarmScheduler.cancelReminder(context, reminder.id)
                    try {
                        (context.getSystemService(android.content.Context.NOTIFICATION_SERVICE)
                            as android.app.NotificationManager).cancel(reminder.id.toInt())
                    } catch (_: Exception) {
                    }
                    AlarmScheduler.scheduleReminder(context, advanced)
                    ReminderLog.markResolved(context, reminder.id, ReminderLog.COMPLETED)
                    ReminderWidgetProvider.notifyAllWidgets(context)
                    val fmt = SimpleDateFormat("EEE, MMM d, h:mm a", Locale.getDefault())
                    Toast.makeText(context, "Done. Next: ${fmt.format(Date(next))}", Toast.LENGTH_SHORT).show()
                    onFinished()
                    return@launch
                }
            }

            val newDone = !reminder.isCompleted
            val updated = reminder.copy(
                isCompleted = newDone,
                completedAtMillis = if (newDone) now else null,
                lastModifiedMillis = now
            )
            withContext(Dispatchers.IO) { dao.updateReminder(updated) }
            if (newDone) {
                ReminderLog.markResolved(context, updated.id, ReminderLog.COMPLETED)
                AlarmScheduler.cancelReminder(context, updated.id)
            } else if (updated.triggerTimeMillis != null && updated.triggerTimeMillis > now) {
                AlarmScheduler.scheduleReminder(context, updated)
            }
            ReminderWidgetProvider.notifyAllWidgets(context)
            onFinished()
        }
    }

    when (currentScreen) {
        AppScreen.HOME -> {
            androidx.compose.runtime.key(homeRefreshKey) {
            HomeScreen(
                activeReminders = activeReminders,
                completedReminders = completedReminders,
                deletedReminders = deletedReminders,
                categories = categories,
                selectedCategoryId = selectedCategoryId,
                listState = homeListState,
                showCompleted = showCompleted,
                showRecycle = showRecycle,
                converters = converters,
                isImporting = importState is ImportCoordinator.State.Running,
                focusQuickAddTrigger = focusQuickAddTrigger,
                swipeDeleteFraction = swipeDeletePercent / 100f,
                onSelectCategory = { catId, completed, recycle ->
                    selectedCategoryId = catId
                    showCompleted = completed
                    showRecycle = recycle
                },
                onRenameCategory = { cat, newName ->
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            dao.updateCategory(cat.copy(name = newName.trim()))
                        }
                    }
                },
                onDeleteCategory = { cat ->
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            // Keep the reminders: move them to the default category first.
                            dao.moveRemindersToCategory(cat.id, 1L)
                            dao.deleteCategoryById(cat.id)
                        }
                        if (selectedCategoryId == cat.id) selectedCategoryId = null
                        if (defaultCategoryId == cat.id) {
                            defaultCategoryId = null
                            AlertPreferences.setDefaultCategoryId(context, null)
                        }
                        ReminderWidgetProvider.notifyAllWidgets(context)
                        Toast.makeText(context, "Category deleted. Reminders moved to My reminders", Toast.LENGTH_SHORT).show()
                    }
                },
                onAddCategory = { name ->
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            dao.insertCategory(
                                CategoryEntity(
                                    name = name.trim(),
                                    colorHex = 0xFF2979FF,
                                    iconType = "BELL"
                                )
                            )
                        }
                    }
                },
                onToggleComplete = { reminder -> toggleCompletion(reminder) },
                onOpenDetail = { reminder ->
                    viewingReminderId = reminder.id
                    currentScreen = AppScreen.DETAIL
                },
                onMoveToRecycle = { reminder ->
                    scope.launch {
                        val now = System.currentTimeMillis()
                        val recycled = reminder.copy(
                            isDeleted = true,
                            deletedAtMillis = now,
                            lastModifiedMillis = now
                        )
                        withContext(Dispatchers.IO) { dao.updateReminder(recycled) }
                        AlarmScheduler.cancelReminder(context, recycled.id)
                        ReminderWidgetProvider.notifyAllWidgets(context)
                        Toast.makeText(context, "Moved to Recycle", Toast.LENGTH_SHORT).show()
                    }
                },
                onRestoreDeleted = { reminder ->
                    scope.launch {
                        val now = System.currentTimeMillis()
                        val restored = reminder.copy(
                            isDeleted = false,
                            deletedAtMillis = null,
                            lastModifiedMillis = now
                        )
                        withContext(Dispatchers.IO) { dao.updateReminder(restored) }
                        if (!restored.isCompleted && restored.triggerTimeMillis != null && restored.triggerTimeMillis > now) {
                            AlarmScheduler.scheduleReminder(context, restored)
                        }
                        ReminderWidgetProvider.notifyAllWidgets(context)
                        Toast.makeText(context, "Restored reminder", Toast.LENGTH_SHORT).show()
                    }
                },
                onDeleteForever = { reminder ->
                    scope.launch {
                        AlarmScheduler.cancelReminder(context, reminder.id)
                        withContext(Dispatchers.IO) { dao.deleteReminder(reminder) }
                        ReminderWidgetProvider.notifyAllWidgets(context)
                    }
                },
                onDeleteAllCompletedClick = { showDeleteCompletedConfirm = true },
                onEmptyRecycleBinClick = {
                    showEmptyRecycleConfirm = true
                },
                onQuickSave = { text, catId, leadsCsv ->
                    scope.launch {
                        try {
                            val cleanText = text.trim()
                            if (cleanText.isBlank()) {
                                Toast.makeText(context, "Enter a reminder first", Toast.LENGTH_SHORT).show()
                                return@launch
                            }
                            val now = System.currentTimeMillis()
                            val parsed = SmartParser.parse(cleanText)
                            val detectedAddr = SmartParser.extractAddress(cleanText)
                            val noteItems = listOfNotNull(detectedAddr?.let { "Address: $it" })
                            val entity = ReminderEntity(
                                title = parsed.title.ifBlank { cleanText },
                                triggerTimeMillis = parsed.triggerMillis,
                                repeatRuleJson = converters.repeatRuleToJson(parsed.repeatRule),
                                placeName = detectedAddr,
                                checklistJson = if (noteItems.isEmpty()) "[]"
                                else converters.checklistToJson(noteItems.map { ChecklistItem(text = it) }),
                                categoryId = catId,
                                alertStrength = AlertPreferences.getDefaultAlertStrength(context).name,
                                alertLeadsCsv = leadsCsv,
                                createdAtMillis = now,
                                lastModifiedMillis = now
                            )
                            val newId = withContext(Dispatchers.IO) { dao.insertReminder(entity) }
                            if (newId <= 0L) error("The database did not return a reminder ID.")
                            val saved = entity.copy(id = newId)
                            if (saved.triggerTimeMillis != null) {
                                AlarmScheduler.scheduleReminder(context, saved)
                            }
                            ReminderWidgetProvider.notifyAllWidgets(context)
                            Toast.makeText(context, "Saved: ${saved.title}", Toast.LENGTH_SHORT).show()
                        } catch (e: Exception) {
                            Toast.makeText(context, "Could not save reminder: ${e.localizedMessage ?: "database error"}", Toast.LENGTH_LONG).show()
                        }
                    }
                },
                onExpandToFullEditor = { text, openChecklist, openTime, openPlace, imgUri, catId ->
                    openNewEditor(text, openChecklist, openTime, openPlace, imgUri, catId)
                },
                onVoiceInputClick = { startVoiceInput() },
                onImportScreenshotsClick = {
                    screenshotImportLauncher.launch("image/*")
                },
                onExportBackupClick = {
                    val dateStamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.getDefault()).format(Date())
                    exportBackupLauncher.launch("myreminder_backup_$dateStamp.json")
                },
                onRestoreBackupClick = {
                    restoreBackupLauncher.launch(arrayOf("application/json", "*/*"))
                },
                onSoundVibrationSettingsClick = {
                    syncSettingsUiFromPrefs()
                    settingsPage = null
                    showSettingsDialog = true
                },
                onHelpClick = {
                    showHelpDialog = true
                },
                onHealthCheckClick = { showHealthDialog = true },
                onRuleActivityClick = { showRuleActivityDialog = true },
                onAboutClick = {
                    showAboutDialog = true
                }
            )
            }
        }

        AppScreen.EDIT -> {
            CreateEditScreen(
                isEditing = editingReminderId != null,
                title = draftTitle,
                onTitleChange = { draftTitle = it },
                checklist = draftChecklist,
                onChecklistChange = { draftChecklist = it },
                triggerMillis = draftTriggerMillis,
                onTriggerMillisChange = { draftTriggerMillis = it },
                isAllDay = draftIsAllDay,
                onIsAllDayChange = { draftIsAllDay = it },
                repeatRule = draftRepeatRule,
                onOpenRepeatScreen = { currentScreen = AppScreen.REPEAT },
                placeName = draftPlaceName ?: "",
                onPlaceNameChange = { draftPlaceName = it },
                imageUri = draftImageUri,
                onImageUriChange = { draftImageUri = it },
                categories = categories,
                selectedCategoryId = draftCategoryId,
                onCategorySelect = { draftCategoryId = it },
                alertStrength = draftAlertStrength,
                onAlertStrengthChange = { draftAlertStrength = it },
                bypassDnd = draftBypassDnd,
                onBypassDndChange = { draftBypassDnd = it },
                alertLeads = draftLeads,
                defaultLeads = AlertPreferences.getDefaultLeads(context),
                onAlertLeadsChange = { draftLeads = it },
                isStarred = draftIsStarred,
                onToggleStar = { draftIsStarred = !draftIsStarred },
                onCancel = {
                    currentScreen = if (viewingReminderId != null && editingReminderId == viewingReminderId) {
                        AppScreen.DETAIL
                    } else {
                        AppScreen.HOME
                    }
                },
                onSave = {
                    scope.launch {
                        val now = System.currentTimeMillis()
                        val finalTrigger = if (draftIsAllDay && draftTriggerMillis != null) {
                            AlertPreferences.applyAllDayTime(context, draftTriggerMillis!!)
                        } else {
                            draftTriggerMillis
                        }
                        val existing = editingReminderId?.let { id ->
                            (activeReminders + completedReminders + deletedReminders).firstOrNull { it.id == id }
                        }
                        val entity = ReminderEntity(
                            id = existing?.id ?: 0L,
                            title = draftTitle.trim(),
                            checklistJson = converters.checklistToJson(draftChecklist.filter { it.text.isNotBlank() }),
                            triggerTimeMillis = finalTrigger,
                            isAllDay = draftIsAllDay,
                            repeatRuleJson = converters.repeatRuleToJson(if (finalTrigger != null) draftRepeatRule else RepeatRule()),
                            placeName = draftPlaceName?.trim()?.takeIf { it.isNotEmpty() },
                            imageUri = draftImageUri,
                            categoryId = draftCategoryId,
                            alertStrength = draftAlertStrength.name,
                            bypassDnd = draftBypassDnd,
                            isStarred = draftIsStarred,
                            isCompleted = existing?.isCompleted ?: false,
                            completedAtMillis = existing?.completedAtMillis,
                            isDeleted = false,
                            deletedAtMillis = null,
                            createdAtMillis = existing?.createdAtMillis ?: now,
                            lastModifiedMillis = now,
                            alertLeadsCsv = draftLeads?.let { LeadTime.format(it) }
                        )
                        val savedId = withContext(Dispatchers.IO) {
                            if (entity.id == 0L) dao.insertReminder(entity)
                            else {
                                dao.updateReminder(entity)
                                entity.id
                            }
                        }
                        val saved = entity.copy(id = savedId)
                        // A changed time replaces any pending snooze.
                        if (existing != null && existing.triggerTimeMillis != saved.triggerTimeMillis) {
                            AlarmScheduler.cancelSnoozedNotification(context, saved.id)
                        }
                        if (!saved.isCompleted && saved.triggerTimeMillis != null) {
                            AlarmScheduler.scheduleReminder(context, saved)
                        } else {
                            AlarmScheduler.cancelReminder(context, saved.id)
                        }
                        ReminderWidgetProvider.notifyAllWidgets(context)
                        currentScreen = AppScreen.HOME
                    }
                }
            )
        }

        AppScreen.REPEAT -> {
            RepeatScreen(
                initialRule = draftRepeatRule,
                baseTriggerMillis = draftTriggerMillis ?: System.currentTimeMillis(),
                onBack = { currentScreen = AppScreen.EDIT },
                onDone = { updatedRule ->
                    draftRepeatRule = updatedRule
                    currentScreen = AppScreen.EDIT
                }
            )
        }

        AppScreen.DETAIL -> {
            val reminder = (activeReminders + completedReminders + deletedReminders)
                .firstOrNull { it.id == viewingReminderId }

            if (reminder == null) {
                LaunchedEffect(Unit) { currentScreen = AppScreen.HOME }
            } else {
                val category = categories.firstOrNull { it.id == reminder.categoryId }
                Box(modifier = Modifier.fillMaxSize()) {
                                    DetailScreen(
                    reminder = reminder,
                    category = category,
                    converters = converters,
                    onBack = { currentScreen = AppScreen.HOME },
                    onEdit = { openEditorForExisting(reminder) },
                    onToggleComplete = { toggleCompletion(reminder) { currentScreen = AppScreen.HOME } },
                    onToggleChecklistItem = { itemId ->
                        scope.launch {
                            val list = converters.jsonToChecklist(reminder.checklistJson)
                            val updatedList = list.map { item ->
                                if (item.id == itemId) item.copy(isChecked = !item.isChecked) else item
                            }
                            val updated = reminder.copy(
                                checklistJson = converters.checklistToJson(updatedList),
                                lastModifiedMillis = System.currentTimeMillis()
                            )
                            withContext(Dispatchers.IO) { dao.updateReminder(updated) }
                            ReminderWidgetProvider.notifyAllWidgets(context)
                        }
                    },
                    onRescheduleMillis = { newMillis ->
                        scope.launch {
                            val now = System.currentTimeMillis()
                            val updated = reminder.copy(
                                triggerTimeMillis = newMillis,
                                isAllDay = false,
                                isCompleted = false,
                                completedAtMillis = null,
                                lastModifiedMillis = now
                            )
                            withContext(Dispatchers.IO) { dao.updateReminder(updated) }
                            AlarmScheduler.scheduleReminder(context, updated)
                            // A new time replaces any active snooze.
                            AlarmScheduler.cancelSnoozedNotification(context, updated.id)
                            context.sendBroadcast(Intent(AlarmScheduler.ACTION_SNOOZE_STATE_CHANGED).setPackage(context.packageName))
                            ReminderWidgetProvider.notifyAllWidgets(context)
                            val fmt = SimpleDateFormat("EEE, MMM d, h:mm a", Locale.getDefault())
                            Toast.makeText(context, "Rescheduled to ${fmt.format(Date(newMillis))}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onDelete = {
                        scope.launch {
                            val now = System.currentTimeMillis()
                            val recycled = reminder.copy(
                                isDeleted = true,
                                deletedAtMillis = now,
                                lastModifiedMillis = now
                            )
                            withContext(Dispatchers.IO) { dao.updateReminder(recycled) }
                            AlarmScheduler.cancelReminder(context, recycled.id)
                            ReminderWidgetProvider.notifyAllWidgets(context)
                            Toast.makeText(context, "Moved to Recycle", Toast.LENGTH_SHORT).show()
                            currentScreen = AppScreen.HOME
                        }
                    },
                    onShare = {
                        shareReminder(context, reminder, category?.name, converters)
                    }
                )
                }
            }
        }
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            containerColor = CardWhite,
            title = { Text("Import ${importedCandidates.size} detected reminders", color = TextPrimary) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    itemsIndexed(importedCandidates) { idx, item ->
                        val checked = selectedImportIndices.contains(idx)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedImportIndices = if (checked) {
                                        selectedImportIndices - idx
                                    } else {
                                        selectedImportIndices + idx
                                    }
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    selectedImportIndices = if (isChecked) {
                                        selectedImportIndices + idx
                                    } else {
                                        selectedImportIndices - idx
                                    }
                                }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(item.title, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                                if (idx in importDuplicateIndices) {
                                    Text("Already exists - not selected", fontSize = 12.sp, color = PastTimeOrange)
                                }
                                item.placeName?.let { place ->
                                    Text("At: $place", fontSize = 12.sp, color = TextSecondary)
                                }
                                if (item.repeatRule.enabled) {
                                    Text(
                                        item.repeatRule.getSummaryText(item.triggerTimeMillis),
                                        fontSize = 12.sp,
                                        color = TextSecondary
                                    )
                                }
                                item.triggerTimeMillis?.let { millis ->
                                    val fmt = SimpleDateFormat("EEE, MMM d, yyyy, h:mm a", Locale.getDefault())
                                    Text(fmt.format(Date(millis)), fontSize = 12.sp, color = AccentBlue)
                                }
                                if (item.repeatRule.unit != RepeatUnit.NONE) {
                                    Text(
                                        item.repeatRule.getSummaryText(item.triggerTimeMillis ?: System.currentTimeMillis()),
                                        fontSize = 12.sp,
                                        color = TextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (selectedImportIndices.size >= 2) {
                        TextButton(
                            onClick = {
                                val chosen = selectedImportIndices.sorted().mapNotNull { importedCandidates.getOrNull(it) }
                                if (chosen.size >= 2) {
                                    val primary = chosen.first()
                                    val combinedTitle = chosen.map { it.title.trim() }.filter { it.isNotEmpty() }.distinct().joinToString(" - ")
                                    val combinedTrigger = chosen.firstNotNullOfOrNull { it.triggerTimeMillis }
                                    val combinedRepeat = chosen.firstNotNullOfOrNull { it.repeatRule.takeIf { r -> r.enabled } } ?: primary.repeatRule
                                    val combinedPlace = chosen.firstNotNullOfOrNull { it.placeName?.takeIf { p -> p.isNotBlank() } }
                                    val combinedNotes = (chosen.flatMap { it.notes } + chosen.mapNotNull { c ->
                                        c.placeName?.takeIf { p -> p.isNotBlank() && p != combinedPlace }?.let { "Venue: $it" }
                                    }).distinct()
                                    val merged = ImportCandidate(
                                        title = combinedTitle,
                                        triggerTimeMillis = combinedTrigger,
                                        repeatRule = combinedRepeat,
                                        placeName = combinedPlace,
                                        notes = combinedNotes
                                    )
                                    val remaining = importedCandidates.filterIndexed { idx, _ -> idx !in selectedImportIndices } + merged
                                    importedCandidates = remaining
                                    selectedImportIndices = setOf(remaining.lastIndex)
                                }
                            }
                        ) {
                            Text("Combine (${selectedImportIndices.size})", color = AccentBlue, fontWeight = FontWeight.Medium)
                        }
                    }
                    TextButton(
                        enabled = selectedImportIndices.isNotEmpty(),
                        onClick = {
                            val chosen = selectedImportIndices.sorted().mapNotNull { importedCandidates.getOrNull(it) }
                            showImportDialog = false
                            scope.launch {
                                val now = System.currentTimeMillis()
                                var added = 0
                                var skippedDuplicates = 0
                                val knownKeys = (activeReminders + completedReminders)
                                    .map { r -> importKey(converters, r.title, r.triggerTimeMillis, r.repeatRuleJson) }
                                    .toMutableSet()
                                withContext(Dispatchers.IO) {
                                    chosen.forEach { item ->
                                        val itemKey = importKey(converters, item.title, item.triggerTimeMillis, converters.repeatRuleToJson(item.repeatRule))
                                        if (!knownKeys.add(itemKey)) {
                                            skippedDuplicates++
                                            return@forEach
                                        }
                                        val combinedTextForAddr = (listOfNotNull(item.title, item.placeName) + item.notes).joinToString(" ")
                                        val detectedAddr = SmartParser.extractAddress(combinedTextForAddr)
                                        val resolvedPlace = detectedAddr ?: item.placeName
                                        val noteItems = (item.notes + listOfNotNull(
                                            item.placeName?.takeIf { detectedAddr != null && !detectedAddr.contains(it, ignoreCase = true) }?.let { "Venue: $it" },
                                            detectedAddr?.let { "Address: $it" }
                                        )).distinct()
                                        val entity = ReminderEntity(
                                            title = item.title,
                                            triggerTimeMillis = item.triggerTimeMillis,
                                            repeatRuleJson = converters.repeatRuleToJson(item.repeatRule),
                                            placeName = resolvedPlace,
                                            checklistJson = if (noteItems.isEmpty()) "[]"
                                            else converters.checklistToJson(noteItems.map { ChecklistItem(text = it) }),
                                            categoryId = (selectedCategoryId?.takeIf { it > 0L } ?: 1L),
                                            alertStrength = AlertPreferences.getDefaultAlertStrength(context).name,
                                            createdAtMillis = now,
                                            lastModifiedMillis = now
                                        )
                                        val newId = dao.insertReminder(entity)
                                        val saved = entity.copy(id = newId)
                                        if (saved.triggerTimeMillis != null && saved.triggerTimeMillis > now) {
                                            AlarmScheduler.scheduleReminder(context, saved)
                                        }
                                        added++
                                    }
                                }
                                ReminderWidgetProvider.notifyAllWidgets(context)
                                val importMsg = when {
                                    added == 0 && skippedDuplicates > 0 -> "Skipped $skippedDuplicates duplicate reminder(s)"
                                    skippedDuplicates > 0 -> "Imported $added reminder(s), skipped $skippedDuplicates duplicate(s)"
                                    added == 1 -> "Imported 1 reminder"
                                    else -> "Imported $added reminders"
                                }
                                Toast.makeText(context, importMsg, Toast.LENGTH_SHORT).show()
                            }
                        }
                    ) {
                        Text("Import (${selectedImportIndices.size})", color = AccentBlue, fontWeight = FontWeight.Bold)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }

    if (showDeleteCompletedConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteCompletedConfirm = false },
            containerColor = CardWhite,
            title = { Text("Delete all completed?", color = TextPrimary) },
            text = { Text("Permanently delete all ${completedReminders.size} completed reminders? This cannot be undone.", color = TextSecondary) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteCompletedConfirm = false
                        scope.launch {
                            withContext(Dispatchers.IO) { dao.deleteAllCompleted() }
                            ReminderWidgetProvider.notifyAllWidgets(context)
                            Toast.makeText(context, "Completed reminders deleted", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text("Delete all", color = PastTimeOrange, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteCompletedConfirm = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }

    if (showEmptyRecycleConfirm) {
        AlertDialog(
            onDismissRequest = { showEmptyRecycleConfirm = false },
            containerColor = CardWhite,
            title = { Text("Empty Recycle?", color = TextPrimary) },
            text = { Text("Permanently delete all ${deletedReminders.size} items in Recycle? This cannot be undone.", color = TextSecondary) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showEmptyRecycleConfirm = false
                        scope.launch {
                            withContext(Dispatchers.IO) { dao.emptyRecycleBin() }
                            Toast.makeText(context, "Recycle emptied", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text("Empty", color = PastTimeOrange, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showEmptyRecycleConfirm = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }

    if (showSettingsDialog) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = {
                AlertPreferences.stopTestAlert()
                if (settingsPage != null) settingsPage = null else showSettingsDialog = false
            },
            properties = androidx.compose.ui.window.DialogProperties(
                usePlatformDefaultWidth = false,
                dismissOnClickOutside = false
            )
        ) {
            Surface(modifier = Modifier.fillMaxSize(), color = BgGray) {
                Column(modifier = Modifier.fillMaxSize()) {
                    SettingsHeader(
                        page = settingsPage,
                        onBack = {
                            AlertPreferences.stopTestAlert()
                            settingsPage = null
                        },
                        onDone = {
                            AlertPreferences.stopTestAlert()
                            showSettingsDialog = false
                        }
                    )
                    val pageListState = if (settingsPage == null) settingsListState else key(settingsPage) {
                        androidx.compose.foundation.lazy.rememberLazyListState()
                    }
                    LazyColumn(
                        state = pageListState,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                    if (settingsPage == null) item {
                        SettingsMenu(
                            defaultCategoryName = when (defaultCategoryId) {
                                null -> "All reminders"
                                FAVORITE_CATEGORY_ID -> "Favorite"
                                else -> categories.firstOrNull { it.id == defaultCategoryId }?.name ?: "All reminders"
                            },
                            onOpen = { settingsPage = it }
                        )
                    }

                    if (settingsPage == null) item { ShopAlertSettingCard() }

                    if (settingsPage == HOME_PAGE_TITLE) item {
                        DefaultCategoryPicker(categories, defaultCategoryId) { id ->
                            defaultCategoryId = id
                            selectedCategoryId = id
                            showCompleted = false
                            showRecycle = false
                            AlertPreferences.setDefaultCategoryId(context, id)
                        }
                    }

                    if (settingsPage == "Quick add") item {
                        SettingsCard("Quick add") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Show preset times", color = TextPrimary, fontSize = 15.sp)
                                Switch(
                                    checked = showPresetTimes,
                                    onCheckedChange = { enabled ->
                                        showPresetTimes = enabled
                                        AlertPreferences.setShowPresetTimes(context, enabled)
                                    }
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Show preset places", color = TextPrimary, fontSize = 15.sp)
                                Switch(
                                    checked = showPresetPlaces,
                                    onCheckedChange = { enabled ->
                                        showPresetPlaces = enabled
                                        AlertPreferences.setShowPresetPlaces(context, enabled)
                                    }
                                )
                            }
                        }
                    }

                    if (settingsPage == "Alert style") item {
                        SettingsCard("Alert style") {
                            Text("Alerts", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AccentBlue)
                            Spacer(modifier = Modifier.height(6.dp))
                            Text("Alert type", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AlertStrength.entries.forEach { strength ->
                                    FilterChip(
                                        modifier = Modifier.weight(1f),
                                        selected = defaultAlertStrength == strength,
                                        onClick = {
                                            defaultAlertStrength = strength
                                            AlertPreferences.setDefaultAlertStrength(context, strength)
                                        },
                                        label = { Text(strength.label, fontSize = 13.sp) }
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            Text("Alert background", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                            Text(
                                "Choose an image or color for the background of your alerts.",
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AlertBackgroundPreset.entries.forEach { preset ->
                                    val isSelected = alertBgImageUri == null && selectedAlertBgPreset == preset
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(
                                                Brush.verticalGradient(listOf(preset.startColor, preset.endColor))
                                            )
                                            .border(
                                                width = if (isSelected) 2.5.dp else 1.dp,
                                                color = if (isSelected) AccentBlue else DividerGray,
                                                shape = RoundedCornerShape(10.dp)
                                            )
                                            .clickable {
                                                alertBgImageUri = null
                                                selectedAlertBgPreset = preset
                                                AlertPreferences.setAlertBackgroundPreset(context, preset)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = preset.label,
                                                tint = Color.White,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                                Surface(
                                    color = BgGray,
                                    shape = RoundedCornerShape(10.dp),
                                    border = if (alertBgImageUri != null) {
                                        androidx.compose.foundation.BorderStroke(2.dp, AccentBlue)
                                    } else null,
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clickable {
                                            alertBgPickerLauncher.launch(arrayOf("image/*"))
                                        }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Outlined.Image,
                                            contentDescription = "Choose image",
                                            tint = AccentBlue,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            Surface(
                                color = BgGray,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        TimePickerDialog(
                                            context,
                                            { _, hour, minute ->
                                                AlertPreferences.setAllDayAlertTime(context, hour, minute)
                                                allDayAlertTimeLabel = AlertPreferences.formatAllDayAlertTime(context)
                                            },
                                            AlertPreferences.getAllDayAlertHour(context),
                                            AlertPreferences.getAllDayAlertMinute(context),
                                            false
                                        ).show()
                                    }
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = "Alert time for all-day reminders",
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = TextPrimary
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = allDayAlertTimeLabel,
                                        fontSize = 13.sp,
                                        color = AccentBlue
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            Text("Alarm Ringtone", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AccentBlue)
                            Spacer(modifier = Modifier.height(4.dp))
                            Surface(
                                color = BgGray,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        val currentUri = AlertPreferences.getRingtoneUri(context)
                                        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                                            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                                            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Select Reminder Ringtone")
                                            putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, currentUri)
                                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                                            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                                        }
                                        ringtonePickerLauncher.launch(intent)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Outlined.NotificationsActive, contentDescription = null, tint = AccentBlue)
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(ringtoneTitle, color = TextPrimary, modifier = Modifier.weight(1f))
                                    Text("Change", color = AccentBlue, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                }
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            Text("Vibration Pattern", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AccentBlue)
                            Spacer(modifier = Modifier.height(4.dp))
                            AlertPreferences.VIBRATION_LABELS.forEachIndexed { idx, label ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedVibrationIndex = idx
                                            AlertPreferences.setVibrationIndex(context, idx)
                                        }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = selectedVibrationIndex == idx,
                                        onClick = {
                                            selectedVibrationIndex = idx
                                            AlertPreferences.setVibrationIndex(context, idx)
                                        }
                                    )
                                    Text(label, color = TextPrimary, fontSize = 14.sp)
                                }
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            OutlinedButton(
                                onClick = { AlertPreferences.playTestAlert(context) },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Test Ringtone & Vibration (3s)", color = AccentBlue)
                            }
                        }
                    }

                    if (settingsPage == "Do Not Disturb") item {
                        SettingsCard("Do Not Disturb") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Follow Do Not Disturb", color = TextPrimary, fontWeight = FontWeight.Medium)
                                    Text(
                                        if (followDnd) "On: no sound, vibration or watch repeats while Do Not Disturb is on. Alerts show silently."
                                        else "Off: alerts ring and buzz even when Do Not Disturb is on.",
                                        fontSize = 12.sp,
                                        color = TextSecondary
                                    )
                                }
                                Switch(
                                    checked = followDnd,
                                    onCheckedChange = {
                                        followDnd = it
                                        AlertPreferences.setFollowDnd(context, it)
                                        AlarmScheduler.ensureChannels(context)
                                    }
                                )
                            }
                            if (!followDnd && !AlarmScheduler.hasDndAccess(context)) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    "For this to work reliably, allow MyReminder to override Do Not Disturb.",
                                    fontSize = 12.sp,
                                    color = PastTimeOrange
                                )
                                OutlinedButton(
                                    onClick = {
                                        try {
                                            context.startActivity(
                                                Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            )
                                        } catch (_: Exception) {
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Allow Do Not Disturb access", color = AccentBlue)
                                }
                            }
                        }
                    }

                    if (settingsPage == "Galaxy Watch") item {
                        SettingsCard("Galaxy Watch") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Remind every ${watchPulseIntervalSec}s on Watch", color = TextPrimary, fontWeight = FontWeight.Medium)
                                    Text(
                                        if (watchPulseDurationSec == 0) "Re-alert Galaxy Watch until dismissed"
                                        else "Re-alert Galaxy Watch for up to ${watchPulseDurationSec / 60} min or until dismissed",
                                        fontSize = 12.sp,
                                        color = TextSecondary
                                    )
                                }
                                Switch(
                                    checked = watchPulseEnabled,
                                    onCheckedChange = { enabled ->
                                        watchPulseEnabled = enabled
                                        AlertPreferences.setWatchPulseEnabled(context, enabled)
                                    }
                                )
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            if (watchPulseEnabled) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("One dismissal stops all watch repeats", color = TextPrimary, fontWeight = FontWeight.Medium)
                                        Text(
                                            "Dismissing, snoozing or completing any alert ends the repeats for every alert.",
                                            fontSize = 12.sp,
                                            color = TextSecondary
                                        )
                                    }
                                    Switch(
                                        checked = dismissStopsAll,
                                        onCheckedChange = {
                                            dismissStopsAll = it
                                            AlertPreferences.setDismissStopsAllWatchRepeats(context, it)
                                        }
                                    )
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                                Text("Seconds between watch alerts", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AccentBlue)
                                Spacer(modifier = Modifier.height(6.dp))
                                val intervalValue = watchIntervalText.toIntOrNull()
                                OutlinedTextField(
                                    value = watchIntervalText,
                                    onValueChange = { raw ->
                                        val digits = raw.filter { it.isDigit() }.take(3)
                                        watchIntervalText = digits
                                        val parsed = digits.toIntOrNull()
                                        if (parsed != null && parsed in 3..300) {
                                            watchPulseIntervalSec = parsed
                                            AlertPreferences.setWatchPulseIntervalSec(context, parsed)
                                        }
                                    },
                                    singleLine = true,
                                    isError = intervalValue == null || intervalValue !in 3..300,
                                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
                                    ),
                                    supportingText = { Text("Enter 3 to 300 seconds", fontSize = 12.sp) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text("Keep re-alerting the watch for", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AccentBlue)
                                Spacer(modifier = Modifier.height(6.dp))
                                val durationPresets = listOf(60 to "1 min", 120 to "2 min", 300 to "5 min", 600 to "10 min")
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    durationPresets.forEach { (seconds, label) ->
                                        FilterChip(
                                            modifier = Modifier.weight(1f),
                                            selected = watchPulseDurationSec == seconds,
                                            onClick = {
                                                watchPulseDurationSec = seconds
                                                AlertPreferences.setWatchPulseDurationSec(context, seconds)
                                            },
                                            label = { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                                        )
                                    }
                                }
                                FilterChip(
                                    selected = watchPulseDurationSec == 0,
                                    onClick = {
                                        watchPulseDurationSec = 0
                                        AlertPreferences.setWatchPulseDurationSec(context, 0)
                                    },
                                    label = { Text("Until dismissed", fontSize = 12.sp) }
                                )
                            }
                        }
                    }

                    if (settingsPage == "Heads-up alert") item {
                        SettingsCard("Heads-up alert") {
                            Text(
                                "Extra early alerts before a reminder is due, so you are not alerted only at the due time. You can have several (for example 1 day before and 30 minutes before). This is the default for every reminder; change it for a single reminder in its own screen. The normal alert still comes at the due time.",
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { showDefaultLeadDialog = true },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(LeadTime.describe(defaultLeads), color = AccentBlue)
                            }
                            if (showDefaultLeadDialog) {
                                LeadTimeDialog(
                                    current = defaultLeads,
                                    allowDefault = false,
                                    defaultLeads = defaultLeads,
                                    onSelect = { chosen ->
                                        defaultLeads = chosen ?: emptyList()
                                        AlertPreferences.setDefaultLeads(context, defaultLeads)
                                        showDefaultLeadDialog = false
                                        // Apply the new default to reminders that are already scheduled.
                                        scope.launch {
                                            withContext(Dispatchers.IO) {
                                                dao.getActiveRemindersSync()
                                                    .filter { it.triggerTimeMillis != null }
                                                    .forEach { AlarmScheduler.scheduleReminder(context, it) }
                                            }
                                        }
                                    },
                                    onDismiss = { showDefaultLeadDialog = false }
                                )
                            }
                        }
                    }

                    if (settingsPage == "Snooze and repeat") item {
                        SettingsCard("Snooze and repeat") {
                            Text("Snooze time", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AccentBlue)
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(5 to "5m", 10 to "10m", 15 to "15m", 30 to "30m", 60 to "1h").forEach { (minutes, label) ->
                                    FilterChip(
                                        modifier = Modifier.weight(1f),
                                        selected = snoozeMinutes == minutes,
                                        onClick = {
                                            snoozeMinutes = minutes
                                            AlertPreferences.setSnoozeMinutes(context, minutes)
                                        },
                                        label = { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Text("Repeat unanswered alerts", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AccentBlue)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                "If you do not respond, the alert comes back as a Strong alert after this time, up to 3 times.",
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(0 to "Off", 5 to "5m", 10 to "10m", 15 to "15m", 30 to "30m").forEach { (minutes, label) ->
                                    FilterChip(
                                        modifier = Modifier.weight(1f),
                                        selected = escalationMinutes == minutes,
                                        onClick = {
                                            escalationMinutes = minutes
                                            AlertPreferences.setEscalationMinutes(context, minutes)
                                        },
                                        label = { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                                    )
                                }
                            }
                        }
                    }

                    if (settingsPage == "Swiping") item {
                        SettingsCard("Swiping") {
                            Text("Swipe left to delete", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AccentBlue)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                "Swipe distance needed: ${swipeDeletePercent}% of the card width. Lower is easier. Deleted reminders go to Recycle.",
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                            Slider(
                                value = swipeDeletePercent.toFloat(),
                                onValueChange = { swipeDeletePercent = Math.round(it / 5f) * 5 },
                                onValueChangeFinished = {
                                    AlertPreferences.setSwipeDeletePercent(context, swipeDeletePercent)
                                },
                                valueRange = 20f..90f,
                                steps = 13
                            )
                        }
                    }

                    if (settingsPage == "Appearance") item {
                        SettingsCard("Appearance") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                WidgetColorTheme.entries.forEach { theme ->
                                    val isSelected = selectedWidgetTheme == theme
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .background(Color(theme.headerColorInt))
                                            .border(
                                                width = if (isSelected) 3.dp else 1.dp,
                                                color = if (isSelected) TextPrimary else DividerGray,
                                                shape = CircleShape
                                            )
                                            .clickable {
                                                selectedWidgetTheme = theme
                                                AlertPreferences.setWidgetThemeKey(context, theme.key())
                                                ReminderWidgetProvider.notifyAllWidgets(context)
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = theme.label,
                                                tint = Color.White,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (settingsPage == "Cleanup") item {
                        SettingsCard("Cleanup") {
                            Text("Auto-Delete Completed Reminders", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AccentBlue)
                            Spacer(modifier = Modifier.height(6.dp))
                            val dayPresetsCompleted = listOf(7, 14, 30, 90, 0)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                dayPresetsCompleted.forEach { days ->
                                    val label = if (days == 0) "Never" else "${days}d"
                                    FilterChip(
                                        modifier = Modifier.weight(1f),
                                        selected = completedRetentionDays == days,
                                        onClick = {
                                            completedRetentionDays = days
                                            AlertPreferences.setCompletedRetentionDays(context, days)
                                        },
                                        label = { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            Text("Auto-Delete Recycle Items", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AccentBlue)
                            Spacer(modifier = Modifier.height(6.dp))
                            val dayPresetsRecycle = listOf(7, 14, 30, 90, 0)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                dayPresetsRecycle.forEach { days ->
                                    val label = if (days == 0) "Never" else "${days}d"
                                    FilterChip(
                                        modifier = Modifier.weight(1f),
                                        selected = recycleRetentionDays == days,
                                        onClick = {
                                            recycleRetentionDays = days
                                            AlertPreferences.setRecycleRetentionDays(context, days)
                                        },
                                        label = { Text(label, fontSize = 12.sp, maxLines = 1, softWrap = false) }
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                            Text("Duplicates", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AccentBlue)
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                "Finds reminders with exactly the same title, time, repeat and settings and moves the extra copies to Recycle. One copy is always kept.",
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val removed = withContext(Dispatchers.IO) {
                                            val seen = mutableSetOf<String>()
                                            var count = 0
                                            val stamp = System.currentTimeMillis()
                                            (activeReminders + completedReminders)
                                                .sortedWith(compareBy({ it.isCompleted }, { it.id }))
                                                .forEach { r ->
                                                    if (!seen.add(configKey(r))) {
                                                        AlarmScheduler.cancelReminder(context, r.id)
                                                        dao.updateReminder(
                                                            r.copy(isDeleted = true, deletedAtMillis = stamp, lastModifiedMillis = stamp)
                                                        )
                                                        count++
                                                    }
                                                }
                                            count
                                        }
                                        ReminderWidgetProvider.notifyAllWidgets(context)
                                        Toast.makeText(
                                            context,
                                            if (removed == 0) "No duplicate reminders found" else "Moved $removed duplicate reminders to Recycle",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Remove duplicate reminders", color = AccentBlue)
                            }
                        }
                    }

                    if (settingsPage == "Backup") item {
                        SettingsCard("Backup") {
                            AutoBackupSettings(backupSettingsRefresh) { pickBackupFolderLauncher.launch(null) }
                        }
                    }

                    if (settingsPage == "AI screenshot import (Google Gemini)") item {
                        SettingsCard("AI screenshot import (Google Gemini)") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Use AI to read screenshots", color = TextPrimary, fontWeight = FontWeight.Medium)
                                    Text(
                                        "Understands invitations (one reminder with date, time and place) and lists (one reminder per row, with repeats). Without it, MyReminder reads the text on the phone.",
                                        fontSize = 12.sp,
                                        color = TextSecondary
                                    )
                                }
                                Switch(
                                    checked = aiImportOn,
                                    onCheckedChange = {
                                        aiImportOn = it
                                        AiImport.setSwitchedOn(context, it)
                                    }
                                )
                            }
                            if (aiImportOn) {
                                Spacer(modifier = Modifier.height(10.dp))
                                OutlinedTextField(
                                    value = aiApiKey,
                                    onValueChange = {
                                        aiApiKey = it.trim()
                                        AiImport.setApiKey(context, aiApiKey)
                                    },
                                    label = { Text("Gemini API key") },
                                    singleLine = true,
                                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                                TextButton(
                                    onClick = {
                                        try {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))
                                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            )
                                        } catch (_: Exception) {
                                        }
                                    }
                                ) {
                                    Text("Get a free key at aistudio.google.com/apikey", color = AccentBlue, fontSize = 13.sp)
                                }
                                var modelMenuExpanded by remember { mutableStateOf(false) }
                                var modelOptions by remember { mutableStateOf(AiImport.cachedModels(context)) }
                                var refreshingModels by remember { mutableStateOf(false) }
                                val scope = rememberCoroutineScope()

                                LaunchedEffect(aiImportOn, aiApiKey) {
                                    if (aiImportOn && aiApiKey.isNotBlank()) {
                                        refreshingModels = true
                                        modelOptions = AiImport.fetchModels(context, forceRefresh = false)
                                        refreshingModels = false
                                    }
                                }

                                val selectedModelId = AiImport.model(context)
                                val currentOption = modelOptions.firstOrNull { it.id == selectedModelId }
                                    ?: AiImport.ModelOption(
                                        id = selectedModelId,
                                        displayName = selectedModelId,
                                        isLatest = selectedModelId == AiImport.MODEL_NEWEST
                                    )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(modifier = Modifier.weight(1f)) {
                                        OutlinedButton(
                                            onClick = { modelMenuExpanded = true },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            val tag = if (currentOption.isLatest) " [Latest]" else ""
                                            Text(
                                                "${currentOption.displayName}$tag (${currentOption.id})",
                                                color = TextPrimary,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                            )
                                        }
                                        DropdownMenu(
                                            expanded = modelMenuExpanded,
                                            onDismissRequest = { modelMenuExpanded = false }
                                        ) {
                                            modelOptions.forEach { opt ->
                                                val badge = if (opt.isLatest) "  • Latest" else ""
                                                DropdownMenuItem(
                                                    text = {
                                                        Column {
                                                            Text(
                                                                "${opt.displayName}$badge",
                                                                fontWeight = if (opt.id == selectedModelId) FontWeight.Bold else FontWeight.Normal,
                                                                color = if (opt.isLatest) AccentBlue else TextPrimary,
                                                                fontSize = 13.sp
                                                            )
                                                            Text(
                                                                opt.id,
                                                                color = TextSecondary,
                                                                fontSize = 11.sp
                                                            )
                                                        }
                                                    },
                                                    onClick = {
                                                        AiImport.setModel(context, opt.id)
                                                        modelMenuExpanded = false
                                                    }
                                                )
                                            }
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                refreshingModels = true
                                                modelOptions = AiImport.fetchModels(context, forceRefresh = true)
                                                refreshingModels = false
                                            }
                                        },
                                        enabled = !refreshingModels
                                    ) {
                                        Text(if (refreshingModels) "..." else "Refresh", color = AccentBlue, fontSize = 12.sp)
                                    }
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                                var promptDraft by remember { mutableStateOf(AiImport.systemPrompt(context)) }
                                Text(
                                    "AI system prompt",
                                    color = TextPrimary,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    "Edit and save the prompt sent to Gemini without rebuilding the app.",
                                    fontSize = 12.sp,
                                    color = TextSecondary
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                OutlinedTextField(
                                    value = promptDraft,
                                    onValueChange = { promptDraft = it },
                                    minLines = 6,
                                    maxLines = 14,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            AiImport.setSystemPrompt(context, promptDraft)
                                            promptDraft = AiImport.systemPrompt(context)
                                            Toast.makeText(context, "AI prompt saved", Toast.LENGTH_SHORT).show()
                                        }
                                    ) {
                                        Text("Save prompt")
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            AiImport.setSystemPrompt(context, AiImport.DEFAULT_SYSTEM_PROMPT)
                                            promptDraft = AiImport.DEFAULT_SYSTEM_PROMPT
                                            Toast.makeText(context, "Reset to default prompt", Toast.LENGTH_SHORT).show()
                                        }
                                    ) {
                                        Text("Reset default")
                                    }
                                }
                            }

                        }
                    }

                    if (settingsPage == "Import log") item {
                        SettingsCard("Import log") {
                            Text(
                                "Diagnostics from the latest screenshot import (Gemini batches, OCR lines, fallback reason, and parsed items).",
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { showImportLogDialog = true },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("View import log", color = AccentBlue)
                            }
                        }
                    }

                    if (settingsPage == "Reminder log") item {
                        SettingsCard("Reminder log") {
                            Text(
                                "History of reminder alerts, completions, dismissals, snoozes, and notification-rule actions.",
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { showLogDialog = true },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("View reminder log", color = AccentBlue)
                            }
                        }
                    }
                    }
                }
            }
        }
    }

    if (showLogDialog) {
        var logEntries by remember { mutableStateOf(ReminderLog.getAll(context)) }
        var ruleEntries by remember { mutableStateOf(RuleLog.getAll(context)) }
        var logFilter by remember { mutableStateOf("ALL") }
        val logTimeFormat = remember { SimpleDateFormat("EEE, MMM d, h:mm:ss a", Locale.getDefault()) }
        val weekAgo = System.currentTimeMillis() - 7 * 86_400_000L
        val lastWeek = logEntries.filter { it.triggeredAtMillis >= weekAgo }
        val completedCount = lastWeek.count { it.outcome == ReminderLog.COMPLETED }
        val dismissedCount = lastWeek.count { it.outcome == ReminderLog.DISMISSED }
        val snoozedCount = lastWeek.count { it.outcome == ReminderLog.SNOOZED }
        val noActionCount = lastWeek.count { it.outcome == ReminderLog.PENDING }
        val completionPercent = if (lastWeek.isEmpty()) 0 else completedCount * 100 / lastWeek.size
        // Notification-rule actions that matter (misses are left to Rule activity).
        val ruleRuns = ruleEntries.filter { it.result != RuleLog.NOT_MATCHED }
        val createdByReminder = ruleRuns
            .filter { it.result == RuleLog.CREATED && it.reminderId > 0L }
            .associateBy { it.reminderId }
        val rows = (
            logEntries.map { entry ->
                val lines = mutableListOf<String>()
                lines.add("Triggered: ${logTimeFormat.format(Date(entry.triggeredAtMillis))}")
                val outcomeTime = entry.outcomeAtMillis
                lines.add(
                    if (outcomeTime != null) {
                        "${ReminderLog.outcomeLabel(entry.outcome)}: ${logTimeFormat.format(Date(outcomeTime))}"
                    } else {
                        ReminderLog.outcomeLabel(entry.outcome)
                    }
                )
                if (entry.note.isNotBlank()) lines.add(entry.note)
                createdByReminder[entry.reminderId]?.let { r ->
                    lines.add("Created by rule \"${r.ruleName}\" from ${r.packageName} (notification: ${r.notificationTitle})")
                }
                LogRow(entry.triggeredAtMillis, entry.title, lines, entry.outcome)
            } + ruleRuns.map { r ->
                val lines = mutableListOf<String>()
                lines.add(logTimeFormat.format(Date(r.timeMillis)))
                lines.add("App: ${r.packageName}   Notification: ${r.notificationTitle}")
                if (r.detail.isNotBlank()) lines.add(r.detail)
                if (r.sourceInfo.isNotBlank()) lines.add(r.sourceInfo)
                if (r.reminderId > 0L) lines.add("Reminder id: ${r.reminderId}")
                LogRow(r.timeMillis, "Rule \"${r.ruleName}\": ${RuleLog.resultLabel(r.result)}", lines, "RULE")
            }
        ).sortedByDescending { it.timeMillis }
        val shownRows = if (logFilter == "ALL") rows else rows.filter { it.filterKey == logFilter }
        AlertDialog(
            onDismissRequest = { showLogDialog = false },
            containerColor = CardWhite,
            title = { Text("Reminder log", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Last 7 days: ${lastWeek.size} triggered. Completed $completedCount ($completionPercent%), dismissed $dismissedCount, snoozed $snoozedCount, no action $noActionCount.",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "ALL" to "All",
                            ReminderLog.COMPLETED to "Completed",
                            ReminderLog.DISMISSED to "Dismissed",
                            ReminderLog.SNOOZED to "Snoozed",
                            ReminderLog.PENDING to "No action",
                            "RULE" to "Rule runs"
                        ).forEach { (key, label) ->
                            FilterChip(
                                selected = logFilter == key,
                                onClick = { logFilter = key },
                                label = { Text(label, fontSize = 12.sp) }
                            )
                        }
                    }
                    if (shownRows.isEmpty()) {
                        Text("No entries to show.", color = TextSecondary)
                    } else {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 380.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            itemsIndexed(shownRows) { _, row ->
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        row.title,
                                        color = TextPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp
                                    )
                                    row.lines.forEachIndexed { index, line ->
                                        Text(
                                            line,
                                            color = if (index == 1 && row.filterKey != "RULE") AccentBlue else TextSecondary,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { exportLogLauncher.launch("MyReminder-log.csv") }) {
                        Text("Export CSV", color = AccentBlue)
                    }
                    TextButton(
                        onClick = {
                            ReminderLog.clear(context)
                            RuleLog.clear(context)
                            logEntries = ReminderLog.getAll(context)
                            ruleEntries = RuleLog.getAll(context)
                        }
                    ) {
                        Text("Clear", color = TextSecondary)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLogDialog = false }) {
                    Text("Close", color = AccentBlue, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showImportLogDialog) {
        var importLogEntries by remember { mutableStateOf(ImportDebugLog.getEntries(context)) }
        var importLogFilter by remember { mutableStateOf("ALL") }
        val filters = listOf("ALL", "AI_BATCH", "AI_HTTP", "AI_PARSE", "AI", "OCR", "LOCAL", "FINISH", "CAND")
        val shownImportRows = if (importLogFilter == "ALL") {
            importLogEntries
        } else {
            importLogEntries.filter { it.tag == importLogFilter }
        }
        val rawLogText = remember(importLogEntries) { ImportDebugLog.read(context) }

        AlertDialog(
            onDismissRequest = { showImportLogDialog = false },
            containerColor = CardWhite,
            title = { Text("Import log", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "${importLogEntries.size} entries recorded",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        filters.forEach { tag ->
                            FilterChip(
                                selected = importLogFilter == tag,
                                onClick = { importLogFilter = tag },
                                label = { Text(if (tag == "ALL") "All" else tag, fontSize = 11.sp) }
                            )
                        }
                    }
                    if (shownImportRows.isEmpty()) {
                        Text("No import log entries to show.", color = TextSecondary)
                    } else {
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 380.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            itemsIndexed(shownImportRows) { _, entry ->
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        "[${entry.tag}] ${entry.timestamp}",
                                        color = AccentBlue,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.sp
                                    )
                                    Text(
                                        entry.message,
                                        color = TextPrimary,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                            clipboard?.setPrimaryClip(
                                android.content.ClipData.newPlainText("MyReminder Import Log", rawLogText)
                            )
                            android.widget.Toast.makeText(context, "Import log copied", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        Text("Copy", color = AccentBlue)
                    }
                    TextButton(
                        onClick = {
                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "MyReminder Import Log")
                                putExtra(Intent.EXTRA_TEXT, rawLogText)
                            }
                            context.startActivity(Intent.createChooser(sendIntent, "Share import log"))
                        }
                    ) {
                        Text("Share", color = AccentBlue)
                    }
                    TextButton(
                        onClick = {
                            ImportDebugLog.clear(context)
                            importLogEntries = emptyList()
                        }
                    ) {
                        Text("Clear", color = TextSecondary)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showImportLogDialog = false }) {
                    Text("Close", color = AccentBlue, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showHealthDialog) {
        HealthCheckDialog(onDismiss = { showHealthDialog = false })
    }
    if (showRuleActivityDialog) {
        RuleActivityDialog(onDismiss = { showRuleActivityDialog = false })
    }

    val runningImport = importState as? ImportCoordinator.State.Running
    if (runningImport != null && !importOverlayHidden) {
        var elapsedSeconds by remember { mutableIntStateOf(0) }
        LaunchedEffect(runningImport.startedAt) {
            while (true) {
                elapsedSeconds = ((System.currentTimeMillis() - runningImport.startedAt) / 1000L).toInt()
                kotlinx.coroutines.delay(1000L)
            }
        }
        androidx.compose.ui.window.Dialog(onDismissRequest = { importOverlayHidden = true }) {
            Surface(shape = RoundedCornerShape(24.dp), color = CardWhite) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Reading your screenshots", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(runningImport.message, color = TextPrimary, fontSize = 14.sp)
                    Text("${elapsedSeconds}s", color = AccentBlue, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "AI reading can take about a minute. You can leave the app: it keeps working in the background and a notification tells you when it is ready to review.",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { importOverlayHidden = true }) {
                            Text("Hide", color = AccentBlue)
                        }
                        TextButton(onClick = { ImportCoordinator.cancel(context) }) {
                            Text("Cancel import", color = PastTimeOrange)
                        }
                    }
                }
            }
        }
    }

    if (showVoiceSheet) {
        val voicePreview = remember(voiceText) {
            if (voiceText.isBlank()) null else runCatching { SmartParser.parse(voiceText) }.getOrNull()
        }
        ModalBottomSheet(
            onDismissRequest = { closeVoiceSheet() },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = CardWhite,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            if (voiceListening) {
                                try { recognizerHolder[0]?.stopListening() } catch (_: Exception) { }
                            } else {
                                beginListening(append = true)
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Mic,
                            contentDescription = if (voiceListening) "Stop listening" else "Speak more",
                            tint = if (voiceListening) AccentBlue else TextSecondary,
                            modifier = Modifier.size(40.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = voiceStatus,
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = voiceText,
                    onValueChange = {
                        voiceText = it
                        if (!voiceListening) voiceBaseText = it.trim()
                    },
                    placeholder = { Text("Speak, or type your reminder here") },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth()
                )
                if (voicePreview != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    val previewFmt = remember { SimpleDateFormat("EEE, MMM d, h:mm a", Locale.getDefault()) }
                    Text(
                        text = buildString {
                            append("Reminder: ").append(voicePreview.title)
                            voicePreview.triggerMillis?.let { append("\n").append(previewFmt.format(Date(it))) }
                            if (voicePreview.repeatRule.enabled) {
                                append("  •  ").append(voicePreview.repeatRule.getSummaryText(voicePreview.triggerMillis))
                            }
                        },
                        color = AccentBlue,
                        fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(
                        onClick = { closeVoiceSheet() },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel", color = TextSecondary)
                    }
                    Button(
                        enabled = voiceText.isNotBlank(),
                        onClick = {
                            val finalText = voiceText.trim()
                            closeVoiceSheet()
                            if (finalText.isNotEmpty()) saveSpokenReminder(finalText)
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save")
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    if (showHelpDialog) {
        val helpSections = listOf(
            "Add reminders" to "Type in the bar at the bottom and add it. Dates, times and repeats written in the text are picked up automatically and removed from the title, for example: Buy milk this Saturday at 11am, Pay rent every month on the 1st, or a message you paste that contains a date and time. The icons next to the bar let you set a date and time, add a place, attach a photo, add a checklist, or use the microphone. For voice, tap the mic and speak; your words appear in a box you can edit with the keyboard, with a preview of the title, date and repeat. Tap the mic again to add more, and tap Save when it looks right. Nothing is saved until you tap Save.",
            "Your list" to "Tap a reminder to open it. Tap its circle to complete it. Swipe left to move it to Recycle, or press and hold for a delete prompt. How far you must swipe is set in Settings under Swipe left to delete. Use the search icon to find reminders by title.",
            "Sort and group" to "The sort icon at the top sets the order and how the list is grouped. Group by Day, Week, Month or Year puts a heading above each period, and reminders with no date or time are collected under No date or time at the end. Choose No grouping for the plain Past and Upcoming view. Grouping applies when sorted by Next reminder time.",
            "Categories" to "Tap the list icon or title at the top left. Add a category, rename it with the pencil icon, or delete it with the bin icon. Deleting a category keeps its reminders and moves them to My reminders, which cannot be deleted. Completed and Recycle are also opened from here.",
            "Alerts" to "Each reminder uses Light, Medium or Strong. Strong plays your ringtone, vibrates, and shows a full-screen alert with Complete, Snooze and Dismiss. The same Complete, Snooze and Dismiss buttons are on the notification. Choose the ringtone, vibration and snooze time (5 minutes to 1 hour) in Settings. Repeat unanswered alerts brings an alert back as a Strong alert if you do not respond, after 5 to 30 minutes, up to 3 times. With Silent and No Vibration the phone stays quiet. Do Not Disturb is respected unless you turn off Follow Do Not Disturb in Settings. Heads-up alert: set one or more extra early alerts (for example 1 day before and 30 minutes before) as the default in Settings, and override them for a single reminder in its own screen under Heads-up. The normal alert still comes at the due time.",
            "Galaxy Watch" to "Turn on Remind on Watch in Settings to keep re-alerting your watch every few seconds until you dismiss the alert. While it repeats, a quiet Alerting your watch notice shows on the phone; this keeps the repeats running with the screen off, and it disappears when the alert is dismissed, snoozed, completed or reaches the time limit. You choose the seconds between alerts (3 to 300) and how long it continues, from 1 minute to until dismissed. Only the newest alert repeats at a time, and with One dismissal stops all watch repeats on, dismissing, snoozing or completing any alert ends the repeats. By default Do Not Disturb is respected: while it is on there is no sound, vibration or watch repeat, and the alert shows silently. Turn off Follow Do Not Disturb in Settings to let alerts break through; allow Do Not Disturb access when asked so it works reliably. The phone also stays silent when its ringtone is Silent and vibration is None. Your phone notifications must be mirrored to the watch in the Galaxy Wearable app.",
            "Notification rules" to "Rules turn notifications from other apps into reminders automatically. Open Notification rules from the menu, add a rule, tap From app and tick one app, several apps, or none for any app, then enter the words to match. While a rule has an open reminder, each new matching alert is added to it as a numbered note; a new reminder is created only after that one is completed or deleted. Android must allow MyReminder to read notifications: Settings, Notifications, Device and app notifications. For an app installed outside the Play Store, first open App info, then the menu, then Allow restricted settings.",
            "Rule activity" to "Open Rule activity from the menu to see what each notification rule did with each notification: created a reminder, added to an existing one, did not match, or an error. Test a rule lets you type a sample notification and see which rules would fire without creating anything.",
            "Health check" to "Open Health check from the menu to see whether notifications, exact alarms, full-screen alerts, battery, notification access and automatic backup are set up for reliable alerts. Each problem has a button that opens the right settings screen, and the list updates when you come back.",
            "Import from screenshots" to "From the menu choose Import from screenshots and pick one or more images. A progress box shows while they are read; you can tap Hide or leave the app, because the import keeps running in the background and a notification tells you when it is ready. An invitation or event page becomes one reminder with its date, time and place. A list of reminders becomes one reminder per row, with its repeat. You review the list before anything is saved. A reminder that already exists with the same title, time and repeat is marked Already exists and left unselected. For the best results turn on Use AI to read screenshots in Settings and paste a free Google Gemini API key (aistudio.google.com/apikey); without it the text is read on the phone.",
            "Reminder log" to "In Settings, View reminder log shows when each reminder triggered and what happened: Completed, Dismissed manually (with how it was dismissed), Snoozed, or No action taken. The top line summarises the last 7 days. Filter by outcome, or choose Rule runs to see what each notification rule did: which app and notification triggered it, whether it created a reminder or skipped it and why. A reminder created by a rule says so in its own entry. Export CSV saves everything as a spreadsheet file. Choose 7, 14, 30 or 90 days, or Never, to have old entries deleted automatically.",
            "Backup and restore" to "Export backup saves reminders, notification rules and settings to a JSON file. Restore backup reads it back, and restoring the same file twice will not create duplicates. Automatic backup in Settings saves a backup daily or weekly to a folder you choose and keeps the newest 7, so your data survives an uninstall. If earlier restores left duplicates, use Remove duplicate reminders.",
            "Completed and Recycle" to "Completed reminders stay in Completed. Deleted reminders stay in Recycle and can be restored. Recycle is emptied automatically after the number of days you choose in Settings, or use Empty recycle in the menu.",
            "Widgets" to "Add the MyReminder widget from your home screen's widget picker. It lists upcoming reminders and has buttons to add one and to start voice input. Choose the widget colours in Settings.",
            "If alerts do not appear" to "Set MyReminder battery usage to Unrestricted, allow notifications and alarms for the app, and check that your phone is not in Do Not Disturb. Reinstalling the app resets notification access and deletes saved rules unless you restore a backup."
        )
        AlertDialog(
            onDismissRequest = { showHelpDialog = false },
            containerColor = CardWhite,
            title = { Text("Help", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 480.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    helpSections.forEach { (heading, body) ->
                        Column {
                            Text(heading, color = AccentBlue, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(body, color = TextSecondary, fontSize = 13.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showHelpDialog = false }) {
                    Text("Close", color = AccentBlue, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    if (showAboutDialog) {
        val installedAt = remember {
            runCatching {
                val millis = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
                SimpleDateFormat("MMM d, yyyy h:mm a", Locale.getDefault()).format(Date(millis))
            }.getOrNull()
        }
        // First 16 characters of this install's signing certificate (SHA-256). Compare with the build summary on GitHub.
        val signingKeyPrefix = remember {
            runCatching {
                val pm = context.packageManager
                val sigBytes: ByteArray? = if (Build.VERSION.SDK_INT >= 28) {
                    pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                        .signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                        .signatures?.firstOrNull()?.toByteArray()
                }
                sigBytes?.let { bytes ->
                    java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
                        .joinToString("") { b -> "%02X".format(b) }
                        .take(16)
                }
            }.getOrNull()
        }
        // Version, build number and build time come from the build itself, so they update with every build.
        val aboutBody = listOfNotNull(
            "Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
            "Built: ${BuildConfig.BUILD_TIME}",
            installedAt?.let { "Installed: $it" },
            signingKeyPrefix?.let { "Signing key: $it" },
            "Package: ${BuildConfig.APPLICATION_ID}",
            "",
            "MyReminder is a personal reminder app with strong alerts, Galaxy Watch re-alerts, voice and screenshot import, notification rules, repeat rules, categories, a reminder log, backup and restore, and home screen widgets.",
            "",
            "Open Help from the menu for instructions and feature details."
        ).joinToString(Character.toString(10.toChar()))

        AlertDialog(
            onDismissRequest = { showAboutDialog = false },
            containerColor = CardWhite,
            title = { Text("About MyReminder", color = TextPrimary, fontWeight = FontWeight.Bold) },
            text = { Text(aboutBody, color = TextSecondary, fontSize = 14.sp) },
            confirmButton = {
                TextButton(onClick = { showAboutDialog = false }) {
                    Text("OK", color = AccentBlue, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}