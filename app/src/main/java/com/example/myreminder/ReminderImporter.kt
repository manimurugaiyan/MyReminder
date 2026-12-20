package com.example.myreminder

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class ImportedReminderCandidate(
    val title: String,
    val triggerTimeMillis: Long? = null,
    val repeatRule: RepeatRule = RepeatRule(unit = RepeatUnit.NONE),
    val isSelected: Boolean = true
)

object ReminderImporter {

    private data class OcrRow(
        val text: String,
        val top: Int,
        val bottom: Int,
        val left: Int
    ) {
        val height: Int get() = (bottom - top).coerceAtLeast(1)
    }

    private class Draft(
        var title: String,
        var millis: Long?,
        var repeat: RepeatRule?,
        val left: Int,
        var lastBottom: Int,
        var lastHeight: Int
    )

    private class ParsedRow(val title: String, val millis: Long?, val repeat: RepeatRule?)

    fun parseVoiceInput(rawSpokenText: String): ImportedReminderCandidate {
        val cleaned = rawSpokenText.trim()
        if (cleaned.isEmpty()) {
            return ImportedReminderCandidate(title = "")
        }

        val now = Calendar.getInstance()
        var detectedTimeMillis: Long? = null
        var detectedRepeat = RepeatRule(unit = RepeatUnit.NONE)
        var titlePart = cleaned

        // 1) Strip conversational command prefixes like:
        //    "Create a reminder . to check jobs..." / "Need a reminder . to check cash" / "Remind me to..."
        val prefixRegex = Regex(
            """(?i)^(?:please\s+)?(?:(?:create|add|set|make|need|i\s+need|want|i\s+want)\s+(?:a\s+|an\s+|new\s+)?reminder|remind\s+me)\s*[.,:;!-]*\s*(?:to\s+|for\s+|about\s+|that\s+)?"""
        )
        titlePart = titlePart.replace(prefixRegex, "").trim()

        // 2) Extract spoken repeat clauses like:
        //    "and set this reminder to repeat every 10 minutes"
        //    "and repeat the reminder for every 10 minutes"
        //    "repeat every week on Monday, Wednesday"
        val spokenRepeatRegex = Regex(
            """(?i)(?:[.,;]\s*|\s+(?:and|with)\s+)?(?:(?:set\s+(?:this|the)\s+reminder\s+(?:to\s+)?|repeat\s+(?:this|the)\s+reminder\s+(?:for\s+)?|repeating\s+|repeat\s+))?every\s+(?:(\d+|a|an|other)\s+)?(minute|minutes|min|mins|hour|hours|hr|hrs|day|days|week|weeks|month|months|year|years)\b((?:\s+on\s+(?:mon(?:day)?|tue(?:sday)?|wed(?:nesday)?|thu(?:rsday)?|fri(?:day)?|sat(?:urday)?|sun(?:day)?)(?:\s*(?:,|and)\s*(?:mon(?:day)?|tue(?:sday)?|wed(?:nesday)?|thu(?:rsday)?|fri(?:day)?|sat(?:urday)?|sun(?:day)?))*)?)"""
        )
        val repMatch = spokenRepeatRegex.find(titlePart)
        if (repMatch != null) {
            val rawCount = repMatch.groupValues[1].lowercase(Locale.getDefault())
            val interval = when (rawCount) {
                "", "a", "an" -> 1
                "other" -> 2
                else -> (rawCount.toIntOrNull() ?: 1).coerceAtLeast(1)
            }
            val unitWord = repMatch.groupValues[2].lowercase(Locale.getDefault())
            val unit = when {
                unitWord.startsWith("min") -> RepeatUnit.MINUTE
                unitWord.startsWith("hour") || unitWord.startsWith("hr") -> RepeatUnit.HOUR
                unitWord.startsWith("day") -> RepeatUnit.DAY
                unitWord.startsWith("week") -> RepeatUnit.WEEK
                unitWord.startsWith("month") -> RepeatUnit.MONTH
                else -> RepeatUnit.YEAR
            }
            val onDaysTail = repMatch.groupValues[3]
            val weekDays = if (unit == RepeatUnit.WEEK && onDaysTail.isNotBlank()) {
                Regex("""(?i)\b(sun|mon|tue|wed|thu|fri|sat)""").findAll(onDaysTail)
                    .map { DAY_ABBR.indexOf(it.value.lowercase(Locale.US)) + 1 }
                    .filter { it in 1..7 }
                    .distinct()
                    .sorted()
                    .toList()
            } else {
                emptyList()
            }
            detectedRepeat = RepeatRule(
                enabled = true,
                interval = interval,
                unit = unit,
                weekDays = weekDays
            )
            titlePart = titlePart.removeRange(repMatch.range).trim()
        }

        // 3) Extract relative duration: "in 15 minutes" / "in 2 hours"
        val inDurationRegex = Regex(
            """(?i)\b(?:in)\s+(\d+)\s+(minute|minutes|min|mins|hour|hours|hr|hrs)\b"""
        )
        val inMatch = inDurationRegex.find(titlePart)
        if (inMatch != null) {
            val amount = inMatch.groupValues[1].toIntOrNull() ?: 0
            val unitStr = inMatch.groupValues[2].lowercase(Locale.getDefault())
            val cal = Calendar.getInstance()
            if (unitStr.startsWith("min")) {
                cal.add(Calendar.MINUTE, amount)
            } else {
                cal.add(Calendar.HOUR_OF_DAY, amount)
            }
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            detectedTimeMillis = cal.timeInMillis
            titlePart = titlePart.removeRange(inMatch.range).trim()
        }

        // 4) Extract clock time: "at 10:00 AM" / "5 PM"
        val timeRegex = Regex(
            """(?i)\b(?:at\s+)?(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?)\b"""
        )
        val timeMatch = timeRegex.find(titlePart)
        var parsedHour: Int? = null
        var parsedMinute = 0
        if (timeMatch != null) {
            var hour = timeMatch.groupValues[1].toIntOrNull() ?: 9
            val min = timeMatch.groupValues[2].toIntOrNull() ?: 0
            val amPm = timeMatch.groupValues[3].replace(".", "").lowercase(Locale.getDefault())
            if (amPm == "pm" && hour in 1..11) hour += 12
            if (amPm == "am" && hour == 12) hour = 0
            parsedHour = hour
            parsedMinute = min
            titlePart = titlePart.removeRange(timeMatch.range).trim()
        }

        // 5) Extract day keyword: "today" / "tomorrow" / "tonight"
        val dayRegex = Regex("""(?i)\b(today|tomorrow|tonight)\b""")
        val dayMatch = dayRegex.find(titlePart)
        var dayOffset: Int? = null
        if (dayMatch != null) {
            val word = dayMatch.groupValues[1].lowercase(Locale.getDefault())
            dayOffset = if (word == "tomorrow") 1 else 0
            if (word == "tonight" && parsedHour == null) {
                parsedHour = 20
                parsedMinute = 0
            }
            titlePart = titlePart.removeRange(dayMatch.range).trim()
        }

        if (detectedTimeMillis == null && (parsedHour != null || dayOffset != null)) {
            val cal = Calendar.getInstance()
            if (dayOffset != null) {
                cal.add(Calendar.DAY_OF_YEAR, dayOffset)
            }
            cal.set(Calendar.HOUR_OF_DAY, parsedHour ?: 9)
            cal.set(Calendar.MINUTE, parsedMinute)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            if (dayOffset == null && cal.timeInMillis <= now.timeInMillis) {
                cal.add(Calendar.DAY_OF_YEAR, 1)
            }
            detectedTimeMillis = cal.timeInMillis
        } else if (detectedTimeMillis == null && detectedRepeat.enabled && detectedRepeat.unit != RepeatUnit.NONE) {
            // Repeating voice reminder without an explicit clock time starts at the next interval
            val cal = Calendar.getInstance().apply {
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            when (detectedRepeat.unit) {
                RepeatUnit.MINUTE -> cal.add(Calendar.MINUTE, detectedRepeat.interval)
                RepeatUnit.HOUR -> cal.add(Calendar.HOUR_OF_DAY, detectedRepeat.interval)
                RepeatUnit.DAY -> cal.add(Calendar.DAY_OF_YEAR, detectedRepeat.interval)
                RepeatUnit.WEEK -> cal.add(Calendar.WEEK_OF_YEAR, detectedRepeat.interval)
                RepeatUnit.MONTH -> cal.add(Calendar.MONTH, detectedRepeat.interval)
                RepeatUnit.YEAR -> cal.add(Calendar.YEAR, detectedRepeat.interval)
                RepeatUnit.NONE -> {}
            }
            detectedTimeMillis = cal.timeInMillis
        }

        val finalTitle = titlePart
            .replace(Regex("""^[.,:;!-]+\s*"""), "")
            .replace(Regex("""^(to|about|that|for)\s+""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s+(?:and|at|on|by|for)\s*$""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[.,;]+$"""), "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }

        return ImportedReminderCandidate(
            title = finalTitle.ifBlank { cleaned },
            triggerTimeMillis = detectedTimeMillis,
            repeatRule = detectedRepeat
        )
    }


    // ---------------------------------------------------------------------
    // Screenshot import
    // ---------------------------------------------------------------------

    suspend fun extractRemindersFromScreenshots(
        context: Context,
        imageUris: List<Uri>
    ): List<ImportedReminderCandidate> = withContext(Dispatchers.IO) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val results = mutableListOf<ImportedReminderCandidate>()
        val seen = mutableSetOf<String>()

        try {
            for (uri in imageUris) {
                val bitmap = decodeScaledBitmap(context, uri) ?: continue
                val rawRows = runTiledOcr(recognizer, bitmap)
                if (!bitmap.isRecycled) bitmap.recycle()

                val rows = clusterIntoVisualLines(rawRows)
                for (candidate in buildCandidates(rows)) {
                    val key = dedupeKey(candidate)
                    if (seen.add(key)) results.add(candidate)
                }
            }
        } finally {
            recognizer.close()
        }
        results
    }

    /** The text of one screenshot as visual lines, top to bottom, for the on-device reader. */
    suspend fun ocrVisualLines(context: Context, uri: Uri): List<String> = withContext(Dispatchers.IO) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            val bitmap = decodeScaledBitmap(context, uri) ?: return@withContext emptyList<String>()
            val rows = runTiledOcr(recognizer, bitmap)
            if (!bitmap.isRecycled) bitmap.recycle()
            clusterIntoVisualLines(rows).map { it.text }
        } finally {
            recognizer.close()
        }
    }

    private fun dedupeKey(c: ImportedReminderCandidate): String {
        val norm = c.title.lowercase(Locale.US).filter { it.isLetterOrDigit() }
        val r = c.repeatRule
        return "$norm|${c.triggerTimeMillis}|${r.unit}|${r.interval}|${r.weekDays}"
    }

    private fun decodeScaledBitmap(context: Context, uri: Uri): Bitmap? {
        return try {
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            var sampleSize = 1
            while (boundsOpts.outWidth / sampleSize > 1600) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun runTiledOcr(recognizer: TextRecognizer, bitmap: Bitmap): List<OcrRow> {
        val allRows = mutableListOf<OcrRow>()
        val srcW = bitmap.width
        val srcH = bitmap.height
        val scale = (1500f / srcW).coerceIn(1f, 2f)
        val srcSlice = (1600 / scale).toInt()
        val srcOverlap = (220 / scale).toInt()

        var y = 0
        while (y < srcH) {
            val h = min(srcSlice, srcH - y)
            if (h <= 0) break
            val crop = Bitmap.createBitmap(bitmap, 0, y, srcW, h)
            val slice = if (scale > 1.01f) {
                Bitmap.createScaledBitmap(crop, (srcW * scale).toInt(), (h * scale).toInt(), true)
            } else crop
            if (crop !== slice && crop !== bitmap && !crop.isRecycled) crop.recycle()
            try {
                val visionText = Tasks.await(recognizer.process(InputImage.fromBitmap(slice, 0)))
                for (block in visionText.textBlocks) {
                    for (line in block.lines) {
                        val box = line.boundingBox ?: continue
                        val text = line.text.trim()
                        if (text.isEmpty()) continue
                        allRows.add(
                            OcrRow(
                                text = text,
                                top = y + (box.top / scale).toInt(),
                                bottom = y + (box.bottom / scale).toInt(),
                                left = (box.left / scale).toInt()
                            )
                        )
                    }
                }
            } finally {
                if (slice !== bitmap && !slice.isRecycled) slice.recycle()
            }
            if (y + h >= srcH) break
            y += (srcSlice - srcOverlap).coerceAtLeast(200)
        }

        val sorted = allRows.sortedWith(compareBy({ it.top }, { it.left }))
        val kept = mutableListOf<OcrRow>()
        for (row in sorted) {
            val rn = row.text.lowercase(Locale.US).filter { it.isLetterOrDigit() }
            val dup = kept.takeLast(14).any { k ->
                val kn = k.text.lowercase(Locale.US).filter { it.isLetterOrDigit() }
                abs(k.top - row.top) <= max(14, row.height / 2) &&
                    (kn == rn || (rn.length >= 4 && kn.length >= 4 && (kn.contains(rn) || rn.contains(kn))))
            }
            if (!dup) kept.add(row)
        }
        return kept
    }

    private fun clusterIntoVisualLines(rows: List<OcrRow>): List<OcrRow> {
        if (rows.isEmpty()) return emptyList()
        val sorted = rows.sortedBy { it.top }
        val out = mutableListOf<OcrRow>()
        var group = mutableListOf(sorted.first())
        var gTop = sorted.first().top
        var gBottom = sorted.first().bottom

        fun flush() {
            val parts = group.sortedBy { it.left }
            out.add(
                OcrRow(
                    text = parts.joinToString(" ") { it.text },
                    top = gTop,
                    bottom = gBottom,
                    left = parts.minOf { it.left }
                )
            )
        }

        for (i in 1 until sorted.size) {
            val r = sorted[i]
            val cy = (r.top + r.bottom) / 2
            if (cy > gTop && cy < gBottom) {
                group.add(r)
                gTop = min(gTop, r.top)
                gBottom = max(gBottom, r.bottom)
            } else {
                flush()
                group = mutableListOf(r)
                gTop = r.top
                gBottom = r.bottom
            }
        }
        flush()
        return out
    }

    private fun buildCandidates(rows: List<OcrRow>): List<ImportedReminderCandidate> {
        val out = mutableListOf<ImportedReminderCandidate>()
        var cur: Draft? = null

        fun flush() {
            val d = cur
            if (d != null) {
                val title = d.title.trim()
                if (title.length >= 2) {
                    out.add(
                        ImportedReminderCandidate(
                            title = title,
                            triggerTimeMillis = d.millis,
                            repeatRule = d.repeat ?: RepeatRule(unit = RepeatUnit.NONE)
                        )
                    )
                }
            }
            cur = null
        }

        for (row in rows) {
            if (isNoise(row.text)) {
                flush()
                continue
            }
            val p = parseRow(row.text)
            val d = cur

            if (p.title.isBlank()) {
                if (d != null) {
                    if (d.millis == null && p.millis != null) d.millis = p.millis
                    if (d.repeat == null && p.repeat != null) d.repeat = p.repeat
                    d.lastBottom = row.bottom
                }
                continue
            }

            val isContinuation = d != null &&
                d.millis == null && d.repeat == null &&
                p.millis == null && p.repeat == null &&
                (row.top - d.lastBottom) <= (d.lastHeight * 0.8).toInt() &&
                abs(row.left - d.left) <= max(24, d.lastHeight)

            if (isContinuation && d != null) {
                d.title = d.title + " " + p.title
                d.lastBottom = row.bottom
                d.lastHeight = row.height
            } else {
                flush()
                cur = Draft(p.title, p.millis, p.repeat, row.left, row.bottom, row.height)
            }
        }
        flush()
        return out
    }

    private const val DIG = "[0-9OoIl|]"
    private const val MONTH_PAT =
        "Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|June?|July?|Aug(?:ust)?|Sep(?:t(?:ember)?)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?"
    private const val DOW_PAT =
        "Mon(?:day)?|Tue(?:s(?:day)?)?|Wed(?:nesday)?|Thu(?:r(?:s(?:day)?)?)?|Fri(?:day)?|Sat(?:urday)?|Sun(?:day)?"

    private val DATE_REGEX = Regex(
        "(?i)(?<![A-Za-z])(?:($DOW_PAT)\\.?,?\\s+)?($MONTH_PAT)\\.?\\s+($DIG{1,2})(?:st|nd|rd|th)?" +
            "(?:\\s*,?\\s*([0-9OoIlzZ]{4}))?" +
            "(?:\\s*,?\\s*(?:at\\s+)?($DIG{1,2})\\s*[:.]\\s*($DIG{2})\\s*([ap])\\.?\\s*m\\.?)?(?![A-Za-z0-9])"
    )

    private val REL_REGEX = Regex(
        "(?i)(?<![A-Za-z])(today|tomorrow|yesterday)" +
            "(?:\\s*,?\\s*($DIG{1,2})\\s*[:.]\\s*($DIG{2})\\s*([ap])\\.?\\s*m\\.?)?(?![A-Za-z0-9])"
    )

    private val TIME_ONLY_REGEX = Regex(
        "(?i)^(?:\\S\\s+)?($DIG{1,2})\\s*[:.]\\s*($DIG{2})\\s*([ap])\\.?\\s*m\\.?\\W*$"
    )

    private val REPEAT_REGEX = Regex(
        "(?i)(?<![A-Za-z])[a-z]very\\s+(?:\\d+\\s+)?(?:minutes?|mins?|hours?|days?|weeks?|months?|years?)\\b"
    )

    private val MONTH_HEADER_REGEX = Regex("(?i)^(?:$MONTH_PAT)\\.?(?:\\s+[0-9OoIlzZ]{4})?$")

    private val NOISE_EXACT = setOf(
        "today", "tomorrow", "yesterday", "next 7 days", "next seven days", "upcoming", "past",
        "later", "this week", "this month", "overdue", "no date", "completed", "scheduled",
        "flagged", "reminders", "search", "edit", "more options", "personal", "work", "shopping"
    )

    private val DAY_ABBR = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")
    private val MON_ABBR = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    private fun isNoise(raw: String): Boolean {
        val t = raw.replace(Regex("^[^A-Za-z0-9]+"), "").replace(Regex("[^A-Za-z0-9]+$"), "").trim()
        val l = t.lowercase(Locale.US)
        if (l.length <= 1) return true
        if (l.length < 30 && (l.contains("my reminders") || l.contains("all reminders") || l.contains("add reminder"))) return true
        if (l in NOISE_EXACT) return true
        if (MONTH_HEADER_REGEX.matches(t)) return true
        return false
    }

    private fun parseRow(raw: String): ParsedRow {
        var t = raw.replace(Regex("\\s+"), " ").trim()
        var repeat: RepeatRule? = null
        var millis: Long? = null

        val rm = REPEAT_REGEX.find(t)
        if (rm != null) {
            var seg = t.substring(rm.range.first)
            val second = REPEAT_REGEX.find(seg, rm.value.length)
            if (second != null) seg = seg.substring(0, second.range.first)
            repeat = parseRepeat(stripTrailingJunk(seg))
            t = stripTrailingJunk(t.substring(0, rm.range.first).trim())
        }

        for (m in DATE_REGEX.findAll(t).toList().asReversed()) {
            val after = t.substring(m.range.last + 1)
            if (after.any { it.isLetterOrDigit() }) continue
            val before = t.substring(0, m.range.first)
            val whole = before.count { it.isLetterOrDigit() } <= 1
            val strong = m.groupValues[1].isNotEmpty() || m.groupValues[4].isNotEmpty() || m.groupValues[5].isNotEmpty()
            if (!whole && !strong) continue
            val ms = absoluteMillis(m) ?: continue
            millis = ms
            t = before.trim()
            break
        }

        if (millis == null) {
            for (m in REL_REGEX.findAll(t).toList().asReversed()) {
                val after = t.substring(m.range.last + 1)
                if (after.any { it.isLetterOrDigit() }) continue
                val before = t.substring(0, m.range.first)
                val whole = before.count { it.isLetterOrDigit() } <= 1
                val hasTime = m.groupValues[2].isNotEmpty()
                if (!whole && !hasTime) continue
                val ms = relativeMillis(m) ?: continue
                millis = ms
                t = before.trim()
                break
            }
        }

        if (millis == null) {
            val tm = TIME_ONLY_REGEX.find(t)
            if (tm != null) {
                val ms = timeOnlyMillis(tm)
                if (ms != null) {
                    millis = ms
                    t = ""
                }
            }
        }

        return ParsedRow(cleanTitle(t), millis, repeat)
    }

    private fun stripTrailingJunk(s: String): String {
        val trimmed = s.trim()
        val idx = trimmed.lastIndexOf(' ')
        if (idx < 0) return trimmed
        val tok = trimmed.substring(idx + 1)
        val junk = tok.length == 1 && !tok[0].isDigit() ||
            (tok.length == 2 && !tok.equals("am", true) && !tok.equals("pm", true) && !tok.all { it.isDigit() })
        return if (junk && tok.none { it.isDigit() }) trimmed.substring(0, idx).trim() else trimmed
    }

    private fun cleanTitle(s: String): String {
        var t = s.trim().trim(',', ';', '-', '\u2013', '\u00B7', '\u2022').trim()
        t = t.replace(Regex("^[0OoQ|\u2022\u25CB\u25EF\u25E6<>()\\[\\]]\\s+(?=\\S{2})"), "")
        t = t.replace(Regex("\\s+"), " ").trim()
        val tokens = t.split(" ")
        if (tokens.size >= 2 && tokens.size % 2 == 0) {
            val half = tokens.size / 2
            if (tokens.subList(0, half).joinToString(" ").equals(tokens.subList(half, tokens.size).joinToString(" "), true)) {
                t = tokens.subList(0, half).joinToString(" ")
            }
        }
        return if (t.count { it.isLetter() } < 2) "" else t
    }

    private fun dig(s: String?): Int? {
        if (s.isNullOrEmpty()) return null
        val mapped = s.map {
            when (it) {
                'O', 'o' -> '0'
                'I', 'l', 'i', '|' -> '1'
                'z', 'Z' -> '2'
                else -> it
            }
        }.joinToString("")
        return mapped.toIntOrNull()
    }

    private fun to24(hour: Int, ap: String): Int {
        val pm = ap.equals("p", true)
        return when {
            pm && hour < 12 -> hour + 12
            !pm && hour == 12 -> 0
            else -> hour
        }
    }

    private fun makeCal(y: Int, mon: Int, d: Int, h: Int, mi: Int): Calendar? {
        return try {
            Calendar.getInstance().apply {
                isLenient = false
                clear()
                set(y, mon, d, h, mi, 0)
                set(Calendar.MILLISECOND, 0)
                timeInMillis
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun dowToCalendar(s: String): Int? = when (s.take(3).lowercase(Locale.US)) {
        "sun" -> Calendar.SUNDAY
        "mon" -> Calendar.MONDAY
        "tue" -> Calendar.TUESDAY
        "wed" -> Calendar.WEDNESDAY
        "thu" -> Calendar.THURSDAY
        "fri" -> Calendar.FRIDAY
        "sat" -> Calendar.SATURDAY
        else -> null
    }

    private fun absoluteMillis(m: MatchResult): Long? {
        val monIdx = MON_ABBR.indexOf(m.groupValues[2].take(3).lowercase(Locale.US))
        val day = dig(m.groupValues[3]) ?: return null
        if (monIdx < 0 || day !in 1..31) return null

        var hour = 9
        var minute = 0
        if (m.groupValues[5].isNotEmpty()) {
            val h = dig(m.groupValues[5]) ?: return null
            val mi = dig(m.groupValues[6]) ?: return null
            if (h !in 1..12 || mi !in 0..59) return null
            hour = to24(h, m.groupValues[7])
            minute = mi
        }

        val curYear = Calendar.getInstance().get(Calendar.YEAR)
        val yearVal = dig(m.groupValues[4])
        val year = if (yearVal != null && yearVal in 2000..2100) {
            yearVal
        } else {
            val dow = m.groupValues[1].takeIf { it.isNotEmpty() }?.let { dowToCalendar(it) }
            if (dow != null) {
                listOf(curYear, curYear + 1, curYear - 1, curYear + 2).firstOrNull { y ->
                    makeCal(y, monIdx, day, 0, 0)?.get(Calendar.DAY_OF_WEEK) == dow
                } ?: curYear
            } else curYear
        }
        return makeCal(year, monIdx, day, hour, minute)?.timeInMillis
    }

    private fun relativeMillis(m: MatchResult): Long? {
        val cal = Calendar.getInstance()
        when (m.groupValues[1].lowercase(Locale.US)) {
            "tomorrow" -> cal.add(Calendar.DAY_OF_YEAR, 1)
            "yesterday" -> cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        var hour = 9
        var minute = 0
        if (m.groupValues[2].isNotEmpty()) {
            val h = dig(m.groupValues[2]) ?: return null
            val mi = dig(m.groupValues[3]) ?: return null
            if (h !in 1..12 || mi !in 0..59) return null
            hour = to24(h, m.groupValues[4])
            minute = mi
        }
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun timeOnlyMillis(m: MatchResult): Long? {
        val h = dig(m.groupValues[1]) ?: return null
        val mi = dig(m.groupValues[2]) ?: return null
        if (h !in 1..12 || mi !in 0..59) return null
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, to24(h, m.groupValues[3]))
        cal.set(Calendar.MINUTE, mi)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun parseRepeat(raw: String): RepeatRule? {
        val t = raw.lowercase(Locale.US).replace(Regex("^[a-z]very"), "every").trim()
        val m = Regex("^every\\s+(?:(\\d+)\\s+)?(minute|min|hour|day|week|month|year)s?\\b(.*)$").find(t) ?: return null
        val interval = (m.groupValues[1].toIntOrNull() ?: 1).coerceAtLeast(1)
        val rest = m.groupValues[3]
        val unit = when (m.groupValues[2]) {
            "minute", "min" -> RepeatUnit.MINUTE
            "hour" -> RepeatUnit.HOUR
            "day" -> RepeatUnit.DAY
            "week" -> RepeatUnit.WEEK
            "month" -> RepeatUnit.MONTH
            else -> RepeatUnit.YEAR
        }

        val nthWeekday = Regex("(last|\\d+)(?:st|nd|rd|th)?\\s+(sun|mon|tue|wed|thu|fri|sat)").find(rest)
        var weekDays = emptyList<Int>()
        var monthlyMode = MonthlyMode.DAY_OF_MONTH
        var monthDates = emptyList<Int>()
        var yearlyMode = YearlyMode.DATE_OF_YEAR
        var yearlyMonths = emptyList<Int>()

        when (unit) {
            RepeatUnit.WEEK -> {
                weekDays = Regex("\\b(sun|mon|tue|wed|thu|fri|sat)").findAll(rest)
                    .map { DAY_ABBR.indexOf(it.value) + 1 }.distinct().sorted().toList()
            }
            RepeatUnit.MONTH -> {
                if (nthWeekday != null) {
                    monthlyMode = MonthlyMode.NTH_WEEKDAY
                } else {
                    val nums = Regex("\\b(\\d{1,2})(?:st|nd|rd|th)").findAll(rest)
                        .map { it.groupValues[1].toInt() }.filter { it in 1..31 }.distinct().sorted().toList()
                    if (nums.size > 1) {
                        monthlyMode = MonthlyMode.SPECIFIC_DATES
                        monthDates = nums
                    }
                }
            }
            RepeatUnit.YEAR -> {
                yearlyMonths = Regex("\\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)").findAll(rest)
                    .map { MON_ABBR.indexOf(it.value) + 1 }.distinct().sorted().toList()
                yearlyMode = when {
                    nthWeekday != null -> YearlyMode.NTH_WEEKDAY_OF_MONTH
                    yearlyMonths.size > 1 -> YearlyMode.SPECIFIC_MONTHS
                    else -> YearlyMode.DATE_OF_YEAR
                }
            }
            else -> {}
        }

        return RepeatRule(
            enabled = true,
            interval = interval,
            unit = unit,
            weekDays = weekDays,
            monthlyMode = monthlyMode,
            specificMonthDates = monthDates,
            yearlyMode = yearlyMode,
            yearlyMonths = yearlyMonths
        )
    }
}