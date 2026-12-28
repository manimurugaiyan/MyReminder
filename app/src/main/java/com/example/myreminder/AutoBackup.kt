package com.example.myreminder

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Automatic backups: saves the same JSON file as "Export backup" into a folder the user picks
 * (so it survives an uninstall) and keeps the newest few copies.
 * A backup is checked whenever the app opens and whenever a reminder fires.
 */
object AutoBackup {
    private const val PREFS = "myreminder_auto_backup"
    private const val KEY_FREQ_DAYS = "freq_days"
    private const val KEY_TREE_URI = "tree_uri"
    private const val KEY_LAST_MILLIS = "last_millis"
    private const val KEY_LAST_STATUS = "last_status"
    private const val KEEP_COUNT = 7
    private const val FILE_PREFIX = "MyReminder-auto-backup-"
    private val running = AtomicBoolean(false)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 0 = off, 1 = daily, 7 = weekly. */
    fun frequencyDays(context: Context): Int = prefs(context).getInt(KEY_FREQ_DAYS, 0)

    fun setFrequencyDays(context: Context, days: Int) {
        prefs(context).edit().putInt(KEY_FREQ_DAYS, days).apply()
    }

    fun treeUri(context: Context): Uri? =
        prefs(context).getString(KEY_TREE_URI, null)?.let { runCatching { Uri.parse(it) }.getOrNull() }

    fun setTreeUri(context: Context, uri: Uri?) {
        prefs(context).edit().putString(KEY_TREE_URI, uri?.toString()).apply()
    }

    fun lastBackupMillis(context: Context): Long = prefs(context).getLong(KEY_LAST_MILLIS, 0L)

    fun isConfigured(context: Context): Boolean = frequencyDays(context) > 0 && treeUri(context) != null

    fun statusText(context: Context): String {
        val last = lastBackupMillis(context)
        val status = prefs(context).getString(KEY_LAST_STATUS, null)
        return when {
            status != null -> status
            last > 0L -> "Last backup: " + SimpleDateFormat("MMM d, yyyy h:mm a", Locale.getDefault()).format(Date(last))
            else -> "No backup yet"
        }
    }

    fun folderDisplayName(context: Context): String? {
        val uri = treeUri(context) ?: return null
        return Uri.decode(uri.lastPathSegment ?: uri.toString())
    }

    fun isDue(context: Context): Boolean {
        if (!isConfigured(context)) return false
        val intervalMs = frequencyDays(context) * 86_400_000L - 3_600_000L
        return System.currentTimeMillis() - lastBackupMillis(context) >= intervalMs
    }

    /** Starts a background backup if one is due. Safe to call often. */
    fun runIfDue(context: Context) {
        if (!isDue(context)) return
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch { runBackupNow(appContext) }
    }

