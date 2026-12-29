@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.example.myreminder

import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ShoppingActivity : ComponentActivity() {
    private var voiceRequest by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) voiceRequest = intent.getBooleanExtra(EXTRA_VOICE, false)
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                ShoppingScreen(voiceRequest, { voiceRequest = false }, ::finish)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_VOICE, false)) voiceRequest = true
    }

    companion object {
        const val EXTRA_VOICE = "shopping_voice"
    }
}

private suspend fun shoppingCategoryId(dao: ReminderDao): Long =
    dao.getAllCategoriesSync().firstOrNull { it.name.equals("Shopping", ignoreCase = true) }?.id
        ?: dao.insertCategory(CategoryEntity(name = "Shopping", colorHex = 0xFF8E24AA, iconType = "CHECK"))

@Composable
private fun ShoppingScreen(voiceRequest: Boolean, onVoiceHandled: () -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { ReminderDatabase.getInstance(context).reminderDao() }
    val converters = remember { Converters() }
    val active by remember { dao.getActiveReminders() }.collectAsState(initial = emptyList())
    val categories by remember { dao.getAllCategories() }.collectAsState(initial = emptyList())
    val categoryId = categories.firstOrNull { it.name.equals("Shopping", ignoreCase = true) }?.id
    val lists = active.filter { it.categoryId == categoryId }
    var pending by remember { mutableStateOf<ShopCommand?>(null) }
    var thinking by remember { mutableStateOf(false) }

    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

    // Read from the database, so a widget launch never parses against a not-yet-loaded list.
    suspend fun currentLists(): List<ReminderEntity> {
        val id = shoppingCategoryId(dao)
        return dao.getActiveReminders().first().filter { it.categoryId == id }
    }

    fun understand(text: String) {
        scope.launch {
            thinking = true
            pending = ShoppingVoiceHelper.parse(context, text, currentLists())
            thinking = false
        }
    }

    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { understand(it) }
    }

    fun listen() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "e.g. Buy milk from Walmart")
        runCatching { voice.launch(intent) }.onFailure { toast("Voice input is not available") }
    }

    LaunchedEffect(voiceRequest) {
        if (voiceRequest) {
            onVoiceHandled()
            listen()
        }
    }

    suspend fun persist(reminder: ReminderEntity) {
        withContext(Dispatchers.IO) { dao.updateReminder(reminder.copy(lastModifiedMillis = System.currentTimeMillis())) }
        ReminderWidgetProvider.notifyAllWidgets(context)
    }

    suspend fun recycle(list: ReminderEntity) {
        val items = list.getChecklistItems().map { it.copy(isChecked = true) }
        persist(list.copy(
            checklistJson = converters.checklistToJson(items),
            isDeleted = true,
            deletedAtMillis = System.currentTimeMillis()
        ))
        AlarmScheduler.cancelReminder(context, list.id)
        toast("${list.title} moved to Recycle")
    }

    fun apply(cmd: ShopCommand) {
        scope.launch {
            val list = currentLists().firstOrNull { shopKey(it.title) == shopKey(cmd.shop) }
            val wanted = cmd.items.map { shopKey(it) }.toSet()
            val old = list?.getChecklistItems().orEmpty()
            val matched = old.count { shopKey(it.text) in wanted }
            when {
                cmd.action == ShopAction.ADD -> {
                    // Re-adding a bought item unticks it instead of duplicating it.
                    val kept = old.map { if (shopKey(it.text) in wanted) it.copy(isChecked = false) else it }
                    val added = cmd.items.distinctBy { shopKey(it) }
                        .filter { item -> old.none { shopKey(it.text) == shopKey(item) } }
                        .map { ChecklistItem(text = it) }
                    val json = converters.checklistToJson(kept + added)
                    if (list == null) {
                        dao.insertReminder(ReminderEntity(title = cmd.shop, categoryId = shoppingCategoryId(dao), checklistJson = json))
                        ReminderWidgetProvider.notifyAllWidgets(context)
                    } else persist(list.copy(checklistJson = json))
                    toast("Saved to ${cmd.shop}")
                }
                list == null -> toast("No list named ${cmd.shop}")
                cmd.action == ShopAction.COMPLETE -> recycle(list)
                matched == 0 -> toast("No matching items in ${list.title}")
                else -> {
                    val updated = if (cmd.action == ShopAction.REMOVE) old.filterNot { shopKey(it.text) in wanted }
                        else old.map { if (shopKey(it.text) in wanted) it.copy(isChecked = true) else it }
                    persist(list.copy(checklistJson = converters.checklistToJson(updated)))
                    toast("Updated ${list.title}")
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Shopping") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Default.Close, "Close") } },
                actions = {
                    TextButton(onClick = { pending = ShopCommand(ShopAction.ADD, "", emptyList()) }) { Text("+ New shop") }
                }
            )
        },
        floatingActionButton = { FloatingActionButton(onClick = { listen() }) { Icon(Icons.Default.Mic, "Speak") } }
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (thinking) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (lists.isEmpty()) item { Text("No shopping lists yet. Tap the mic or + New shop.") }
            items(lists, key = { it.id }) { list ->
                var open by remember { mutableStateOf(true) }
                val entries = list.getChecklistItems()
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { open = !open }, modifier = Modifier.weight(1f)) {
                                Text(
                                    "${if (open) "▾" else "▸"} ${list.title} (${entries.count { !it.isChecked }} left)",
                                    Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleMedium
                                )
                            }
                            IconButton(onClick = {
                                context.startActivity(
                                    Intent(context, MainActivity::class.java)
                                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                                        .putExtra(ReminderWidgetProvider.EXTRA_WIDGET_ACTION, ReminderWidgetProvider.ACTION_OPEN_DETAIL)
                                        .putExtra(ReminderWidgetProvider.EXTRA_REMINDER_ID, list.id)
                                )
                            }) { Icon(Icons.Default.Notifications, "Reminder options") }
                        }
                        if (open) {
                            entries.forEach { entry ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(entry.isChecked, onCheckedChange = { checked ->
                                        scope.launch {
                                            persist(list.copy(checklistJson = converters.checklistToJson(
                                                entries.map { if (it.id == entry.id) it.copy(isChecked = checked) else it })))
                                        }
                                    })
                                    Text(entry.text, Modifier.weight(1f),
                                        textDecoration = if (entry.isChecked) TextDecoration.LineThrough else null)
                                    IconButton(onClick = {
                                        scope.launch {
                                            persist(list.copy(checklistJson = converters.checklistToJson(entries.filter { it.id != entry.id })))
                                        }
                                    }) { Icon(Icons.Default.Close, "Delete item") }
                                }
                            }
                            Row {
                                TextButton(onClick = { pending = ShopCommand(ShopAction.ADD, list.title, emptyList()) }) { Text("+ Item") }
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = { scope.launch { recycle(list) } }) { Text("All purchased") }
                            }
                        }
                    }
                }
            }
        }
    }

    pending?.let { cmd ->
        ConfirmDialog(cmd, lists.map { it.title }, { pending = null }, { understand(it) }) {
            pending = null
            apply(it)
        }
    }
}

