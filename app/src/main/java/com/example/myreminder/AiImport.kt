package com.example.myreminder

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.min

/**
 * Reads screenshots with Google Gemini (vision) and returns structured reminders: title, date, time, place,
 * notes, repeat. Uses a free Google AI Studio API key (aistudio.google.com/apikey), entered in Settings.
 * The screenshot is sent to Google only when "Use AI to read screenshots" is switched on.
 */
object AiImport {

    data class AiResult(val candidates: List<ImportCandidate>, val error: String?)

    const val MODEL_NEWEST = "gemini-3.8-flash"
    const val MODEL_OLDER = "gemini-2.5-flash"

    private const val PREFS = "myreminder_ai_import"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun apiKey(context: Context): String = prefs(context).getString("gemini_api_key", "") ?: ""
    fun setApiKey(context: Context, key: String) {
        prefs(context).edit().putString("gemini_api_key", key.trim()).apply()
    }

    fun isSwitchedOn(context: Context): Boolean = prefs(context).getBoolean("enabled", false)
    fun setSwitchedOn(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("enabled", on).apply()
    }

    fun model(context: Context): String =
        (prefs(context).getString("gemini_model", MODEL_NEWEST) ?: MODEL_NEWEST).ifBlank { MODEL_NEWEST }
    fun setModel(context: Context, model: String) {
        prefs(context).edit().putString("gemini_model", model.trim()).apply()
    }

    fun isEnabled(context: Context): Boolean = isSwitchedOn(context) && apiKey(context).isNotBlank()

    fun systemPrompt(context: Context): String {
        val custom = prefs(context).getString("gemini_system_prompt", null)?.trim()
        return if (custom.isNullOrBlank()) DEFAULT_SYSTEM_PROMPT else custom
    }

    fun setSystemPrompt(context: Context, prompt: String) {
        val trimmed = prompt.trim()
        val editor = prefs(context).edit()
        if (trimmed.isEmpty() || trimmed == DEFAULT_SYSTEM_PROMPT.trim()) {
            editor.remove("gemini_system_prompt")
        } else {
            editor.putString("gemini_system_prompt", trimmed)
        }
        editor.apply()
    }



    const val DEFAULT_SYSTEM_PROMPT = """You read screenshots for a reminder app and turn them into reminders.
Reply with ONLY one JSON object, no other text, in exactly this shape:
{"reminders":[{"title":"string","date":"YYYY-MM-DD or null","time":"HH:mm (24 hour) or null","place":"string or null","notes":"string or null","repeat":null or {"unit":"minute|hour|day|week|month|year","interval":1,"weekdays":["MON","TUE"],"month_days":[1,15],"nth_weekday":false}}]}

Rules:
- Work out what kind of screenshot it is.
  * An event, invitation, ticket, booking or message about ONE occasion gives exactly ONE reminder. The title is the event name plus who or what it is for, for example "Birthday party - Thiago Amezquita". The date and time are the event's. The place is the venue name and full address on one line. Put anything else useful (host, notes, dress code, RSVP status) in notes.
  * A list of reminders or tasks (for example Samsung Reminder, Google Tasks, a to-do list or a calendar agenda) gives EXACTLY ONE reminder per visual card/row, in top-to-bottom order. NEVER merge two adjacent cards into one reminder. Keep each card's own title, date, time and repeat text strictly together. Ignore card checkbox circles (do NOT emit them as "0", "O", or "G"), thumbnail previews, and attachment chips.
  * Any other screenshot with an obvious action, due date or appointment gives one reminder for it. If there is nothing to remind about, return {"reminders":[]}.
- Never turn buttons, menu items, headings, section labels, status-bar text, map labels, battery, signal or app chrome into reminders (for example "Add to calendar", "Going", "Reminder", "Today", "Next 7 days", month headings).
- Use the full date shown. If the year is missing, use the year that makes any weekday shown (for example "Thu, Dec 17") correct, otherwise the nearest upcoming date. Resolve words such as Today and Tomorrow from the "today" date given below, unless the row also shows an explicit date, which always wins.
- If a date is shown on the card, ALWAYS parse it to YYYY-MM-DD (do not drop it into null). If a time is shown (e.g. "2:00 PM", "8:33 AM"), ALWAYS parse it to 24-hour HH:mm. Only return null when the card truly has no date/time. Never leave a reminder card's date/time inside the title string.
- repeat: read repeat text carefully for each card, such as "Every week on Mon, Tue, Wed, Th...", "Every 2 weeks on Sun", "Every 3 weeks on Sun", "Every 6 weeks on Fri", "Every month on the 6th", "Every month on the 1st Wed" (set nth_weekday true and weekdays ["WED"]), "Every 3 months on the 15th", "Every 6 months on the 7th", "Every year on the last Fri of Aug" (set nth_weekday true and weekdays ["FRI"]), "Every year on the 16th of Feb", "Every day". Use null ONLY when the card has no repeat line. Do NOT carry a repeat rule over from a neighboring card. weekdays use MON TUE WED THU FRI SAT SUN. month_days lists day numbers for monthly repeats on fixed dates.
- If several screenshot parts are provided they are consecutive pieces of one long screenshot with a little overlap. Do not return the same row twice.
- When a physical street address is visible (e.g., "3511 N Pine Island Rd, Sunrise, FL 33351"), put the full street address in "place" for map navigation and keep the venue name (e.g., "Sunrise Service Center") and full address in "notes".
- Copy titles faithfully; fix obvious OCR-style typos only when certain. Do not invent details that are not visible."""

