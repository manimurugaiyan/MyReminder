package com.example.myreminder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Shared progress and result of a screenshot import, so the screen, the service and notifications agree. */
object ImportCoordinator {

    sealed class State {
        object Idle : State()
        data class Running(val message: String, val startedAt: Long) : State()
        data class Ready(val count: Int, val note: String?) : State()
        data class Failed(val message: String) : State()
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    private const val FILE_NAME = "pending_import.json"
    const val DONE_NOTIFICATION_ID = 424243

    private fun file(context: Context) = File(context.applicationContext.filesDir, FILE_NAME)

    fun running(message: String) {
        val current = _state.value
        val started = if (current is State.Running) current.startedAt else System.currentTimeMillis()
        _state.value = State.Running(message, started)
    }

    fun fail(context: Context, message: String) {
        _state.value = State.Failed(message)
        postDoneNotification(context, "Screenshot import finished", message)
    }

    fun finish(context: Context, candidates: List<ImportCandidate>, note: String?) {
        val converters = Converters()
        val arr = JSONArray()
        candidates.forEach { c ->
            arr.put(
                JSONObject().apply {
                    put("title", c.title)
                    put("trigger", c.triggerTimeMillis ?: JSONObject.NULL)
                    put("repeat", converters.repeatRuleToJson(c.repeatRule))
                    put("place", c.placeName ?: JSONObject.NULL)
                    put("notes", JSONArray(c.notes))
                }
            )
        }
        try {
            file(context).writeText(JSONObject().put("candidates", arr).put("note", note ?: JSONObject.NULL).toString())
        } catch (_: Exception) {
        }
        _state.value = State.Ready(candidates.size, note)
        postDoneNotification(
            context,
            "Screenshot import ready",
            "Found ${candidates.size} reminder${if (candidates.size == 1) "" else "s"}. Tap to review and save."
        )
    }

    /** Picks up a finished import left over from before the app was closed. */
    fun restoreIfPending(context: Context) {
        if (_state.value !is State.Idle) return
        val f = file(context)
        if (!f.exists()) return
        try {
            val root = JSONObject(f.readText())
            val count = root.optJSONArray("candidates")?.length() ?: 0
            if (count > 0) _state.value = State.Ready(count, root.optString("note").takeIf { it.isNotBlank() && it != "null" })
        } catch (_: Exception) {
            f.delete()
        }
    }

    /** Returns the finished candidates once, clears them, and returns the screen to normal. */
    fun consume(context: Context): Pair<List<ImportCandidate>, String?> {
        val converters = Converters()
        val out = mutableListOf<ImportCandidate>()
        var note: String? = null
        val f = file(context)
        try {
            if (f.exists()) {
                val root = JSONObject(f.readText())
                note = root.optString("note").takeIf { it.isNotBlank() && it != "null" }
                val arr = root.optJSONArray("candidates") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val notes = mutableListOf<String>()
                    o.optJSONArray("notes")?.let { n -> for (k in 0 until n.length()) notes.add(n.optString(k)) }
                    out.add(
                        ImportCandidate(
                            title = o.optString("title"),
                            triggerTimeMillis = if (o.isNull("trigger")) null else o.optLong("trigger"),
                            repeatRule = converters.jsonToRepeatRule(o.optString("repeat")),
                            placeName = if (o.isNull("place")) null else o.optString("place").takeIf { it.isNotBlank() },
                            notes = notes
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        f.delete()
        reset(context)
        return out to note
    }

    fun reset(context: Context) {
        _state.value = State.Idle
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)?.cancel(DONE_NOTIFICATION_ID)
    }

    fun cancel(context: Context) {
        ScreenshotImportService.stop(context)
        file(context).delete()
        reset(context)
    }

    private fun postDoneNotification(context: Context, title: String, text: String) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel("screenshot_import_done", "Screenshot import results", NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
            val open = PendingIntent.getActivity(
                context,
                DONE_NOTIFICATION_ID,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            nm.notify(
                DONE_NOTIFICATION_ID,
                NotificationCompat.Builder(context, "screenshot_import_done")
                    .setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setAutoCancel(true)
                    .setContentIntent(open)
                    .build()
            )
        } catch (_: Exception) {
        }
    }
}

/**
 * Reads screenshots in the background so the import keeps going when the app is closed or another app is open.
 * Uses Gemini when it is switched on, otherwise (or if it fails) reads the text on the phone.
 */
class ScreenshotImportService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val paths = intent?.getStringArrayListExtra(EXTRA_PATHS) ?: arrayListOf()
        startAsForeground("Reading your screenshots…")
        if (paths.isEmpty()) {
            ImportCoordinator.fail(applicationContext, "No images to read")
            stopSelf()
            return START_NOT_STICKY
        }
        job?.cancel()
        job = scope.launch { runImport(paths) }
        return START_NOT_STICKY
    }

    private fun startAsForeground(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Screenshot import", NotificationManager.IMPORTANCE_LOW).apply {
                    setSound(null, null)
                    enableVibration(false)
                }
            )
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle("Importing reminders")
            .setContentText(text)
            .setProgress(0, 0, true)
            .setOngoing(true)
            .setSilent(true)
            .setLocalOnly(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(text: String) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(
                NOTIFICATION_ID,
                NotificationCompat.Builder(this, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_popup_sync)
                    .setContentTitle("Importing reminders")
                    .setContentText(text)
                    .setProgress(0, 0, true)
                    .setOngoing(true)
                    .setSilent(true)
                    .setLocalOnly(true)
                    .build()
            )
        } catch (_: Exception) {
        }
    }

