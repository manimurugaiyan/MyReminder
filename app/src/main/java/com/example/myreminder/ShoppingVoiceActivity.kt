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

/** Voice popup shown over the current screen. It has no screen of its own. */
class ShoppingVoiceActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val typed = intent.getStringExtra(EXTRA_TEXT)
        val fresh = savedInstanceState == null
        setContent {
            MaterialTheme(colorScheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()) {
                ShoppingVoice(typed, fresh, ::finish)
            }
        }
    }

    companion object {
        const val EXTRA_TEXT = "shopping_text"
    }
}

private suspend fun shoppingCategoryId(dao: ReminderDao): Long =
    dao.getAllCategoriesSync().firstOrNull { it.name.equals("Shopping", ignoreCase = true) }?.id
        ?: dao.insertCategory(CategoryEntity(name = "Shopping", colorHex = 0xFF8E24AA, iconType = "CHECK"))

@Composable
private fun ShoppingVoice(typed: String?, fresh: Boolean, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dao = remember { ReminderDatabase.getInstance(context).reminderDao() }
    val converters = remember { Converters() }
    var pending by remember { mutableStateOf<ShopCommand?>(null) }
    var shops by remember { mutableStateOf(emptyList<String>()) }

    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()

    suspend fun currentLists(): List<ReminderEntity> {
        val id = shoppingCategoryId(dao)
        return dao.getActiveReminders().first().filter { it.categoryId == id }
    }

    fun understand(text: String) {
        pending = null
        scope.launch {
            val lists = currentLists()
            shops = lists.map { it.title }
            pending = ShoppingVoiceHelper.parse(context, text, lists)
        }
    }

    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val heard = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (heard.isNullOrBlank()) onDone() else understand(heard)
    }

    LaunchedEffect(Unit) {
        if (typed != null) understand(typed)
        else if (fresh) {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PROMPT, "e.g. Buy milk from Walmart")
            runCatching { voice.launch(intent) }.onFailure { toast("Voice input is not available"); onDone() }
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
            onDone()
        }
    }

    pending?.let { cmd ->
        ConfirmDialog(cmd, shops, onDone, { understand(it) }) {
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
