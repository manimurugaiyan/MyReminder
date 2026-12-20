package com.example.myreminder

import java.util.Calendar
import java.util.Locale

/**
 * Turns the text lines read from a screenshot into reminders without any internet.
 *  - An event page (one date, a title above it, a place below it) becomes ONE reminder with the place filled in.
 *  - A list of reminders (title, date line, repeat line, repeated) becomes one reminder per entry, with repeats.
 */
object LocalScreenshotReader {

    private enum class Kind { NOISE, REPEAT, DATE, TEXT }

    private class Entry {
        val titleParts = mutableListOf<String>()
        var dateLine: String? = null
        var repeatLine: String? = null
        val extra = mutableListOf<String>()
        fun isClosed() = dateLine != null || repeatLine != null
    }

    private val NOISE_PHRASES = setOf(
        "event", "add to calendar", "going", "maybe", "can't go", "cant go", "reminder", "reminders",
        "my reminders", "all reminders", "add reminder", "rsvp", "share", "view details", "invite", "details",
        "today", "tomorrow", "yesterday", "next 7 days", "this week", "this month", "later", "upcoming",
        "overdue", "completed", "search", "edit", "done", "cancel", "save", "map", "directions", "get directions"
    )

    private val MONTH_HEADER = Regex(
        """(?i)^(jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t|tember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\.?(?:\s+\d{4})?$"""
    )
    // A bare clock such as "12:39" is the phone's status bar. "2:25 PM" is a reminder time and is kept.
    private val CLOCK_ONLY = Regex("""^\d{1,2}:\d{2}$""")
    private val REPEAT_LINE = Regex("""(?i)^(?:this\s+reminder\s+will\s+)?(?:repeats?\s+)?every\b.*""")
    private val DAY_WORDS = Regex("""(?i)\b(sun|mon|tue|tues|wed|thu|thur|thurs|fri|sat)(?:day|sday|nesday|rsday|urday)?\b""")

    private fun normalize(raw: String): String =
        raw.replace('\u00B7', ' ').replace('\u2022', ' ').replace(Regex("""\s+"""), " ").trim()

    private fun isNoiseText(s: String): Boolean {
        val l = s.lowercase(Locale.US).trim().trim('.', ':')
        if (l.length < 2) return true
        if (l in NOISE_PHRASES) return true
        if (CLOCK_ONLY.matches(l)) return true
        if (l.all { !it.isLetterOrDigit() }) return true
        if (MONTH_HEADER.matches(l)) return true
        if (Regex("""^\d{1,3}\s*%?$""").matches(l)) return true            // battery, counters
        if (Regex("""^\(?\d{1,3}\)?$""").matches(l)) return true
        return false
    }

    /** A line that is only a date and/or time (nothing else worth keeping). */
    private fun isDateOnly(line: String, nowMillis: Long): Boolean {
        val r = SmartParser.parse(line, nowMillis)
        if (r.triggerMillis == null || !(r.dateFound || r.timeFound)) return false
        val rest = line
            .replace(DAY_WORDS, " ")
            .replace(Regex("""(?i)\b(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\b"""), " ")
            .replace(Regex("""(?i)\b(today|tomorrow|yesterday|tonight|at|on|the|due|starts?|from|a\.?m\.?|p\.?m\.?|st|nd|rd|th)\b"""), " ")
            .replace(Regex("""[^A-Za-z]+"""), " ")
            .trim()
        return rest.isEmpty()
    }

    /**
     * A date written without a year ("Thu, Dec 17") belongs to the year in which that weekday is right;
     * otherwise a date from the last two months stays in the past instead of jumping a year ahead.
     */
    private fun triggerFor(line: String, nowMillis: Long): Long? {
        val trigger = SmartParser.parse(line, nowMillis).triggerMillis ?: return null
        if (Regex("""\b(19|20)\d{2}\b""").containsMatchIn(line)) return trigger
        val hasMonthDay = Regex("""(?i)\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?\s+\d{1,2}""").containsMatchIn(line)
        if (!hasMonthDay) return trigger
        val weekday = DAY_WORDS.find(line)?.groupValues?.get(1)?.let { dayIndex(it) } ?: 0
        val nowYear = Calendar.getInstance().apply { timeInMillis = nowMillis }.get(Calendar.YEAR)
        val cal = Calendar.getInstance().apply { timeInMillis = trigger }
        if (weekday > 0) {
            for (y in listOf(nowYear, nowYear + 1, nowYear - 1)) {
                cal.set(Calendar.YEAR, y)
                if (cal.get(Calendar.DAY_OF_WEEK) == weekday) return cal.timeInMillis
            }
            return trigger
        }
        cal.timeInMillis = trigger
        cal.add(Calendar.YEAR, -1)
        return if (cal.timeInMillis >= nowMillis - 60L * 86_400_000L && cal.timeInMillis <= nowMillis) cal.timeInMillis else trigger
    }