    private suspend fun runImport(paths: List<String>) {
        val ctx = applicationContext
        val uris: List<Uri> = paths.map { Uri.fromFile(File(it)) }
        ImportDebugLog.clear(ctx)
        ImportDebugLog.append(ctx, "START", "paths=${paths.size}, aiEnabled=${AiImport.isEnabled(ctx)}, model=${AiImport.model(ctx)}")
        try {
            val useAi = AiImport.isEnabled(ctx)
            val firstStep = if (useAi) "Reading with Google Gemini (can take about a minute)…" else "Reading the text on the phone…"
            ImportCoordinator.running(firstStep)
            updateNotification(firstStep)

            var candidates: List<ImportCandidate> = emptyList()
            var aiMessage: String? = null
            if (useAi) {
                val ai = AiImport.extract(ctx, uris, System.currentTimeMillis())
                candidates = ai.candidates
                aiMessage = ai.error
                ImportDebugLog.append(ctx, "AI", "count=${candidates.size}, error=${aiMessage ?: "none"}")
            }
            if (candidates.isEmpty()) {
                if (useAi) {
                    ImportCoordinator.running("Reading the text on the phone…")
                    updateNotification("Reading the text on the phone…")
                }
                val local = mutableListOf<ImportCandidate>()
                for ((idx, u) in uris.withIndex()) {
                    val lines = ReminderImporter.ocrVisualLines(ctx, u)
                    ImportDebugLog.append(ctx, "OCR", "uri#$idx lines=${lines.size} sample=${lines.take(8).joinToString(" | ")}")
                    val parsed = LocalScreenshotReader.read(lines)
                    ImportDebugLog.append(ctx, "LOCAL", "uri#$idx candidates=${parsed.size}")
                    local += parsed
                }
                candidates = local
                if (candidates.isEmpty()) {
                    candidates = ReminderImporter.extractRemindersFromScreenshots(ctx, uris)
                        .map { ImportCandidate(it.title, it.triggerTimeMillis, it.repeatRule) }
                }
            }
            val note = if (aiMessage != null && candidates.isNotEmpty()) "AI partial result ($aiMessage)" else aiMessage?.let { "AI reading unavailable ($it). Used on-device reading instead." }
            if (candidates.isEmpty()) {
                ImportCoordinator.fail(ctx, "No reminders were detected in the screenshots." + (note?.let { " $it" } ?: ""))
            } else {
                ImportDebugLog.append(ctx, "FINISH", "total=${candidates.size}, note=${note ?: "none"}")
                candidates.take(40).forEachIndexed { i, c ->
                    ImportDebugLog.append(ctx, "CAND", "#$i title=\"${c.title}\" trigger=${c.triggerTimeMillis} repeat=${c.repeatRule.unit}:${c.repeatRule.interval}:${c.repeatRule.weekDays}")
                }
                ImportCoordinator.finish(ctx, candidates, note)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ImportCoordinator.fail(ctx, e.localizedMessage ?: "The import failed")
        } finally {
            paths.forEach { runCatching { File(it).delete() } }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onDestroy() {
        job?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "screenshot_import_progress"
        private const val NOTIFICATION_ID = 424244
        const val EXTRA_PATHS = "extra_paths"

        fun start(context: Context, paths: List<String>): Boolean {
            return try {
                val intent = Intent(context, ScreenshotImportService::class.java)
                    .putStringArrayListExtra(EXTRA_PATHS, ArrayList(paths))
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (_: Exception) {
                false
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, ScreenshotImportService::class.java))
            } catch (_: Exception) {
            }
        }
    }
}