@Composable
private fun ConfirmDialog(
    command: ShopCommand,
    shops: List<String>,
    onDismiss: () -> Unit,
    onReparse: (String) -> Unit,
    onSave: (ShopCommand) -> Unit
) {
    var heard by remember(command) { mutableStateOf(command.heard) }
    var action by remember(command) { mutableStateOf(command.action) }
    var shop by remember(command) { mutableStateOf(command.shop) }
    var items by remember(command) { mutableStateOf(command.items.joinToString("\n")) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Check before saving") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (command.heard.isNotBlank()) {
                    OutlinedTextField(heard, { heard = it }, label = { Text("You said") })
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (command.usedAi) "Read by AI" else "Read offline", style = MaterialTheme.typography.labelSmall)
                        TextButton(onClick = { onReparse(heard) }) { Text("Re-read my edit") }
                    }
                }
                ShopAction.values().toList().chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { a -> FilterChip(action == a, { action = a }, label = { Text(a.label) }) }
                    }
                }
                OutlinedTextField(shop, { shop = it }, label = { Text("Shop") }, singleLine = true)
                shops.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { s -> SuggestionChip({ shop = s }, label = { Text(s) }) }
                    }
                }
                if (action != ShopAction.COMPLETE) {
                    OutlinedTextField(items, { items = it }, label = { Text("Items (one per line)") }, minLines = 3)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = shop.isNotBlank(),
                onClick = {
                    val list = items.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
                    onSave(command.copy(action = action, shop = shop.trim(), items = list))
                }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
