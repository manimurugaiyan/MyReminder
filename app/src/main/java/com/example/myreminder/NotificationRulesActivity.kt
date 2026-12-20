package com.example.myreminder

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class NotificationRulesActivity : ComponentActivity() {

    private var resumeTick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val scheme = if (dark) {
                darkColorScheme(
                    primary = Color(0xFF82B1FF),
                    background = Color(0xFF121214),
                    surface = Color(0xFF1E1E22),
                    surfaceVariant = Color(0xFF2A2A30)
                )
            } else {
                lightColorScheme(
                    primary = Color(0xFF2962FF),
                    background = Color(0xFFF6F7F9),
                    surface = Color(0xFFFFFFFF),
                    surfaceVariant = Color(0xFFEDEFF3)
                )
            }
            MaterialTheme(colorScheme = scheme) {
                Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
                    RulesApp(resumeTick = resumeTick, onBack = { finish() })
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick++
    }
}

@Composable
private fun RulesApp(resumeTick: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    var rules by remember { mutableStateOf(NotificationRuleStore.load(context)) }
    var editing by remember { mutableStateOf<NotificationRule?>(null) }
    var editingIsNew by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<NotificationRule?>(null) }

    LaunchedEffect(resumeTick) { rules = NotificationRuleStore.load(context) }

    val listenerOn = remember(resumeTick) {
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
    }

    fun persist(newList: List<NotificationRule>) {
        rules = newList
        NotificationRuleStore.save(context, newList)
    }

    BackHandler(enabled = editing != null) { editing = null }

    val current = editing
    if (current == null) {
        RuleList(
            rules = rules,
            listenerOn = listenerOn,
            onBack = onBack,
            onAdd = {
                editingIsNew = true
                editing = NotificationRule()
            },
            onEdit = {
                editingIsNew = false
                editing = it
            },
            onToggle = { rule, on -> persist(rules.map { if (it.id == rule.id) it.copy(enabled = on) else it }) },
            onDelete = { pendingDelete = it }
        )
    } else {
        RuleEditor(
            initial = current,
            isNew = editingIsNew,
            onCancel = { editing = null },
            onSave = { saved ->
                val exists = rules.any { it.id == saved.id }
                persist(if (exists) rules.map { if (it.id == saved.id) saved else it } else rules + saved)
                editing = null
            }
        )
    }

    val toDelete = pendingDelete
    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete rule?") },
            text = { Text("\"${ruleDisplayName(toDelete)}\" will stop creating reminders. Reminders it already created are kept.") },
            confirmButton = {
                TextButton(onClick = {
                    persist(rules.filter { it.id != toDelete.id })
                    pendingDelete = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } }
        )
    }
}

private fun ruleDisplayName(rule: NotificationRule): String =
    rule.name.ifBlank { rule.appLabel.ifBlank { rule.keywords.firstOrNull() ?: "Rule" } }