    suspend fun buildBackupJson(context: Context): Pair<JSONObject, Int> {
        val dao = ReminderDatabase.getInstance(context).reminderDao()
        val active = dao.getActiveRemindersSync()
        val completed = dao.getCompletedReminders().first()
        val deleted = dao.getDeletedReminders().first()
        val all = active + completed + deleted
        val arr = JSONArray()
        all.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("title", item.title)
                    put("checklistJson", item.checklistJson)
                    put("triggerTimeMillis", item.triggerTimeMillis ?: JSONObject.NULL)
                    put("isAllDay", item.isAllDay)
                    put("repeatRuleJson", item.repeatRuleJson)
                    put("placeName", item.placeName ?: JSONObject.NULL)
                    put("categoryId", item.categoryId)
                    put("alertStrength", item.alertStrength)
                    put("bypassDnd", item.bypassDnd)
                    put("alertLeadsCsv", item.alertLeadsCsv ?: JSONObject.NULL)
                    put("isStarred", item.isStarred)
                    put("isCompleted", item.isCompleted)
                    put("completedAtMillis", item.completedAtMillis ?: JSONObject.NULL)
                    put("isDeleted", item.isDeleted)
                    put("deletedAtMillis", item.deletedAtMillis ?: JSONObject.NULL)
                }
            )
        }
        val rulesArr = JSONArray()
        NotificationRuleStore.load(context).forEach { rulesArr.put(notificationRuleToJson(it)) }
        val prefsJson = AlertPreferences.toJson(context)
        val aiImportJson = JSONObject().apply {
            put("enabled", AiImport.isSwitchedOn(context))
            put("gemini_api_key", AiImport.apiKey(context))
            put("gemini_model", AiImport.model(context))
        }
        val autoBackupJson = JSONObject().apply {
            put("freq_days", frequencyDays(context))
            put("tree_uri", treeUri(context)?.toString() ?: JSONObject.NULL)
        }
        val ruleLogsArr = RuleLog.exportJsonArray(context)
        val reminderLogsArr = ReminderLog.exportJsonArray(context)
        val root = JSONObject().apply {
            put("version", 5)
            put("exportedAtMillis", System.currentTimeMillis())
            put("reminders", arr)
            put("notificationRules", rulesArr)
            put("preferences", prefsJson)
            put("settings", prefsJson)
            put("aiImport", aiImportJson)
            put("autoBackup", autoBackupJson)
            put("ruleLogs", ruleLogsArr)
            put("reminderLogs", reminderLogsArr)
        }
        return root to all.size
    }

    /** Writes a backup now. Returns a short message describing the result. */
    suspend fun runBackupNow(context: Context): String = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val tree = treeUri(appContext)
        if (tree == null) {
            return@withContext "Choose a backup folder first"
        }
        if (!running.compareAndSet(false, true)) {
            return@withContext "A backup is already running"
        }
        try {
            val (root, count) = buildBackupJson(appContext)
            val resolver = appContext.contentResolver
            val treeDocId = DocumentsContract.getTreeDocumentId(tree)
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, treeDocId)
            val name = FILE_PREFIX +
                SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date()) + ".json"
            val created = DocumentsContract.createDocument(resolver, parent, "application/json", name)
                ?: error("The folder did not accept the file")
            resolver.openOutputStream(created, "w")?.use { out ->
                out.write(root.toString(2).toByteArray(Charsets.UTF_8))
            } ?: error("Could not write to the folder")
            trimOldBackups(appContext, tree, treeDocId)

            val now = System.currentTimeMillis()
            val message = "Last backup: " +
                SimpleDateFormat("MMM d, yyyy h:mm a", Locale.getDefault()).format(Date(now)) +
                " ($count reminders)"
            prefs(appContext).edit()
                .putLong(KEY_LAST_MILLIS, now)
                .putString(KEY_LAST_STATUS, message)
                .apply()
            message
        } catch (e: Exception) {
            val message = "Backup failed: ${e.localizedMessage ?: "unknown error"}. Check the folder."
            prefs(appContext).edit().putString(KEY_LAST_STATUS, message).apply()
            message
        } finally {
            running.set(false)
        }
    }

    private fun trimOldBackups(context: Context, tree: Uri, treeDocId: String) {
        try {
            val resolver = context.contentResolver
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeDocId)
            val found = mutableListOf<Pair<String, String>>()
            resolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME
                ),
                null,
                null,
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0) ?: continue
                    val displayName = cursor.getString(1) ?: continue
                    if (displayName.startsWith(FILE_PREFIX)) found.add(id to displayName)
                }
            }
            found.sortedByDescending { it.second }.drop(KEEP_COUNT).forEach { (id, _) ->
                runCatching {
                    DocumentsContract.deleteDocument(
                        resolver,
                        DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    )
                }
            }
        } catch (_: Exception) {
        }
    }
}

/** Settings block for automatic backups. [onPickFolder] opens the system folder picker. */
@Composable
fun AutoBackupSettings(refreshKey: Int, onPickFolder: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var freq by remember(refreshKey) { mutableIntStateOf(AutoBackup.frequencyDays(context)) }
    var status by remember(refreshKey) { mutableStateOf(AutoBackup.statusText(context)) }
    val folderName = remember(refreshKey) { AutoBackup.folderDisplayName(context) }

    Column {
        Text("Automatic backup", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AccentBlue)
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            "Saves reminders, rules and settings to a folder you choose, so they survive an uninstall. The newest 7 copies are kept.",
            fontSize = 12.sp,
            color = TextSecondary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0 to "Off", 1 to "Daily", 7 to "Weekly").forEach { (days, label) ->
                FilterChip(
                    selected = freq == days,
                    onClick = {
                        freq = days
                        AutoBackup.setFrequencyDays(context, days)
                    },
                    label = { Text(label, fontSize = 12.sp) }
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedButton(onClick = onPickFolder, modifier = Modifier.fillMaxWidth()) {
            Text(if (folderName == null) "Choose backup folder" else "Folder: $folderName", color = AccentBlue)
        }
        if (freq > 0 && folderName == null) {
            Text("Choose a folder to start automatic backups.", fontSize = 12.sp, color = PastTimeOrange)
        }
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedButton(
            onClick = {
                scope.launch {
                    val message = AutoBackup.runBackupNow(context)
                    status = AutoBackup.statusText(context)
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Back up now", color = AccentBlue)
        }
        Text(status, fontSize = 12.sp, color = TextSecondary)
    }
}
