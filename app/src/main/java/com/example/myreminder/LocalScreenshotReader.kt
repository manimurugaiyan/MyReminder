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
    private val APP_BAR_PREFIX = Regex(
        """(?i)^(?:<\s*)?(?:my\s+reminders|all\s+reminders)\s*"""
    )
    private val SECTION_HEADER_PREFIX = Regex(
        """(?i)^(?:today|tomorrow|yesterday|next\s+7\s+days|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?\s+\d{4})\s+"""
    )
    // A bare clock such as "12:39" is the phone's status bar. "2:25 PM" is a reminder time and is kept.
    private val CLOCK_ONLY = Regex("""^\d{1,2}:\d{2}$""")
    private val REPEAT_LINE = Regex("""(?i)^(?:[0OG○◯〇↻⇄]\s*)?(?:this\s+reminder\s+will\s+)?(?:repeats?\s+)?every.*""")
    private val INLINE_REPEAT = Regex("""(?i)(?:[0OG○◯〇↻⇄]\s*)?(?:this\s+reminder\s+will\s+)?(?:repeats?\s+)?(every\s+(?:\d+\s+)?(?:day|week|month|year)s?(?:\s+on\s+[^,;.]+)?)""")
    private val DAY_WORDS = Regex("""(?i)(sun|mon|tue|tues|wed|thu|thur|thurs|fri|sat)(?:day|sday|nesday|rsday|urday)?""")

    private val INLINE_DATE_TIME = Regex(
        """(?i)(?:(?:sun|mon|tue|tues|wed|thu|thur|thurs|fri|sat)[a-z]*,?\s+)?""" +
            """(?:(today|tomorrow|yesterday)|""" +
            """(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?\s+\d{1,2}(?:st|nd|rd|th)?(?:,?\s+\d{4})?)""" +
            """(?:,?\s+\d{1,2}:\d{2}\s*(?:am|pm))?"""
    )
    private val INLINE_TIME_ONLY = Regex("""(?i)\d{1,2}:\d{2}\s*(?:am|pm)""")

    private fun normalize(raw: String): String =
        raw.replace('·', ' ')
            .replace('•', ' ')
            .replace(' ', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim()

    /** Fix common ML Kit OCR slips inside date/time/repeat tokens. */
    private fun fixOcrDigits(s: String): String = s
        .replace(Regex("""(?i)(I|l)(?=\d:\d{2}\s*(?:am|pm))"""), "1")
        .replace(Regex("""(?i)(?<=\d)(I|l)(?=:\d{2}\s*(?:am|pm))"""), "1")
        .replace(Regex("""(?i)(?<=:\d)(I|l)(?=\s*(?:am|pm))"""), "1")
        .replace(Regex("""(?i)(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+(I|l)(\d)"""), "$1 1$3")
        .replace(Regex("""(?i)(\d{1,2})\s*([ap])\.?m\.?"""), "$1 $2M")
        .replace(Regex("""202([0-9])""")) { it.value }

    /** Strip leading checkbox-circle OCR artifacts ("0 ", "O ", "G ", "○ ") and app-bar/section headers. */
    private fun stripCardChrome(raw: String): String {
        var t = raw.trim()
        var prev: String
        do {
            prev = t
            t = t.replace(APP_BAR_PREFIX, "").trim()
            t = t.replace(SECTION_HEADER_PREFIX, "").trim()
            t = t.replace(Regex("""^(?:[○◯〇↻⇄•]|[0OG])\s+(?=[A-Za-z0-9<])"""), "").trim()
        } while (t != prev)
        return t
    }

    private fun isNoiseText(s: String): Boolean {
        val l = s.lowercase(Locale.US).trim().trim('.', ':')
        if (l.length < 2) return true
        if (l in NOISE_PHRASES) return true
        if (CLOCK_ONLY.matches(l)) return true
        if (l.all { !it.isLetterOrDigit() }) return true
        if (MONTH_HEADER.matches(l)) return true
        if (Regex("""^\d{1,3}\s*%?$""").matches(l)) return true            // battery, counters
        if (Regex("""^\(?\d{1,3}\)?$""").matches(l)) return true
        if (l.startsWith("egov -") || l.startsWith("egov –")) return true   // attachment chip
        return false
    }

    /** A line that is only a date and/or time (nothing else worth keeping). */
    private fun isDateOnly(line: String, nowMillis: Long): Boolean {
        val fixed = fixOcrDigits(line)
        val r = SmartParser.parse(fixed, nowMillis)
        if (r.triggerMillis == null || !(r.dateFound || r.timeFound)) return false
        val rest = fixed
            .replace(DAY_WORDS, " ")
            .replace(Regex("""(?i)(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*"""), " ")
            .replace(Regex("""(?i)(today|tomorrow|yesterday|tonight|at|on|the|due|starts?|from|a\.?m\.?|p\.?m\.?|st|nd|rd|th)"""), " ")
            .replace(Regex("""[^A-Za-z]+"""), " ")
            .trim()
        return rest.isEmpty()
    }

    /**
     * A date written without a year ("Thu, Dec 17") belongs to the year in which that weekday is right;
     * otherwise a date from the last two months stays in the past instead of jumping a year ahead.
     */
    private fun triggerFor(line: String, nowMillis: Long): Long? {
        val fixed = fixOcrDigits(line)
        val trigger = SmartParser.parse(fixed, nowMillis).triggerMillis ?: return null
        if (Regex("""(19|20)\d{2}""").containsMatchIn(fixed)) return trigger
        val hasMonthDay = Regex("""(?i)(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?\s+\d{1,2}""").containsMatchIn(fixed)
        if (!hasMonthDay) return trigger
        val weekday = DAY_WORDS.find(fixed)?.groupValues?.get(1)?.let { dayIndex(it) } ?: 0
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
        val m = Regex("""(?i)every\s+(?:(\d+)\s+)?(day|week|month|year)s?(?:\s+on\s+(.*))?""").find(raw) ?: return null
        val interval = m.groupValues[1].toIntOrNull()?.coerceAtLeast(1) ?: 1
        val tail = m.groupValues[3].trim()
        return when (m.groupValues[2].lowercase(Locale.US)) {
            "day" -> RepeatRule(enabled = true, interval = interval, unit = RepeatUnit.DAY)
            "week" -> {
                val days = Regex("""(?i)(sun|mon|tue|wed|thu|fri|sat)[a-z]*""").findAll(tail)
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

    private fun cleanTitle(s: String): String {
        val t = stripCardChrome(s)
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trim('-', '|', ':', ',', '.')
            .trim()
        return t
    }

    /**
     * Split a merged OCR line that contains a card title followed by its date/time and/or repeat rule
     * into separate logical lines so readList() closes each card cleanly instead of merging neighbors.
     */
    private fun splitMergedLines(rawLines: List<String>, nowMillis: Long): List<String> {
        val out = mutableListOf<String>()
        for (raw in rawLines) {
            val cleaned = stripCardChrome(normalize(raw))
            if (cleaned.isEmpty()) continue
            if (isNoiseText(cleaned) || REPEAT_LINE.matches(cleaned) || isDateOnly(cleaned, nowMillis)) {
                out.add(cleaned)
                continue
            }
            // If a single line contains an inline "Every ..." repeat phrase, split it off.
            val repMatch = INLINE_REPEAT.find(cleaned)
            val beforeRep = if (repMatch != null) cleaned.substring(0, repMatch.range.first).trim() else cleaned
            val repText = repMatch?.groupValues?.get(1)?.trim()

            // If a single line contains a trailing date/time chunk, split it into title + date line.
            val dtMatch = INLINE_DATE_TIME.find(beforeRep) ?: INLINE_TIME_ONLY.find(beforeRep)
            if (dtMatch != null && dtMatch.range.first > 2 && isDateOnly(dtMatch.value, nowMillis)) {
                val titlePart = beforeRep.substring(0, dtMatch.range.first).trim()
                if (titlePart.isNotEmpty()) out.add(titlePart)
                out.add(dtMatch.value.trim())
                val tail = beforeRep.substring(dtMatch.range.last + 1).trim()
                if (tail.isNotEmpty() && !isNoiseText(tail)) out.add(tail)
            } else if (beforeRep.isNotEmpty()) {
                out.add(beforeRep)
            }
            if (!repText.isNullOrEmpty()) out.add(repText)
        }
        return out
    }

    /** Reads the lines of one screenshot and returns the reminders found. */
    fun read(rawLines: List<String>, nowMillis: Long = System.currentTimeMillis()): List<ImportCandidate> {
        val lines = splitMergedLines(rawLines, nowMillis)
        if (lines.isEmpty()) return emptyList()
        val kinds = lines.map { classify(it, nowMillis) }
        val dateCount = kinds.count { it == Kind.DATE }
        val repeatCount = kinds.count { it == Kind.REPEAT }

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
            val texts = lines.filterIndexed { i, _ -> kinds[i] == Kind.TEXT }
            if (texts.isEmpty()) return emptyList()
            val joined = texts.take(3).joinToString(" ")
            val r = SmartParser.parse(fixOcrDigits(joined), nowMillis)
            return listOf(ImportCandidate(cleanTitle(r.title).ifEmpty { texts.first() }, r.triggerMillis, r.repeatRule))
        }
        val datedTrigger = triggerFor(lines[dateIdx], nowMillis)
        val before = lines.filterIndexed { i, _ -> i < dateIdx && kinds[i] == Kind.TEXT }
        val titleLines = before.takeLast(3)
        val title = cleanTitle(titleLines.joinToString(" - ")).ifEmpty { "Event" }

        val place = mutableListOf<String>()
        var i = dateIdx + 1
        while (i < lines.size && place.size < 4) {
            if (kinds[i] == Kind.TEXT) {
                place.add(lines[i])
                if (Regex("""(?i)(united states|usa|[A-Z]{2}\s+\d{5}|canada|india|uk)""").containsMatchIn(lines[i])) break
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
                    if (cur.repeatLine == null) cur.repeatLine = lines[i] else { flush(); cur.repeatLine = lines[i] }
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