    private fun classify(line: String, nowMillis: Long): Kind = when {
        isNoiseText(line) -> Kind.NOISE
        REPEAT_LINE.matches(line) -> Kind.REPEAT
        isDateOnly(line, nowMillis) -> Kind.DATE
        else -> Kind.TEXT
    }

    // ---------- repeat lines such as "Every month on the 1st Wed" ----------
    private fun dayIndex(word: String): Int = when (word.lowercase(Locale.US).take(3)) {
        "sun" -> 1; "mon" -> 2; "tue" -> 3; "wed" -> 4; "thu" -> 5; "fri" -> 6; "sat" -> 7; else -> 0
    }

    fun parseRepeatLine(raw: String): RepeatRule? {
        val m = Regex("""(?i)every\s+(?:(\d+)\s+)?(day|week|month|year)s?\b(?:\s+on\s+(.*))?""").find(raw) ?: return null
        val interval = m.groupValues[1].toIntOrNull()?.coerceAtLeast(1) ?: 1
        val tail = m.groupValues[3].trim()
        return when (m.groupValues[2].lowercase(Locale.US)) {
            "day" -> RepeatRule(enabled = true, interval = interval, unit = RepeatUnit.DAY)
            "week" -> {
                val days = Regex("""(?i)\b(sun|mon|tue|wed|thu|fri|sat)[a-z]*""").findAll(tail)
                    .map { dayIndex(it.groupValues[1]) }.filter { it > 0 }.distinct().sorted().toList()
                RepeatRule(enabled = true, interval = interval, unit = RepeatUnit.WEEK, weekDays = days)
            }
            "month" -> {
                val nth = Regex("""(?i)the\s+(\d+|last)(?:st|nd|rd|th)?\s+(sun|mon|tue|wed|thu|fri|sat)""").find(tail)
                val dates = Regex("""(?i)the\s+(\d{1,2})(?:st|nd|rd|th)""").findAll(tail).map { it.groupValues[1].toInt() }.toList()
                when {
                    nth != null -> RepeatRule(
                        enabled = true, interval = interval, unit = RepeatUnit.MONTH,
                        weekDays = listOf(dayIndex(nth.groupValues[2])), monthlyMode = MonthlyMode.NTH_WEEKDAY
                    )
                    dates.size > 1 -> RepeatRule(
                        enabled = true, interval = interval, unit = RepeatUnit.MONTH,
                        monthlyMode = MonthlyMode.SPECIFIC_DATES, specificMonthDates = dates.sorted()
                    )
                    else -> RepeatRule(enabled = true, interval = interval, unit = RepeatUnit.MONTH, monthlyMode = MonthlyMode.DAY_OF_MONTH)
                }
            }
            else -> {
                val nth = Regex("""(?i)the\s+(\d+|last)(?:st|nd|rd|th)?\s+(sun|mon|tue|wed|thu|fri|sat)""").find(tail)
                if (nth != null) RepeatRule(
                    enabled = true, interval = interval, unit = RepeatUnit.YEAR,
                    weekDays = listOf(dayIndex(nth.groupValues[2])), yearlyMode = YearlyMode.NTH_WEEKDAY_OF_MONTH
                ) else RepeatRule(enabled = true, interval = interval, unit = RepeatUnit.YEAR)
            }
        }
    }

    private fun cleanTitle(s: String): String =
        s.replace(Regex("""\s+"""), " ").trim().trim('-', '|', ':', ',', '.').trim()

