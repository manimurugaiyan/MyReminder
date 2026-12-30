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

    var listening by remember { mutableStateOf(typed == null && fresh) }

    LaunchedEffect(Unit) { if (typed != null) understand(typed) }
    if (listening) SilentListening(onText = { listening = false; understand(it) }, onCancel = onDone)

    // Adds to the shop's reminder, or creates it. A bought item said again is unticked.
    fun apply(cmd: ShopCommand) {
        scope.launch {
            val list = currentLists().firstOrNull { shopKey(it.title) == shopKey(cmd.shop) }
            val wanted = cmd.items.map { shopKey(it) }.toSet()
            val old = list?.getChecklistItems().orEmpty()
            val kept = old.map { if (shopKey(it.text) in wanted) it.copy(isChecked = false) else it }
            val added = cmd.items.distinctBy { shopKey(it) }
                .filter { item -> old.none { shopKey(it.text) == shopKey(item) } }
                .map { ChecklistItem(text = it) }
            // ChecklistItem ids must be unique so each box ticks on its own.
            val json = converters.checklistToJson(kept + added)
            withContext(Dispatchers.IO) {
                if (list == null) {
                    dao.insertReminder(ReminderEntity(title = cmd.shop, categoryId = shoppingCategoryId(dao), checklistJson = json, placeName = cmd.shop))
                } else {
                    dao.updateReminder(list.copy(checklistJson = json, lastModifiedMillis = System.currentTimeMillis()))
                }
            }
            ReminderWidgetProvider.notifyAllWidgets(context)
            toast("Saved to ${cmd.shop}")
            ShoppingGeo.syncInBackground(context)
            onDone()
        }
    }

    pending?.let { cmd ->
        ConfirmDialog(cmd, shops, onDone) {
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
    onSave: (ShopCommand) -> Unit
) {
    var shop by remember(command) { mutableStateOf(command.shop) }
    var items by remember(command) { mutableStateOf(command.items.joinToString("\n")) }
    val list = items.split("\n", ",").map { it.trim() }.filter { it.isNotEmpty() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add items") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("“${command.heard}”" + if (command.usedAi) "" else " (read offline)",
                    style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(shop, { shop = it }, label = { Text("Shop") }, singleLine = true)
                shops.chunked(2).forEach { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        pair.forEach { s -> SuggestionChip({ shop = s }, label = { Text(s) }) }
                    }
                }
                OutlinedTextField(items, { items = it }, label = { Text("New items (one per line)") }, minLines = 3)
            }
        },
        confirmButton = {
            TextButton(
                enabled = shop.isNotBlank() && list.isNotEmpty(),
                onClick = { onSave(command.copy(shop = shop.trim(), items = list)) }
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