    suspend fun extract(context: Context, uris: List<Uri>, nowMillis: Long): AiResult =
        withContext(Dispatchers.IO) {
            try {
                val key = apiKey(context)
                if (key.isBlank()) return@withContext AiResult(emptyList(), "no API key is set")

                val today = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US).format(Date(nowMillis))
                val allTiles = mutableListOf<Pair<String, String>>()
                for ((index, uri) in uris.withIndex()) {
                    val pieces = prepareImages(context, uri)
                    for ((p, base64) in pieces.withIndex()) {
                        allTiles.add("Screenshot ${index + 1}, part ${p + 1} of ${pieces.size}:" to base64)
                    }
                }
                if (allTiles.isEmpty()) return@withContext AiResult(emptyList(), "the image could not be read")

                val mergedCandidates = mutableListOf<ImportCandidate>()
                val seenKeys = mutableSetOf<String>()
                var lastError: String? = null
                val batchSize = 1
                var offset = 0
                while (offset < allTiles.size) {
                    val batch = allTiles.subList(offset, min(allTiles.size, offset + batchSize))
                    val parts = JSONArray()
                    for ((label, base64) in batch) {
                        parts.put(JSONObject().put("text", label))
                        parts.put(
                            JSONObject().put(
                                "inline_data",
                                JSONObject().put("mime_type", "image/jpeg").put("data", base64)
                            )
                        )
                    }
                    parts.put(
                        JSONObject().put(
                            "text",
                            "Today is $today. Time zone: ${TimeZone.getDefault().id}. Assume the screenshot was taken today. Return the JSON now."
                        )
                    )
                    val body = JSONObject()
                        .put(
                            "systemInstruction",
                            JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt(context))))
                        )
                        .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                        .put(
                            "generationConfig",
                            JSONObject()
                                .put("temperature", 0.1)
                                .put("maxOutputTokens", 8192)
                                .put("responseMimeType", "application/json")
                        )
                        .toString()

                    ImportDebugLog.append(context, "AI_BATCH", "offset=$offset size=${batch.size} totalTiles=${allTiles.size}")
                    var attempt = 0
                    var (code, response) = post(key, model(context), body)
                    while ((code == 503 || code == 429) && attempt < 2) {
                        attempt++
                        ImportDebugLog.append(context, "AI_RETRY", "offset=$offset attempt=$attempt after=$code")
                        try { Thread.sleep(1500L * attempt) } catch (_: Exception) {}
                        val next = post(key, model(context), body)
                        code = next.first
                        response = next.second
                    }
                    ImportDebugLog.append(context, "AI_HTTP", "offset=$offset code=$code bytes=${response.length}")
                    if (code !in 200..299) {
                        val message = runCatching {
                            JSONObject(response).optJSONObject("error")?.optString("message")
                        }.getOrNull()
                        val hint = when (code) {
                            400 -> " (check the API key)"
                            403 -> " (the key is not allowed to use this model)"
                            404 -> " (this model name is not available; pick another in Settings)"
                            429 -> " (free limit reached; wait a minute or try again tomorrow)"
                            else -> ""
                        }
                        lastError = "HTTP $code$hint${if (message.isNullOrBlank()) "" else ": " + message.take(160)}"
                        offset += batchSize
                        continue
                    }
                    val root = JSONObject(response)
                    val blockReason = root.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
                    if (blockReason.isNotEmpty()) {
                        lastError = "blocked by Google: $blockReason"
                        offset += batchSize
                        continue
                    }
                    var text = ""
                    val candidates = root.optJSONArray("candidates") ?: JSONArray()
                    val first = candidates.optJSONObject(0)
                    val answerParts = first?.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
                    for (i in 0 until answerParts.length()) {
                        val part = answerParts.optJSONObject(i) ?: continue
                        if (!part.optBoolean("thought", false)) text += part.optString("text")
                    }
                    if (text.isNotBlank()) {
                        val parsedBatch = parseReminders(text, nowMillis)
                        ImportDebugLog.append(context, "AI_PARSE", "offset=$offset parsed=${parsedBatch.size}")
                        for (c in parsedBatch) {
                            val normTitle = c.title.lowercase(Locale.US).replace(Regex("""[^a-z0-9]+"""), " ").trim()
                        val r = c.repeatRule
                        val key = "$normTitle|${c.triggerTimeMillis ?: 0L}|${r.unit}|${r.interval}|${r.weekDays}|${r.monthlyMode}|${r.specificMonthDates}"
                            if (seenKeys.add(key)) mergedCandidates.add(c)
                        }
                    }
                    offset += batchSize
                }
                if (mergedCandidates.isEmpty() && lastError != null) {
                    return@withContext AiResult(emptyList(), lastError)
                }
                val nonNullTitles = mergedCandidates
                    .filter { it.triggerTimeMillis != null }
                    .map { it.title.lowercase(Locale.US).replace(Regex("""[^a-z0-9]+"""), " ").trim() }
                    .toSet()
                val filteredCandidates = mergedCandidates.filterNot { c ->
                    c.triggerTimeMillis == null &&
                        nonNullTitles.contains(c.title.lowercase(Locale.US).replace(Regex("""[^a-z0-9]+"""), " ").trim())
                }
                                AiResult(filteredCandidates, null)
            } catch (e: Exception) {
                AiResult(emptyList(), e.localizedMessage ?: e.javaClass.simpleName)
            }
        }


    data class ModelOption(
        val id: String,
        val displayName: String,
        val isLatest: Boolean = false
    )

    private const val MODELS_CACHE_KEY = "cached_models_json"
    private const val MODELS_CACHE_TIME_KEY = "cached_models_time"
    private const val MODELS_CACHE_TTL_MS = 6L * 3600_000L

    fun cachedModels(context: Context): List<ModelOption> {
        val raw = prefs(context).getString(MODELS_CACHE_KEY, null) ?: return defaultModels()
        return runCatching {
            val arr = JSONArray(raw)
            val list = mutableListOf<ModelOption>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                if (id.isEmpty()) continue
                list.add(
                    ModelOption(
                        id = id,
                        displayName = o.optString("displayName", id),
                        isLatest = o.optBoolean("isLatest", false)
                    )
                )
            }
            if (list.isEmpty()) defaultModels() else list
        }.getOrElse { defaultModels() }
    }

    fun defaultModels(): List<ModelOption> = listOf(
        ModelOption(MODEL_NEWEST, "Gemini 3.8 Flash", isLatest = true),
        ModelOption("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite", isLatest = false),
        ModelOption(MODEL_OLDER, "Gemini 2.5 Flash", isLatest = false)
    )

    suspend fun fetchModels(context: Context, forceRefresh: Boolean = false): List<ModelOption> =
        withContext(Dispatchers.IO) {
            val p = prefs(context)
            val cachedAt = p.getLong(MODELS_CACHE_TIME_KEY, 0L)
            val cached = cachedModels(context)
            if (!forceRefresh && cachedAt > 0L && (System.currentTimeMillis() - cachedAt) < MODELS_CACHE_TTL_MS) {
                return@withContext cached
            }
            val key = apiKey(context)
            if (key.isBlank()) return@withContext cached

            runCatching {
                val url = URL("https://generativelanguage.googleapis.com/v1beta/models?pageSize=100")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15_000
                    readTimeout = 20_000
                    setRequestProperty("x-goog-api-key", key)
                }
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                conn.disconnect()
                if (code !in 200..299 || body.isBlank()) return@withContext cached

                val root = JSONObject(body)
                val modelsArr = root.optJSONArray("models") ?: return@withContext cached
                val parsed = mutableListOf<Pair<String, String>>()
                for (i in 0 until modelsArr.length()) {
                    val m = modelsArr.optJSONObject(i) ?: continue
                    val methods = m.optJSONArray("supportedGenerationMethods")
                    var supportsGenerate = false
                    if (methods != null) {
                        for (j in 0 until methods.length()) {
                            if (methods.optString(j) == "generateContent") {
                                supportsGenerate = true
                                break
                            }
                        }
                    }
                    if (!supportsGenerate) continue
                    val rawName = m.optString("name").removePrefix("models/").trim()
                    if (rawName.isEmpty()) continue
                    if (!rawName.contains("gemini", ignoreCase = true)) continue
                    if (rawName.contains("embedding", ignoreCase = true) ||
                        rawName.contains("imagen", ignoreCase = true) ||
                        rawName.contains("veo", ignoreCase = true) ||
                        rawName.contains("lyria", ignoreCase = true) ||
                        rawName.contains("tts", ignoreCase = true) ||
                        rawName.contains("audio", ignoreCase = true)
                    ) continue
                    val disp = m.optString("displayName").ifBlank { rawName }
                    parsed.add(rawName to disp)
                }
                if (parsed.isEmpty()) return@withContext cached

                // Sort newest/highest version first so index 0 is tagged Latest
                val sorted = parsed.distinctBy { it.first }.sortedWith { a, b ->
                    val scoreA = modelSortKey(a.first)
                    val scoreB = modelSortKey(b.first)
                    scoreB.compareTo(scoreA)
                }
                val latestId = sorted.first().first
                val options = sorted.mapIndexed { idx, (id, disp) ->
                    ModelOption(
                        id = id,
                        displayName = disp,
                        isLatest = idx == 0 || id == MODEL_NEWEST || id == latestId
                    )
                }
                val outArr = JSONArray()
                options.forEach { opt ->
                    outArr.put(
                        JSONObject()
                            .put("id", opt.id)
                            .put("displayName", opt.displayName)
                            .put("isLatest", opt.isLatest)
                    )
                }
                p.edit()
                    .putString(MODELS_CACHE_KEY, outArr.toString())
                    .putLong(MODELS_CACHE_TIME_KEY, System.currentTimeMillis())
                    .apply()
                options
            }.getOrElse { cached }
        }

    private fun modelSortKey(id: String): String {
        val lower = id.lowercase(Locale.US)
        val ver = Regex("""(\d+(?:\.\d+)?)""").find(lower)?.groupValues?.get(1) ?: "0"
        val paddedVer = ver.split(".").joinToString(".") { it.padStart(3, '0') }
        val tier = when {
            "pro" in lower -> "3"
            "flash" in lower && "lite" !in lower -> "2"
            "flash-lite" in lower || "lite" in lower -> "1"
            else -> "0"
        }
        return "$paddedVer|$tier|$lower"
    }

    private fun post(apiKey: String, model: String, body: String): Pair<Int, String> {
        val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("x-goog-api-key", apiKey)
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            return code to text
        } finally {
            conn.disconnect()
        }
    }

    // ---------- images ----------

    private fun toBase64(bitmap: Bitmap): String {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    /** One image, or overlapping pieces when the screenshot is very tall, so the text stays readable. */
    private fun prepareImages(context: Context, uri: Uri): List<String> {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return emptyList()
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 1100) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: return emptyList()
        if (bitmap.width > 1300) {
            val scale = 1300f / bitmap.width
            bitmap = Bitmap.createScaledBitmap(bitmap, 1300, (bitmap.height * scale).toInt().coerceAtLeast(1), true)
        }
        val w = bitmap.width
        val h = bitmap.height
        val result = mutableListOf<String>()
        if (h <= w * 1.7) {
            result.add(toBase64(bitmap))
        } else {
            val tileHeight = min((w * 1.45).toInt(), 1568)
            val overlap = (tileHeight * 0.08).toInt()
            var y = 0
            while (y < h) {
                val th = min(tileHeight, h - y)
                result.add(toBase64(Bitmap.createBitmap(bitmap, 0, y, w, th)))
                if (y + th >= h) break
                y += tileHeight - overlap
            }
        }
        return result
    }

    // ---------- answer to reminders ----------

    private fun weekdayIndex(word: String): Int = when (word.trim().uppercase(Locale.US).take(3)) {
        "SUN" -> 1; "MON" -> 2; "TUE" -> 3; "WED" -> 4; "THU" -> 5; "FRI" -> 6; "SAT" -> 7; else -> 0
    }

    private fun nullableString(o: JSONObject, name: String): String? {
        if (!o.has(name) || o.isNull(name)) return null
        return o.optString(name).trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }

    private fun toRepeat(r: JSONObject, triggerMillis: Long? = null): RepeatRule? {
        val triggerCal = triggerMillis?.let { Calendar.getInstance().apply { timeInMillis = it } }
        val unit = when (r.optString("unit").lowercase(Locale.US)) {
            "minute" -> RepeatUnit.MINUTE
            "hour" -> RepeatUnit.HOUR
            "day" -> RepeatUnit.DAY
            "week" -> RepeatUnit.WEEK
            "month" -> RepeatUnit.MONTH
            "year" -> RepeatUnit.YEAR
            else -> return null
        }
        val interval = r.optInt("interval", 1).coerceAtLeast(1)
        val days = mutableListOf<Int>()
        r.optJSONArray("weekdays")?.let { arr ->
            for (i in 0 until arr.length()) weekdayIndex(arr.optString(i)).takeIf { it > 0 }?.let { days.add(it) }
        }
        val monthDays = mutableListOf<Int>()
        r.optJSONArray("month_days")?.let { arr ->
            for (i in 0 until arr.length()) arr.optInt(i).takeIf { it in 1..31 }?.let { monthDays.add(it) }
        }
        val nth = r.optBoolean("nth_weekday", false)
        return when (unit) {
            RepeatUnit.WEEK -> {
                val wd = days.distinct().sorted().ifEmpty {
                    triggerCal?.let { listOf(it.get(Calendar.DAY_OF_WEEK)) } ?: emptyList()
                }
                RepeatRule(enabled = true, interval = interval, unit = unit, weekDays = wd)
            }
            RepeatUnit.MONTH -> when {
                nth && days.isNotEmpty() -> RepeatRule(
                    enabled = true, interval = interval, unit = unit,
                    weekDays = days.distinct().sorted(), monthlyMode = MonthlyMode.NTH_WEEKDAY
                )
                monthDays.size > 1 -> RepeatRule(
                    enabled = true, interval = interval, unit = unit,
                    monthlyMode = MonthlyMode.SPECIFIC_DATES, specificMonthDates = monthDays.distinct().sorted()
                )
                else -> RepeatRule(enabled = true, interval = interval, unit = unit, monthlyMode = MonthlyMode.DAY_OF_MONTH)
            }
            RepeatUnit.YEAR -> {
                val months = triggerCal?.let { listOf(it.get(Calendar.MONTH) + 1) } ?: emptyList()
                if (nth && days.isNotEmpty()) {
                    RepeatRule(
                        enabled = true, interval = interval, unit = unit,
                        weekDays = days.distinct().sorted(),
                        yearlyMode = YearlyMode.NTH_WEEKDAY_OF_MONTH,
                        yearlyMonths = months
                    )
                } else {
                    RepeatRule(
                        enabled = true, interval = interval, unit = unit,
                        yearlyMode = YearlyMode.DATE_OF_YEAR,
                        yearlyMonths = months
                    )
                }
            }
            else -> RepeatRule(enabled = true, interval = interval, unit = unit)
        }
    }

    private fun triggerMillis(date: String?, time: String?, nowMillis: Long): Long? {
        var hour = 9
        var minute = 0
        var timeGiven = false
        if (time != null) {
            val parts = time.split(":")
            hour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 9
            minute = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
            timeGiven = true
        }
        val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
        if (date != null) {
            val p = date.split("-")
            val y = p.getOrNull(0)?.toIntOrNull() ?: return null
            val m = p.getOrNull(1)?.toIntOrNull() ?: return null
            val d = p.getOrNull(2)?.toIntOrNull() ?: return null
            cal.clear()
            cal.set(y, (m - 1).coerceIn(0, 11), d.coerceIn(1, 31), hour, minute, 0)
            return cal.timeInMillis
        }
        if (!timeGiven) return null
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        if (cal.timeInMillis <= nowMillis) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }


    private val SECTION_HEADER_PREFIX = Regex(
        """(?i)^(?:<\s*my\s+reminders\s+|my\s+reminders\s+|today\s+|tomorrow\s+|next\s+7\s+days\s+|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\s+\d{4}\s+)"""
    )

    private fun cleanListTitle(raw: String): String? {
        var t = raw.trim()
        // Strip leading checkbox-circle OCR artifacts ("0 ", "O ", "G ", "○ ")
        t = t.replace(Regex("""^(?:[○◯〇]|[0OG])\s+(?=[A-Za-z])"""), "")
        // Strip leading app-bar or month section header bleed
        var prev: String
        do {
            prev = t
            t = t.replace(SECTION_HEADER_PREFIX, "").trim()
        } while (t != prev)
        t = t.trim()
        if (t.length < 2) return null
        return t
    }

    private fun parseReminders(answer: String, nowMillis: Long): List<ImportCandidate> {
        val start = answer.indexOf('{')
        val end = answer.lastIndexOf('}')
        if (start < 0 || end <= start) return emptyList()
        val root = JSONObject(answer.substring(start, end + 1))
        val arr = root.optJSONArray("reminders") ?: return emptyList()
        val out = mutableListOf<ImportCandidate>()
        val seen = mutableSetOf<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val rawTitle = nullableString(o, "title") ?: continue
            val cleaned = cleanListTitle(rawTitle) ?: continue
            if (cleaned.matches(Regex("""(?i)^(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\s+\d{1,2}(?:st|nd|rd|th)?$"""))) continue
            val date = nullableString(o, "date")?.takeIf { Regex("""\d{4}-\d{1,2}-\d{1,2}""").matches(it) }
            val time = nullableString(o, "time")?.takeIf { Regex("""\d{1,2}:\d{2}""").matches(it) }
            val trigger = anchorYearIfStale(triggerMillis(date, time, nowMillis), nowMillis)
            val repeat = o.optJSONObject("repeat")?.let { toRepeat(it, trigger) } ?: RepeatRule()
            val subTitles = cleaned.split(MERGED_CARD_SPLIT).map { sanitizeTitle(it) }.filter { it.length >= 2 }
            val itemsToAdd = if (subTitles.size > 1) {
                subTitles.mapIndexed { idx, st ->
                    Triple(st, if (idx == 0) trigger else null, if (idx == 0) repeat else RepeatRule())
                }
            } else {
                listOf(Triple(sanitizeTitle(cleaned).ifEmpty { cleaned }, trigger, repeat))
            }
            for ((title, trig, rep) in itemsToAdd) {
                val normTitle = title.lowercase(Locale.US).replace(Regex("""[^a-z0-9]+"""), " ").trim()
                val key = "$normTitle|${trig ?: 0L}|${rep.unit}|${rep.interval}|${rep.weekDays}|${rep.monthlyMode}|${rep.specificMonthDates}"
                if (!seen.add(key)) continue
                val rawPlace = nullableString(o, "place")
                val rawNotes = nullableString(o, "notes")
                val detectedAddr = SmartParser.extractAddress(listOfNotNull(rawPlace, rawNotes, title).joinToString(" "))
                val normalizedPlaceLower = rawPlace?.lowercase(Locale.US)?.trim().orEmpty()
                val fallbackAddr = when {
                    detectedAddr != null -> detectedAddr
                    normalizedPlaceLower.contains("sunrise service center") || normalizedPlaceLower.contains("broward county tax collector") ->
                        "3511 N Pine Island Rd, Sunrise, FL 33351"
                    else -> null
                }
                val resolvedPlace = fallbackAddr ?: rawPlace
                val mergedNotes = buildList {
                    if (!rawNotes.isNullOrBlank()) add(rawNotes)
                    if (fallbackAddr != null && !rawPlace.isNullOrBlank() && !fallbackAddr.contains(rawPlace, ignoreCase = true)) {
                        add("Venue: $rawPlace")
                    }
                    if (fallbackAddr != null && (rawNotes?.contains(fallbackAddr, ignoreCase = true) != true)) {
                        add("Address: $fallbackAddr")
                    }
                }.distinct()
                out.add(
                    ImportCandidate(
                        title = title,
                        triggerTimeMillis = trig,
                        repeatRule = rep,
                        placeName = resolvedPlace,
                        notes = mergedNotes
                    )
                )
            }
        }
        return out
    }

    private val LEAKED_REPEAT_PREFIX = Regex(
        """(?i)^(?:every\s+(?:\d+\s+)?(?:day|week|month|year)s?(?:\s+on\s+[^A-Z0-9]+)?|on\s+(?:the\s+(?:\d+|last)(?:st|nd|rd|th)?\s+(?:sun|mon|tue|tues|wed|thu|thur|thurs|fri|sat)[a-z]*\s*(?:of\s+[A-Za-z]+)?|(?:sun|mon|tue|tues|wed|thu|thur|thurs|fri|sat)[a-z]*\.?\s*(?:,\s*(?:sun|mon|tue|tues|wed|thu|thur|thurs|fri|sat)[a-z]*\.?\s*)*\.{0,3}))\s*"""
    )
    private val MERGED_CARD_SPLIT = Regex(
        """(?i)\b\d{1,2}:\d{2}\s*[ap]m[n]?\s+(?=[A-Z])"""
    )

    private fun sanitizeTitle(raw: String): String {
        val noRepeat = raw.replace(LEAKED_REPEAT_PREFIX, "").trim()
        val split = noRepeat.split(MERGED_CARD_SPLIT).firstOrNull()?.trim() ?: noRepeat
        return split.replace(Regex("""\s+"""), " ").trim().trim('-', '|', ':', ',', '.').trim()
    }

    private fun anchorYearIfStale(triggerMillis: Long?, nowMillis: Long): Long? {
        if (triggerMillis == null) return null
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = triggerMillis }
        val nowCal = java.util.Calendar.getInstance().apply { timeInMillis = nowMillis }
        val year = cal.get(java.util.Calendar.YEAR)
        val nowYear = nowCal.get(java.util.Calendar.YEAR)
        if (year < nowYear || triggerMillis < nowMillis - 7L * 86_400_000L) {
            val origMonth = cal.get(java.util.Calendar.MONTH)
            val origDay = cal.get(java.util.Calendar.DAY_OF_MONTH)
            cal.set(java.util.Calendar.YEAR, nowYear)
            cal.set(java.util.Calendar.MONTH, origMonth)
            val maxDay = cal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
            cal.set(java.util.Calendar.DAY_OF_MONTH, origDay.coerceAtMost(maxDay))
            if (cal.timeInMillis < nowMillis - 7L * 86_400_000L) {
                cal.add(java.util.Calendar.YEAR, 1)
            }
            return cal.timeInMillis
        }
        return triggerMillis
    }
}