    /** Reads the lines of one screenshot and returns the reminders found. */
    fun read(rawLines: List<String>, nowMillis: Long = System.currentTimeMillis()): List<ImportCandidate> {
        val lines = rawLines.map { normalize(it) }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return emptyList()
        val kinds = lines.map { classify(it, nowMillis) }
        val dateCount = kinds.count { it == Kind.DATE }
        val repeatCount = kinds.count { it == Kind.REPEAT }

        // A date can also sit inside a title line ("Meeting Dec 28 at 2pm"); count those as dated text.
        return if (dateCount <= 1 && repeatCount <= 1) {
            readEvent(lines, kinds, nowMillis)
        } else {
            readList(lines, kinds, nowMillis)
        }
    }

    // ---------- one event page ----------
    private fun readEvent(lines: List<String>, kinds: List<Kind>, nowMillis: Long): List<ImportCandidate> {
        val dateIdx = kinds.indexOf(Kind.DATE)
        if (dateIdx < 0) {
            // No separate date line: let the text reader find a date inside a title line.
            val texts = lines.filterIndexed { i, _ -> kinds[i] == Kind.TEXT }
            if (texts.isEmpty()) return emptyList()
            val joined = texts.take(3).joinToString(" ")
            val r = SmartParser.parse(joined, nowMillis)
            return listOf(ImportCandidate(cleanTitle(r.title).ifEmpty { texts.first() }, r.triggerMillis, r.repeatRule))
        }
        val datedTrigger = triggerFor(lines[dateIdx], nowMillis)
        val before = lines.filterIndexed { i, _ -> i < dateIdx && kinds[i] == Kind.TEXT }
        val titleLines = before.takeLast(3)
        val title = cleanTitle(titleLines.joinToString(" - ")).ifEmpty { "Event" }

        // Place: the lines straight after the date, up to a zip code / country, at most four.
        val place = mutableListOf<String>()
        var i = dateIdx + 1
        while (i < lines.size && place.size < 4) {
            if (kinds[i] == Kind.TEXT) {
                place.add(lines[i])
                if (Regex("""(?i)(united states|usa|\b[A-Z]{2}\s+\d{5}\b|canada|india|uk)""").containsMatchIn(lines[i])) break
            } else if (kinds[i] == Kind.NOISE && place.isNotEmpty()) {
                break
            }
            i++
        }
        val repeatLine = lines.filterIndexed { idx, _ -> kinds[idx] == Kind.REPEAT }.firstOrNull()
        val repeat = repeatLine?.let { parseRepeatLine(it) } ?: RepeatRule()
        return listOf(
            ImportCandidate(
                title = title,
                triggerTimeMillis = datedTrigger,
                repeatRule = repeat,
                placeName = place.joinToString(", ").ifBlank { null }
            )
        )
    }

    // ---------- a list of reminders ----------
    private fun readList(lines: List<String>, kinds: List<Kind>, nowMillis: Long): List<ImportCandidate> {
        val entries = mutableListOf<Entry>()
        var cur = Entry()
        fun flush() {
            if (cur.titleParts.isNotEmpty() || cur.isClosed()) entries.add(cur)
            cur = Entry()
        }
        for (i in lines.indices) {
            when (kinds[i]) {
                Kind.NOISE -> Unit
                Kind.REPEAT -> {
                    if (cur.repeatLine == null) cur.repeatLine = lines[i] else cur.extra.add(lines[i])
                }
                Kind.DATE -> {
                    if (cur.dateLine == null) cur.dateLine = lines[i] else { flush(); cur.dateLine = lines[i] }
                }
                Kind.TEXT -> {
                    if (cur.isClosed()) flush()
                    cur.titleParts.add(lines[i])
                }
            }
        }
        flush()
        return entries
            .filter { it.titleParts.isNotEmpty() && (it.dateLine != null || it.repeatLine != null) }
            .map { e ->
                val title = cleanTitle(e.titleParts.joinToString(" "))
                val trigger = e.dateLine?.let { triggerFor(it, nowMillis) }
                val repeat = e.repeatLine?.let { parseRepeatLine(it) } ?: RepeatRule()
                ImportCandidate(title, trigger, repeat)
            }
            .filter { it.title.length >= 2 }
    }
}