private fun describeRule(rule: NotificationRule): String {
    val app = if (rule.packageName.isBlank()) "Any app" else rule.appLabel.ifBlank { rule.packageName }
    val kw = if (rule.keywords.isEmpty()) "" else {
        val joiner = if (rule.matchAll) " + " else " / "
        " \u00B7 contains: " + rule.keywords.joinToString(joiner)
    }
    val whenText = if (rule.delayMinutes <= 0) "right away" else "in ${rule.delayMinutes} min"
    val repeatText = if (rule.repeatInterval > 0) {
        val unit = when (rule.repeatUnit) {
            "HOUR" -> "hour"
            "DAY" -> "day"
            else -> "minute"
        }
        ", repeat every ${rule.repeatInterval} $unit" + if (rule.repeatInterval > 1) "s" else ""
    } else ""
    return "$app$kw\nCreates a reminder $whenText$repeatText"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RuleList(
    rules: List<NotificationRule>,
    listenerOn: Boolean,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (NotificationRule) -> Unit,
    onToggle: (NotificationRule, Boolean) -> Unit,
    onDelete: (NotificationRule) -> Unit
) {
    val context = LocalContext.current
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Notification rules") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAdd,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Add rule") }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        if (listenerOn) {
                            Text("Notification access is on", fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "MyReminder can read incoming notifications and create reminders from your rules.",
                                fontSize = 13.sp
                            )
                        } else {
                            Text("Notification access is off", fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Turn it on for MyReminder so rules can see incoming notifications.",
                                fontSize = 13.sp
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(onClick = {
                                context.startActivity(
                                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }) { Text("Open notification access") }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "If Android says \"Restricted setting\": Settings \u2192 Apps \u2192 MyReminder \u2192 \u22EE menu \u2192 Allow restricted settings, then try again.",
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            if (rules.isEmpty()) {
                item {
                    Text(
                        "No rules yet. Example: app = Outlook, keyword \"ETL job error\" \u2192 reminder in 5 minutes, repeat every 5 minutes.",
                        fontSize = 14.sp,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }

            items(rules, key = { it.id }) { rule ->
                Card(
                    onClick = { onEdit(rule) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(ruleDisplayName(rule), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                            Spacer(Modifier.height(2.dp))
                            Text(describeRule(rule), fontSize = 13.sp)
                            if (rule.triggerCount > 0) {
                                val fmt = SimpleDateFormat("EEE, MMM d, h:mm a", Locale.getDefault())
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    "Triggered ${rule.triggerCount}x \u00B7 last ${fmt.format(Date(rule.lastTriggeredMillis))}",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        Switch(checked = rule.enabled, onCheckedChange = { onToggle(rule, it) })
                        IconButton(onClick = { onDelete(rule) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete rule")
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(88.dp)) }
        }
    }
}

private fun parseList(text: String): List<String> =
    text.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RuleEditor(
    initial: NotificationRule,
    isNew: Boolean,
    onCancel: () -> Unit,
    onSave: (NotificationRule) -> Unit
) {
    var name by remember { mutableStateOf(initial.name) }
    var enabled by remember { mutableStateOf(initial.enabled) }
    var pkg by remember { mutableStateOf(initial.packageName) }
    var appLabel by remember { mutableStateOf(initial.appLabel) }
    var keywordsText by remember { mutableStateOf(initial.keywords.joinToString(", ")) }
    var excludeText by remember { mutableStateOf(initial.excludeKeywords.joinToString(", ")) }
    var matchAll by remember { mutableStateOf(initial.matchAll) }
    var template by remember { mutableStateOf(initial.titleTemplate) }
    var delayText by remember { mutableStateOf(initial.delayMinutes.toString()) }
    var repeatText by remember { mutableStateOf(initial.repeatInterval.toString()) }
    var repeatUnit by remember { mutableStateOf(initial.repeatUnit) }
    var strength by remember { mutableStateOf(initial.alertStrength) }
    var dedupeText by remember { mutableStateOf(initial.dedupeMinutes.toString()) }
    var sample by remember { mutableStateOf("") }
    var showPicker by remember { mutableStateOf(false) }

    fun draft(): NotificationRule {
        val keywords = parseList(keywordsText)
        return initial.copy(
            name = name.trim(),
            enabled = enabled,
            packageName = pkg,
            appLabel = appLabel,
            keywords = keywords,
            matchAll = matchAll,
            excludeKeywords = parseList(excludeText),
            titleTemplate = template.ifBlank { "{title}" },
            delayMinutes = (delayText.toIntOrNull() ?: 5).coerceIn(0, 10080),
            repeatInterval = (repeatText.toIntOrNull() ?: 0).coerceIn(0, 1000),
            repeatUnit = repeatUnit,
            alertStrength = strength,
            dedupeMinutes = (dedupeText.toIntOrNull() ?: 10).coerceIn(0, 1440)
        )
    }

    val canSave = pkg.isNotBlank() || parseList(keywordsText).isNotEmpty()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(if (isNew) "New rule" else "Edit rule") },
                navigationIcon = {
                    IconButton(onClick = onCancel) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = { onSave(draft()) }, enabled = canSave) { Text("Save") }
                }
            )
        },
        // Save and Cancel stay pinned at the bottom, and rise above the keyboard while typing.
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 3.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    Button(
                        onClick = { onSave(draft()) },
                        enabled = canSave,
                        modifier = Modifier.weight(1f)
                    ) { Text("Save") }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Rule name (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Rule enabled", modifier = Modifier.weight(1f))
                Switch(checked = enabled, onCheckedChange = { enabled = it })
            }

            HorizontalDivider()
            SectionTitle("When a notification arrives")

            Text("From app", fontSize = 13.sp)
            Card(
                onClick = { showPicker = true },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (pkg.isBlank()) "Any app" else appLabel.ifBlank { pkg },
                        modifier = Modifier.weight(1f)
                    )
                    Text(if (pkg.isBlank()) "Choose" else "Change", color = MaterialTheme.colorScheme.primary)
                }
            }

            OutlinedTextField(
                value = keywordsText,
                onValueChange = { keywordsText = it },
                label = { Text("Contains (separate with commas)") },
                placeholder = { Text("ETL job error, failed") },
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !matchAll, onClick = { matchAll = false }, label = { Text("Any keyword") })
                FilterChip(selected = matchAll, onClick = { matchAll = true }, label = { Text("All keywords") })
            }
            OutlinedTextField(
                value = excludeText,
                onValueChange = { excludeText = it },
                label = { Text("Ignore if it contains (optional)") },
                placeholder = { Text("resolved, success") },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                "Matching looks at the notification title and text, ignoring upper/lower case.",
                fontSize = 12.sp
            )

            HorizontalDivider()
            SectionTitle("Create this reminder")

            OutlinedTextField(
                value = template,
                onValueChange = { template = it },
                label = { Text("Reminder title") },
                supportingText = { Text("Use {title}, {text} and {app} from the notification") },
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = delayText,
                    onValueChange = { delayText = it.filter { c -> c.isDigit() }.take(5) },
                    label = { Text("Remind in (min)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                "While this rule has an open reminder, later alerts are added to it as numbered notes. A new reminder is created only after that one is completed or deleted.",
                fontSize = 12.sp
            )

            Text("Repeat every (0 = no repeat)", fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = repeatText,
                    onValueChange = { repeatText = it.filter { c -> c.isDigit() }.take(4) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(90.dp)
                )
                FilterChip(selected = repeatUnit == "MINUTE", onClick = { repeatUnit = "MINUTE" }, label = { Text("Min") })
                FilterChip(selected = repeatUnit == "HOUR", onClick = { repeatUnit = "HOUR" }, label = { Text("Hours") })
                FilterChip(selected = repeatUnit == "DAY", onClick = { repeatUnit = "DAY" }, label = { Text("Days") })
            }

            Text("Alert strength", fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AlertStrength.entries.forEach { s ->
                    FilterChip(
                        selected = strength == s.name,
                        onClick = { strength = s.name },
                        label = { Text(s.label) }
                    )
                }
            }

            HorizontalDivider()
            SectionTitle("Test this rule")
            OutlinedTextField(
                value = sample,
                onValueChange = { sample = it },
                label = { Text("Paste sample notification text") },
                modifier = Modifier.fillMaxWidth()
            )
            if (sample.isNotBlank()) {
                val ok = NotificationRuleEngine.matches(
                    draft(),
                    pkg.split(",").map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: "any",
                    sample.lowercase(Locale.getDefault())
                )
                Text(
                    if (ok) "Match \u2013 this would create a reminder" else "No match",
                    color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (!canSave) {
                Text("Pick an app or enter at least one keyword to save.", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showPicker) {
        val savedPackages = pkg.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val savedLabels = appLabel.split(", ").map { it.trim() }
        val initialSelection = savedPackages.mapIndexed { i, p ->
            p to (if (savedLabels.size == savedPackages.size) savedLabels[i] else p)
        }
        AppPickerDialog(
            initialSelection = initialSelection,
            onDismiss = { showPicker = false },
            onConfirm = { chosen ->
                pkg = chosen.joinToString(",") { it.first }
                appLabel = chosen.joinToString(", ") { it.second }
                showPicker = false
            }
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MaterialTheme.colorScheme.primary)
}

private fun loadLaunchableApps(context: Context): List<Pair<String, String>> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(intent, 0)
        .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        .distinctBy { it.first }
        .filter { it.first != context.packageName }
        .sortedBy { it.second.lowercase(Locale.getDefault()) }
}

@Composable
private fun AppPickerDialog(
    initialSelection: List<Pair<String, String>>,
    onDismiss: () -> Unit,
    onConfirm: (List<Pair<String, String>>) -> Unit
) {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var query by remember { mutableStateOf("") }
    // Selected apps, package name to label. Apps picked earlier stay selected even if they are not in the list
    // (for example an app from a work profile).
    var selected by remember { mutableStateOf(initialSelection.toMap()) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { loadLaunchableApps(context) }
    }

    val listed = apps
    val extraSelected = if (listed == null) emptyList() else
        selected.filterKeys { key -> listed.none { it.first == key } }.toList()
    val filtered = listed?.filter {
        it.second.contains(query, ignoreCase = true) || it.first.contains(query, ignoreCase = true)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (selected.isEmpty()) "Choose apps (none = any app)" else "Choose apps (${selected.size} selected)")
        },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search apps") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                if (filtered == null) {
                    Text("Loading apps\u2026")
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                        item {
                            Text(
                                "Any app (clear selection)",
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selected = emptyMap() }
                                    .padding(vertical = 12.dp)
                            )
                        }
                        items(extraSelected, key = { "extra_" + it.first }) { app ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selected = selected - app.first }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                androidx.compose.material3.Checkbox(
                                    checked = true,
                                    onCheckedChange = { selected = selected - app.first }
                                )
                                Column {
                                    Text(app.second)
                                    Text(app.first, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        items(filtered, key = { it.first }) { app ->
                            val isChecked = selected.containsKey(app.first)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selected = if (isChecked) selected - app.first else selected + (app.first to app.second)
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                androidx.compose.material3.Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = {
                                        selected = if (isChecked) selected - app.first else selected + (app.first to app.second)
                                    }
                                )
                                Column {
                                    Text(app.second)
                                    Text(app.first, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selected.toList()) }) { Text("Done") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
